package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.ref.RefResolver;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.auth.CurrentUser;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.constants.ActiveState;
import kz.zhsr.app.constants.TripRouteWagonChangeType;
import kz.zhsr.app.constants.WagonResponsibleKind;
import kz.zhsr.app.dto.common.ListSort;
import kz.zhsr.app.dto.ref.TrainRef;
import kz.zhsr.app.dto.ref.TripRouteRef;
import kz.zhsr.app.dto.ref.UserRef;
import kz.zhsr.app.dto.route.RouteFilter;
import kz.zhsr.app.dto.route.RouteOption;
import kz.zhsr.app.dto.route.RouteRow;
import kz.zhsr.app.dto.trip.TripFilter;
import kz.zhsr.app.dto.trip.TripOption;
import kz.zhsr.app.dto.trip.TripReadiness;
import kz.zhsr.app.dto.trip.TripRouteItem;
import kz.zhsr.app.dto.trip.TripRow;
import kz.zhsr.app.dto.wagon.WagonFilter;
import kz.zhsr.app.dto.wagon.WagonOption;
import kz.zhsr.app.dto.wagon.WagonPendingTransfer;
import kz.zhsr.app.dto.wagon.WagonPlace;
import kz.zhsr.app.dto.wagon.WagonRow;
import kz.zhsr.app.dto.wagon.WagonTrip;
import kz.zhsr.core.TripWagonSql;
import kz.zhsr.core.constants.TransferStatus;
import kz.zhsr.core.constants.CrewDuty;
import kz.zhsr.core.constants.TripRouteWagonKind;
import kz.zhsr.core.constants.TripStatus;
import kz.zhsr.app.constants.TransferPlanStatus;
import kz.zhsr.app.constants.TripRouteWagonPlanStatus;
import kz.zhsr.core.constants.LocationType;
import kz.zhsr.core.constants.WagonStatus;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Чтение списков для страниц «Вагоны», «Рейсы» и «Маршруты» и вариантов выбора для комбо. Вариант выбора - общая
 * часть строки: строка таблицы - вариант выбора и поля таблицы; оба собираются из одного запроса.
 * <p>
 * Методы только читают. Строка списка читается одним SQL-запросом ({@link ListSql}): фильтр и сортировка - в БД. Значения
 * справочников отдаются id справочника, текст подставляет фронт (DictManager). Пустой список в строке - пустой
 * список, не null.
 * <p>
 * Пустое поле фильтра (null, пустая строка, пустой список) список не ограничивает. Поверх фильтра - видимость
 * по ролям сотрудника ({@link Visibility}): поле depot фильтра она может подменить депо сотрудника, а свой рейс и
 * свои вагоны открывает независимо от depot.
 */
@Service
public class ListService {

    private final Db db;
    private final CurrentUserService currentUserService;
    private final Visibility visibility;
    private final RouteService routeService;
    private final RefResolver refResolver;
    private final WagonPlans wagonPlans;

    public ListService(Db db, CurrentUserService currentUserService, Visibility visibility, RouteService routeService,
                       RefResolver refResolver, WagonPlans wagonPlans) {
        this.wagonPlans = wagonPlans;
        this.db = db;
        this.currentUserService = currentUserService;
        this.visibility = visibility;
        this.routeService = routeService;
        this.refResolver = refResolver;
    }

    /**
     * Список вагонов (GET /wagons). По умолчанию - по номеру вагона.
     */
    public List<WagonRow> wagons(WagonFilter filter, ListSort sort) throws Exception {
        List<WagonRow> rows = wagonRows(filter, sort, WagonRow.class, false);
        addWagonTripsAndTransfers(rows);
        addWagonResponsibles(rows);
        if (filter.at() != null) {
            addWagonStateAt(rows, filter.at(), Boolean.TRUE.equals(filter.plan()));
        }
        return rows;
    }

    /**
     * Вагон по точному номеру, как строка списка вагонов (GET /wagons/by-number?number=): видимость по роли - как у
     * списка.
     *
     * @throws ApiException 404 - вагона нет; 403 - вагон не виден сотруднику
     */
    public WagonRow wagonByNumber(String number) throws Exception {
        String value = number == null ? "" : number.trim();
        WagonFilter filter = new WagonFilter(null, value, null, null, null, null, null, null, null, null, null, null, null);
        List<WagonRow> rows = wagonRows(filter, new ListSort(null, false), WagonRow.class, false).stream()
                .filter(w -> w.getNumber().equals(value))
                .toList();
        if (rows.isEmpty()) {
            if (db.loadRec("wagon", Map.of("number", value)) == null) {
                throw ApiException.notFound("Вагон № {number} не найден", "number", value);
            }
            throw ApiException.forbidden("Вы не имеете доступа к данным по вагону {number}", "number", value);
        }
        addWagonTripsAndTransfers(rows);
        addWagonResponsibles(rows);
        return rows.get(0);
    }

    /**
     * Второй проход списка вагонов при фильтре at: расположение и состояние на момент по журналам - дополнительно к
     * текущим.
     */
    private void addWagonStateAt(List<WagonRow> rows, OffsetDateTime at, boolean plan) throws Exception {
        if (rows.isEmpty()) {
            return;
        }
        Map<Long, WagonRow> byId = new HashMap<>();
        for (WagonRow row : rows) {
            byId.put(row.getId(), row);
        }
        statesAt(byId.keySet(), at, plan).forEach((id, state) -> {
            WagonRow row = byId.get(id);
            if (state.type != null) {
                WagonPlace place = new WagonPlace();
                place.setLocationType(state.type);
                place.setPlace(state.place);
                place.setTripRoute(state.type == LocationType.TRIP && state.place != null
                        ? new TripRouteRef(state.place) : null);
                row.setLocationAt(place);
                row.setDbegLocationAt(state.since);
            }
            row.setWagonStatusTypeAt(state.status);
        });
        addResponsiblesAndLastFacts(byId, at);
        refResolver.resolve(rows);
    }

    /** Расположение и состояние вагона на момент. */
    private static final class StateAt {
        Long type;
        Long place;
        OffsetDateTime since;
        Long status;
    }

    /**
     * Расположение и состояние вагонов на момент at: по журналам, а при plan - по планам ({@link WagonModel#placeAt}):
     * в рейсе - «в пути», после отцепки, прибытия или передачи по плану - «в простое». Состояние вне рабочего парка план
     * не меняет.
     */
    private Map<Long, StateAt> statesAt(Collection<Long> wagons, OffsetDateTime at, boolean plan) throws Exception {
        Map<Long, StateAt> res = new HashMap<>();
        wagons.forEach(id -> res.put(id, new StateAt()));
        if (res.isEmpty()) {
            return res;
        }
        List<Long> ids = List.copyOf(res.keySet());
        Map<String, Object> params = Map.of("ids", ids, "at", at);
        for (DbRec rec : db.loadSql(ListSql.locationsAt(), params)) {
            StateAt state = res.get(rec.getLong("wagon"));
            state.type = rec.getLong("location_type");
            state.place = rec.getLong("place");
            state.since = rec.getDateTimeTZ("dbeg");
        }
        for (DbRec rec : db.loadSql(ListSql.statusesAt(), params)) {
            res.get(rec.getLong("wagon")).status = rec.getLong("wagon_status_type");
        }
        if (!plan) {
            return res;
        }
        List<Long> planned = db.loadSql(WagonModelSql.planned(), Map.of("ids", ids,
                        "waiting", TripRouteWagonPlanStatus.WAITING, "transferWaiting", TransferPlanStatus.WAITING,
                        "transferPending", TransferStatus.PENDING,
                        "fact", TripRouteWagonKind.FACT,
                        "states", List.of(TripStatus.PLANNED, TripStatus.IN_PROGRESS)))
                .stream().map(r -> r.getLong("id")).toList();
        if (planned.isEmpty()) {
            return res;
        }
        WagonModel m = wagonPlans.load(planned, List.of(), at);
        for (WagonModel.Wagon w : m.wagons.values()) {
            WagonModel.Spot spot = m.placeAt(w, at, true);
            StateAt state = res.get(w.id);
            state.type = spot.type();
            state.place = spot.place();
            state.since = spot.since();
            if (state.status != null && WagonChecker.WORKING.contains(state.status)) {
                if (state.type != null && state.type == LocationType.TRIP) {
                    state.status = (long) WagonStatus.IN_TRIP;
                } else if (spot.move() != null) {
                    state.status = (long) WagonStatus.IN_IDLE;
                }
            }
        }
        return res;
    }

    /**
     * Оставить вагоны, которые на момент filter.at по планам в месте и состоянии фильтра; вагоны {@link ListSql.Pass}
     * месту не обязаны соответствовать.
     */
    private <T extends WagonOption> List<T> atPlan(List<T> rows, WagonFilter filter, ListSql.Pass pass)
            throws Exception {
        boolean byPlace = filter.station() != null || filter.section() != null;
        boolean byKind = filter.locationKinds() != null && !filter.locationKinds().isEmpty();
        boolean byState = filter.states() != null && !filter.states().isEmpty();
        if (rows.isEmpty() || !byPlace && !byKind && !byState) {
            return rows;
        }
        Set<Long> passing = new HashSet<>();
        if (pass != null) {
            SqlQuery q = ListSql.passing(filter, pass);
            db.loadSql(q.sql(), q.params()).forEach(r -> passing.add(r.getLong("id")));
        }
        Map<Long, StateAt> states = statesAt(rows.stream().map(WagonOption::getId).toList(), filter.at(), true);
        WagonModel places = filter.section() == null ? null : wagonPlans.load(List.of(), List.of(), null);
        return rows.stream().filter(row -> {
            StateAt s = states.get(row.getId());
            boolean station = s.type != null && s.type == LocationType.STATION;
            boolean here = (filter.station() == null || station && filter.station().equals(s.place))
                    && (filter.section() == null || filter.section().equals(places.section(s.type, s.place)));
            return (!byPlace || here || passing.contains(row.getId()))
                    && (!byKind || filter.locationKinds().contains(s.type))
                    && (!byState || filter.states().contains(s.status));
        }).toList();
    }

    /** Второй проход списка вагонов при фильтре at: ответственные на момент и последний факт по вагону. */
    private void addResponsiblesAndLastFacts(Map<Long, WagonRow> byId, OffsetDateTime at) throws Exception {
        List<Long> ids = List.copyOf(byId.keySet());
        for (DbRec rec : db.loadSql(ListSql.responsiblesAt(),
                Map.of("ids", ids, "at", at, "fact", WagonResponsibleKind.FACT))) {
            WagonRow row = byId.get(rec.getLong("wagon"));
            row.setDbegResponsibleAt(rec.getDateTimeTZ("dbeg"));
            if (rec.get("usr") != null) {
                row.getResponsibleUsrsAt().add(new UserRef(rec.getLong("usr")));
            }
        }
        for (DbRec rec : db.loadSql(ListSql.lastFacts(), Map.of("ids", ids, "fact", TripRouteWagonKind.FACT,
                "attach", TripRouteWagonChangeType.ATTACH, "detach", TripRouteWagonChangeType.DETACH))) {
            OffsetDateTime located = rec.get("dbeg_location") == null ? null : rec.getDateTimeTZ("dbeg_location");
            OffsetDateTime changed = rec.get("change_dt") == null ? null : rec.getDateTimeTZ("change_dt");
            byId.get(rec.getLong("wagon")).setLastFactDt(located == null ? changed
                    : changed == null || located.isAfter(changed) ? located : changed);
        }
        refResolver.resolve(byId.values().stream().flatMap(r -> r.getResponsibleUsrsAt().stream()).toList());
    }

    /**
     * Второй проход списка вагонов: поезд вагона, маршруты рейса «план» и «выполняется» вагона и акт, ожидающий
     * приёма. Грузятся от маршрутов рейса, поездов и актов (их немного), без списка вагонов, и раскладываются по
     * строкам.
     */
    private void addWagonTripsAndTransfers(List<WagonRow> rows) throws Exception {
        if (rows.isEmpty()) {
            return;
        }
        Map<Long, WagonRow> byId = new HashMap<>();
        for (WagonRow row : rows) {
            byId.put(row.getId(), row);
        }
        Map<String, Object> params = new HashMap<>(TripWagonSql.PARAMS);
        params.put("planned", TripStatus.PLANNED);
        params.put("inProgress", TripStatus.IN_PROGRESS);
        List<DbRec> trips = db.loadSql(ListSql.activeTripWagons(), params);
        for (DbRec rec : trips) {
            WagonRow row = byId.get(rec.getLong("wagon"));
            if (row != null) {
                WagonTrip trip = new WagonTrip();
                trip.setTripRoute(new TripRouteRef(rec.getLong("id")));
                trip.setTripStatusType(rec.getLong("trip_status_type"));
                row.getTrips().add(trip);
            }
        }
        for (DbRec rec : db.loadList("train_wagon", currentFact())) {
            WagonRow row = byId.get(rec.getLong("wagon"));
            if (row != null) {
                row.setTrain(new TrainRef(rec.getLong("train")));
            }
        }
        List<DbRec> acts = db.loadSql(ListSql.pendingTransferWagons(), Map.of("pending", TransferStatus.PENDING));
        for (DbRec rec : acts) {
            WagonRow row = byId.get(rec.getLong("wagon"));
            if (row != null) {
                WagonPendingTransfer act = new WagonPendingTransfer();
                act.setId(rec.getLong("id"));
                act.setNumber(rec.getString("number"));
                act.setToStation(rec.getLong("to_station"));
                act.setToDepot(rec.getLong("to_depot"));
                act.setToYard(rec.getLong("to_yard"));
                row.setPendingTransfer(act);
            }
        }
        refResolver.resolve(rows);
    }

    /**
     * Второй проход списка вагонов: текущие ответственные - состав и начало открытой записи факта журнала
     * ответственных.
     */
    public void addWagonResponsibles(List<? extends WagonRow> rows) throws Exception {
        Map<Long, WagonRow> byRecord = new HashMap<>();
        for (WagonRow row : rows) {
            if (row.getWagonResponsible() != null) {
                byRecord.put(row.getWagonResponsible(), row);
            }
        }
        if (byRecord.isEmpty()) {
            return;
        }
        List<Long> records = List.copyOf(byRecord.keySet());
        for (DbRec rec : db.loadList("wagon_responsible", Map.of("id", records))) {
            byRecord.get(rec.getLong("id")).setDbegResponsible(rec.getDateTimeTZ("dbeg"));
        }
        for (DbRec rec : db.loadSql(WagonSql.responsibleUsrs(), Map.of("records", records))) {
            byRecord.get(rec.getLong("wagon_responsible")).getResponsibleUsrs().add(new UserRef(rec.getLong("usr")));
        }
        refResolver.resolve(rows.stream().flatMap(r -> r.getResponsibleUsrs().stream()).toList());
    }

    /** Вагоны, номер которых содержит number: id, видимость по роли - как у списка вагонов; пустой number - пусто. */
    List<Long> wagonIdsByNumber(String number) throws Exception {
        if (number == null || number.isBlank()) {
            return List.of();
        }
        WagonFilter filter = new WagonFilter(null, number, null, null, null, null, null, null, null, null, null, null,
                null);
        return wagonRows(filter, new ListSort(null, false), WagonOption.class, false).stream().map(WagonOption::getId)
                .toList();
    }

    /**
     * Вагоны как варианты выбора (GET /wagons/options): фильтр и видимость - как у списка вагонов; поиск по номеру -
     * среди всех вагонов, без видимости по роли, не больше {@link #WAGON_SEARCH_LIMIT} строк.
     */
    public List<WagonOption> wagonOptions(WagonFilter filter, ListSort sort) throws Exception {
        return wagonRows(filter, sort, WagonOption.class, true);
    }

    /**
     * Список рейсов (GET /trips). По умолчанию - по плановому отправлению.
     */
    public List<TripRow> trips(TripFilter filter, ListSort sort) throws Exception {
        return tripRows(filter, sort, TripRow.class);
    }

    /**
     * Рейсы как варианты выбора (GET /trips/options): фильтр и видимость - как у списка рейсов.
     */
    public List<TripOption> tripOptions(TripFilter filter, ListSort sort) throws Exception {
        return tripRows(filter, sort, TripOption.class);
    }

    /**
     * Рейсы по id как варианты выбора, сначала поздние по плановому отправлению; видимости по ролям нет: у проверки
     * рейс виден всем, кто видит проверку.
     */
    public List<TripOption> tripOptions(List<Long> ids) throws Exception {
        CurrentUser me = currentUserService.get();
        if (ids.isEmpty()) {
            return List.of();
        }
        Visibility.Access all = new Visibility.Access(true, null, null, null, null, null, null, null);
        TripFilter filter = new TripFilter(null, null, null, null, null, null, null, null);
        return tripRows(filter, ids, new ListSort("plannedDt", true), TripOption.class, me, all);
    }

    /**
     * Список маршрутов (GET /routes). По умолчанию - по номеру поезда.
     */
    public List<RouteRow> routes(RouteFilter filter, ListSort sort) throws Exception {
        return routeRows(filter, visibility.access(currentUserService.get(), filter.depot()), sort, RouteRow.class);
    }

    /**
     * Маршруты как варианты выбора (GET /routes/options): фильтр - как у списка маршрутов; видимости по ролям нет:
     * выбрать можно любой маршрут.
     */
    public List<RouteOption> routeOptions(RouteFilter filter, ListSort sort) throws Exception {
        currentUserService.get();
        Visibility.Access all = new Visibility.Access(true, filter.depot(), null, null, null, null, null, null);
        return routeRows(filter, all, sort, RouteOption.class);
    }

    // --- общее для списка и вариантов выбора

    /**
     * Сколько вагонов отдаёт поиск по номеру в вариантах выбора: пришло ровно столько - фронт просит уточнить номер.
     */
    public static final int WAGON_SEARCH_LIMIT = 50;

    /**
     * Вагоны по фильтру. Номер сочетается с остальными фильтрами: отменяет их при поиске фронт. Видимость по роли
     * действует всегда, кроме поиска по номеру в вариантах выбора: тот ищет среди всех вагонов, не больше
     * {@link #WAGON_SEARCH_LIMIT} строк.
     *
     * @param pick варианты выбора (GET /wagons/options); false - полный список (GET /wagons)
     */
    private <T extends WagonOption> List<T> wagonRows(WagonFilter filter, ListSort sort, Class<T> clazz, boolean pick)
            throws Exception {
        Visibility.Access access = visibility.access(currentUserService.get(), filter.depot());
        boolean search = pick && filter.number() != null && !filter.number().isBlank();
        if (search) {
            access = new Visibility.Access(true, null, null, null, null, null, null, null);
        }
        ListSql.Pass pass = null;
        boolean byPlace = filter.station() != null || filter.section() != null;
        if (filter.tripRoute() != null && byPlace && (filter.number() == null || filter.number().isBlank())) {
            DbRec own = db.loadSqlRec(ListSql.tripRoutePeriod(), Map.of("id", filter.tripRoute()));
            if (own != null) {
                pass = new ListSql.Pass(filter.tripRoute(), own.getDateTimeTZ("dbeg"), own.getDateTimeTZ("dend"));
            }
        }
        // подбор по плану на момент отбрасывает строки после запроса: ограничение числа строк - тоже после
        boolean plan = Boolean.TRUE.equals(filter.plan()) && filter.at() != null;
        SqlQuery q = ListSql.wagons(filter, pass, access, sort, search && !plan ? WAGON_SEARCH_LIMIT : null);
        List<T> res = db.loadSql(q.sql(), q.params(), clazz);
        if (plan) {
            res = atPlan(res, filter, pass);
            if (search && res.size() > WAGON_SEARCH_LIMIT) {
                res = new ArrayList<>(res.subList(0, WAGON_SEARCH_LIMIT));
            }
        }
        refResolver.resolve(res);
        return res;
    }

    /**
     * Рейсы по фильтру и видимости; у каждого - маршруты рейса с длиной и остановками маршрута. Маршруты рейса и
     * станции маршрутов - одним запросом на все рейсы.
     */
    private <T extends TripOption> List<T> tripRows(TripFilter filter, ListSort sort, Class<T> clazz) throws Exception {
        CurrentUser me = currentUserService.get();
        return tripRows(filter, null, sort, clazz, me, visibility.access(me, filter.depot()));
    }

    private <T extends TripOption> List<T> tripRows(TripFilter filter, List<Long> ids, ListSort sort, Class<T> clazz,
                                                    CurrentUser me, Visibility.Access access) throws Exception {
        SqlQuery q = ListSql.trips(filter, ids, access, sort);
        List<T> trips = db.loadSql(q.sql(), q.params(), clazz);
        if (trips.isEmpty()) {
            return trips;
        }
        List<TripRouteItem> items = db.loadSql(TripSql.tripRoutesOf(),
                Map.of("trips", trips.stream().map(TripOption::getId).toList()), TripRouteItem.class);
        Map<Long, List<TripRouteItem>> byTrip = new HashMap<>();
        for (TripRouteItem item : items) {
            byTrip.computeIfAbsent(item.getTrip(), k -> new ArrayList<>()).add(item);
        }
        Set<Long> routes = items.stream().map(TripRouteItem::getRoute).collect(Collectors.toSet());
        Map<Long, List<DbRec>> stations = routeService.stations(routes);
        Set<Long> lnpTrips = clazz == TripRow.class ? lnpTrips(me.id()) : Set.of();
        Set<Long> wasLnpTrips = clazz == TripRow.class ? wasLnpTrips(me.id()) : Set.of();
        for (T trip : trips) {
            List<TripRouteItem> own = byTrip.getOrDefault(trip.getId(), List.of());
            trip.setTripRoutes(own);
            if (trip.getArrival() != null && trip.getPlannedDt() != null) {
                trip.setDuration((int) Duration.between(trip.getPlannedDt(), trip.getArrival()).toMinutes());
            }
            for (TripRouteItem item : own) {
                List<DbRec> points = stations.getOrDefault(item.getRoute(), List.of());
                item.setKm(RouteService.km(points));
                item.setStops(RouteService.stops(points));
                // готовность к отправлению - у маршрута рейса в статусе «План», вторым проходом
                if (clazz == TripRow.class && item.getTripStatusType() == TripStatus.PLANNED) {
                    item.setReadiness(new TripReadiness(item.getId()));
                }
            }
            if (trip instanceof TripRow row) {
                row.setMyLnp(lnpTrips.contains(row.getId()));
                row.setWasLnp(wasLnpTrips.contains(row.getId()));
                // готовность рейса - готовность следующего маршрута рейса (первого в статусе «План»)
                own.stream().filter(i -> i.getReadiness() != null).findFirst()
                        .ifPresent(i -> row.setReadiness(i.getReadiness()));
            }
        }
        refResolver.resolve(items.stream().map(TripRouteItem::getReadiness).filter(java.util.Objects::nonNull)
                .toList());
        return trips;
    }

    /** Рейсы, где сотрудник записан ЛНП: действующим или сменённым. */
    private Set<Long> wasLnpTrips(long usr) throws Exception {
        return db.loadSql(TripSql.wasDutyTrips(), Map.of("usr", usr, "duty", CrewDuty.LNP)).stream()
                .map(r -> r.getLong("trip"))
                .collect(Collectors.toSet());
    }

    /** Рейсы, в бригаде которых сотрудник сейчас ЛНП (сменённый в рейсе - нет). */
    private Set<Long> lnpTrips(long usr) throws Exception {
        return db.loadSql(TripSql.lnpTrips(), Map.of("usr", usr, "duty", CrewDuty.LNP)).stream()
                .map(r -> r.getLong("trip"))
                .collect(Collectors.toSet());
    }

    /**
     * Маршруты по фильтру и видимости; у каждого - длина и остановки. Станции маршрутов - одним запросом на все
     * маршруты.
     */
    private <T extends RouteOption> List<T> routeRows(RouteFilter filter, Visibility.Access access, ListSort sort,
                                                      Class<T> clazz) throws Exception {
        List<Integer> states = filter.states() == null ? List.of() : filter.states();
        // выбраны оба состояния или ни одного - фильтра нет
        Boolean active = states.contains(ActiveState.ACTIVE) == states.contains(ActiveState.CLOSED) ? null
                : states.contains(ActiveState.ACTIVE);

        SqlQuery q = ListSql.routes(filter, active, access, sort);
        List<T> routes = db.loadSql(q.sql(), q.params(), clazz);
        if (routes.isEmpty()) {
            return routes;
        }
        Set<Long> ids = routes.stream().map(RouteOption::getId).collect(Collectors.toSet());
        Map<Long, List<DbRec>> stations = routeService.stations(ids);
        for (T route : routes) {
            List<DbRec> points = stations.getOrDefault(route.getId(), List.of());
            route.setKm(RouteService.km(points));
            route.setStops(RouteService.stops(points));
        }
        return routes;
    }

    /** Условие открытых записей участия поездов по факту: kind - факт, dend пуст. */
    private static Map<String, Object> currentFact() {
        Map<String, Object> res = new HashMap<>();
        res.put("kind", TripRouteWagonKind.FACT);
        res.put("dend", null);
        return res;
    }

}
