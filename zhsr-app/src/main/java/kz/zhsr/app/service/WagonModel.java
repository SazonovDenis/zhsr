package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.zhsr.app.auth.CurrentUser;
import kz.zhsr.app.constants.WagonLocationCause;
import kz.zhsr.app.dto.ref.TripRouteRef;
import kz.zhsr.app.dto.wagon.TransferPlace;
import kz.zhsr.core.constants.LocationType;
import kz.zhsr.core.constants.TripStatus;

import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Вагоны и маршруты рейса в памяти - данные расчёта прицепки, отцепки и передачи (doc/tz.checks.md). Загружает
 * {@link WagonModelLoader}, операции применяет {@link WagonPlanner}, правила проверяет {@link WagonChecker}, конфликты
 * планов ищет {@link WagonConflicts}. В БД модель не обращается.
 * <p>
 * У вагона одна цепочка событий: факты и ожидающие планы прицепок, отцепок и передач. Всё остальное - где вагон, в
 * каком маршруте рейса, когда был последний факт - вычисляется только по ней. Планы считаются будущим, которое сбудется,
 * в том числе просроченные.
 */
final class WagonModel {

    /** Порядок записи, которой ещё нет в БД: после всех записанных. */
    private long nextOrder = Long.MAX_VALUE / 2;

    final OffsetDateTime now = OffsetDateTime.now().truncatedTo(ChronoUnit.MICROS);
    /** сотрудник, от имени которого выполняется операция; null - права не нужны */
    CurrentUser me;
    final Map<Long, Wagon> wagons = new LinkedHashMap<>();
    final Map<Long, Route> routes = new HashMap<>();
    final Map<Long, Point> stations = new HashMap<>();
    final Map<Long, Point> depots = new HashMap<>();
    final Map<Long, Point> yards = new HashMap<>();

    /** Станция, депо или парк отстоя. */
    record Point(String name, Long section) {
    }

    /**
     * Прицепка, отцепка или передача вагона.
     *
     * @param id           запись журнала состава или передачи; null - ещё не записана
     * @param order        порядок среди событий одного времени
     * @param cause        WagonLocationCause.ATTACH, DETACH или TRANSFER
     * @param dt           время: у принятой передачи - приём
     * @param tripRoute    маршрут рейса; null - передача или отцепка от поезда вне рейса
     * @param routeStation станция маршрута; null - вне рейса
     * @param station      станция прицепки или отцепки
     * @param plan         у факта - отработанный план; null - без плана
     * @param moved        факт сменил расположение вагона
     */
    record Event(Long id, long order, int cause, boolean fact, OffsetDateTime dt, Long tripRoute, Long routeStation,
                 Long station, TransferPlace from, TransferPlace to, Long plan, boolean moved) {

        boolean is(int type) {
            return cause == type;
        }
    }

    /** Расположение вагона с dbeg до dend (null - сейчас): вид (location_type) и место этого вида. */
    record Location(OffsetDateTime dbeg, OffsetDateTime dend, Long type, Long place) {
    }

    /** Станция маршрута рейса: index - номер среди всех станций маршрута; from и dt - стоянка по расписанию. */
    record Stop(long id, long station, int index, boolean haveStop, OffsetDateTime from, OffsetDateTime dt) {
    }

    /** Пребывание вагона в маршруте рейса. */
    static final class Stay {
        final Route route;
        final OffsetDateTime beg;
        /** null - конец не известен */
        OffsetDateTime end;
        /** станция, на которой пребывание кончается; null - не известна */
        Long endStation;
        /** прицепка, с которой началось пребывание */
        final Event attach;
        /** вагон доезжает до прибытия маршрута рейса */
        boolean arrives;

        Stay(Route route, OffsetDateTime beg, Event attach) {
            this.route = route;
            this.beg = beg;
            this.attach = attach;
        }

        boolean fact() {
            return attach.fact();
        }

        boolean covers(OffsetDateTime at) {
            return !beg.isAfter(at) && (end == null || end.isAfter(at));
        }

        boolean overlaps(OffsetDateTime from, OffsetDateTime to) {
            return (to == null || beg.isBefore(to)) && (end == null || end.isAfter(from));
        }
    }

    /**
     * Смена расположения вагона по планам: прибытие маршрута рейса, плановая отцепка или передача, а также передача
     * фактом, которая ожидает приёма.
     */
    record Move(OffsetDateTime dt, int cause, Long tripRoute, long type, Long place, Event event) {
    }

    /**
     * Где вагон: вид расположения, место и с какого времени (null - не известно); move - событие плана, которое привело
     * туда вагон, null - по факту или в составе маршрута рейса.
     */
    record Spot(Long type, Long place, OffsetDateTime since, Move move) {

        boolean is(long locationType, Long id) {
            return type != null && type == locationType && Objects.equals(place, id);
        }

        /** Станция; вагон не на станции - null. */
        Long station() {
            return type != null && type == LocationType.STATION ? place : null;
        }
    }

    /** Маршрут рейса с расписанием. */
    static final class Route {
        final long id;
        final long trip;
        final long status;
        final OffsetDateTime planned;
        final OffsetDateTime departed;
        final OffsetDateTime arrived;
        /** отправление и прибытие: фактическое, а до отметки - плановое */
        final OffsetDateTime beg;
        final OffsetDateTime fin;
        /** последний факт журнала состава; null - фактов нет */
        final OffsetDateTime lastFact;
        final Long departureStation;
        final Long arrivalStation;
        final List<Stop> stops = new ArrayList<>();
        /** поля маршрута рейса, как их отдаёт загрузка */
        final DbRec rec;
        /** для сообщений: название заполняет вызывающий */
        final TripRouteRef ref;
        RouteRights rights = new RouteRights(false, false, false);

        Route(DbRec rec) {
            this.rec = rec;
            id = rec.getLong("id");
            trip = rec.getLong("trip");
            status = rec.getLong("trip_status_type");
            planned = rec.getDateTimeTZ("planned_dt");
            departed = time(rec, "departed_dt");
            arrived = time(rec, "arrived_dt");
            beg = rec.getDateTimeTZ("beg");
            fin = rec.getDateTimeTZ("fin");
            lastFact = time(rec, "last_fact");
            departureStation = rec.getLong("departure_station");
            arrivalStation = rec.getLong("arrival_station");
            ref = new TripRouteRef(id);
        }

        /** Маршрут рейса в статусе «план» или «выполняется». */
        boolean active() {
            return status == TripStatus.PLANNED || status == TripStatus.IN_PROGRESS;
        }

        boolean inProgress() {
            return status == TripStatus.IN_PROGRESS;
        }

        Stop stop(Long routeStation) {
            return stops.stream().filter(s -> routeStation != null && s.id() == routeStation).findFirst().orElse(null);
        }

        Stop first() {
            return stops.stream().filter(Stop::haveStop).findFirst().orElse(null);
        }

        Stop last() {
            return stops.stream().filter(Stop::haveStop).reduce((a, b) -> b).orElse(null);
        }

        /** Время применения события: просроченный план действует с последнего факта маршрута рейса. */
        OffsetDateTime floor(OffsetDateTime dt) {
            return lastFact != null && dt.isBefore(lastFact) ? lastFact : dt;
        }
    }

    /** Вагон с его цепочкой событий. */
    static final class Wagon {
        final long id;
        final String number;
        final boolean retired;
        final Long status;
        final Long modelType;
        /** журнал расположения, по времени; последняя запись - текущее расположение */
        final List<Location> locations = new ArrayList<>();
        /** выполненные прицепки, отцепки и передачи */
        final List<Event> facts = new ArrayList<>();
        /** ожидающие планы прицепки, отцепки и передачи */
        final List<Event> plans = new ArrayList<>();
        /** акт передачи, по которому вагон ожидает приёма; null - не ожидает */
        String pendingAct;
        /** по этому акту вагон передаётся с имуществом; null - не указано */
        Boolean pendingWithProperty;
        private List<Stay> stays;
        private final Set<Event> effective = new HashSet<>();

        Wagon(DbRec rec) {
            id = rec.getLong("id");
            number = rec.getString("number");
            retired = rec.get("dend") != null;
            status = rec.getLong("wagon_status_type");
            modelType = rec.getLong("model_type");
        }

        /** Цепочка событий изменена. */
        void changed() {
            stays = null;
            facts.sort(ORDER);
            plans.sort(ORDER);
        }

        /** Передачи фактом, которые ожидают приёма: расположение вагона они ещё не сменили. */
        List<Event> pendingTransfers() {
            return facts.stream().filter(e -> e.is(WagonLocationCause.TRANSFER) && !e.moved()).toList();
        }

        /** План передачи уже выполняется: вагон по нему сдан и ожидает приёма. */
        boolean handedOver(Event plan) {
            return plan.id() != null && pendingTransfers().stream().anyMatch(e -> plan.id().equals(e.plan()));
        }

        List<Event> plans(int cause) {
            return plans.stream().filter(e -> e.is(cause)).toList();
        }

        /** Текущее расположение; не задано - null. */
        Location location() {
            return locations.isEmpty() ? null : locations.get(locations.size() - 1);
        }

        /** Расположение по журналу в момент at; записи на этот момент нет - null. */
        Location locationAt(OffsetDateTime at) {
            Location res = null;
            for (Location l : locations) {
                if (!l.dbeg().isAfter(at) && (l.dend() == null || l.dend().isAfter(at))) {
                    res = l;
                }
            }
            return res;
        }

        /** Последний факт вагона: прицепка, отцепка или смена расположения; нет - null. */
        OffsetDateTime lastFact() {
            OffsetDateTime res = location() == null ? null : location().dbeg();
            for (Event e : facts) {
                if (!e.is(WagonLocationCause.TRANSFER) && (res == null || e.dt().isAfter(res))) {
                    res = e.dt();
                }
            }
            return res;
        }
    }

    private static final Comparator<Event> ORDER = Comparator.comparing(Event::dt).thenComparingLong(Event::order);

    long nextOrder() {
        return nextOrder++;
    }

    Wagon wagon(long id) {
        return wagons.get(id);
    }

    // --- маршруты рейса вагона

    /** Маршруты рейса, в составе которых вагон сейчас по факту: пребывания от прицепки, без конца. */
    List<Stay> factStays(Wagon w) {
        Map<Long, Stay> open = new LinkedHashMap<>();
        for (Event e : w.facts) {
            Route r = e.tripRoute() == null ? null : routes.get(e.tripRoute());
            if (r == null || !r.active()) {
                continue;
            }
            if (e.is(WagonLocationCause.ATTACH)) {
                open.putIfAbsent(r.id, new Stay(r, e.dt(), e));
            } else {
                open.remove(r.id);
            }
        }
        return List.copyOf(open.values());
    }

    /** Вагон сейчас по факту в составе маршрута рейса. */
    boolean inRouteByFact(Wagon w, long tripRoute) {
        return factStays(w).stream().anyMatch(s -> s.route.id == tripRoute);
    }

    /**
     * Ожидаемые пребывания вагона в маршрутах рейса, по началу: участие по факту, которое не закончила отцепка, и
     * применённые к нему ожидающие планы. Пребывание кончает отцепка, а без неё - прибытие: фактическое или плановое.
     * Плановое прибытие раньше прицепки - конец не известен: маршрут рейса опаздывает.
     */
    List<Stay> stays(Wagon w) {
        if (w.stays != null) {
            return w.stays;
        }
        w.effective.clear();
        Map<Long, List<Event>> byRoute = new LinkedHashMap<>();
        for (List<Event> list : List.of(w.facts, w.plans)) {
            for (Event e : list) {
                if (e.tripRoute() != null) {
                    byRoute.computeIfAbsent(e.tripRoute(), k -> new ArrayList<>()).add(e);
                }
            }
        }
        List<Stay> res = new ArrayList<>();
        byRoute.forEach((id, events) -> {
            Route route = routes.get(id);
            if (route != null && route.status != TripStatus.CANCELLED) {
                addStays(w, route, events, res);
            }
        });
        res.sort(Comparator.comparing(s -> s.beg));
        w.stays = res;
        return res;
    }

    private static void addStays(Wagon w, Route route, List<Event> events, List<Stay> res) {
        Stay open = null;
        for (Event e : events.stream().filter(Event::fact).toList()) {
            if (e.is(WagonLocationCause.DETACH)) {
                open = null;
            } else if (open == null) {
                open = new Stay(route, e.dt(), e);
            }
        }
        if (route.arrived != null) {
            if (open != null && open.beg.isBefore(route.arrived)) {
                open.end = route.arrived;
                open.endStation = route.arrivalStation;
                res.add(open);
            }
            return;
        }
        List<Event> plans = events.stream().filter(e -> !e.fact())
                .sorted(Comparator.<Event, OffsetDateTime>comparing(e -> route.floor(e.dt()))
                        .thenComparing(Event::dt).thenComparingLong(Event::order))
                .toList();
        for (Event e : plans) {
            OffsetDateTime at = route.floor(e.dt());
            if (e.is(WagonLocationCause.ATTACH)) {
                if (open == null) {
                    open = new Stay(route, at, e);
                }
            } else if (open != null) {
                w.effective.add(e);
                open.end = at;
                open.endStation = e.station();
                open.arrives = open.beg.isBefore(route.fin) && !at.isBefore(route.fin);
                if (at.isAfter(open.beg)) {
                    res.add(open);
                }
                open = null;
            }
        }
        if (open != null) {
            if (open.beg.isBefore(route.fin)) {
                open.end = route.fin;
                open.endStation = route.arrivalStation;
                open.arrives = true;
            } else {
                // отметить отправление неотмеченного маршрута рейса можно только после фактической прицепки: он доедет
                open.arrives = open.fact();
            }
            res.add(open);
        }
    }

    /** Плановая отцепка отцепляет вагон: к её времени он в составе. */
    boolean detaches(Wagon w, Event detach) {
        stays(w);
        return w.effective.contains(detach);
    }

    /** Ожидаемое пребывание вагона в момент at: начавшееся последним; вагон не в составе - null. */
    Stay stayAt(Wagon w, OffsetDateTime at) {
        return stays(w).stream().filter(s -> s.covers(at)).reduce((a, b) -> b).orElse(null);
    }

    /** Неотмеченные маршруты рейса, которыми по ожидаемому составу едет вагон, по отправлению. */
    List<Route> plannedRoutes(Wagon w) {
        Map<Long, Route> res = new LinkedHashMap<>();
        for (Stay s : stays(w)) {
            if (s.route.status == TripStatus.PLANNED && (s.end == null || s.end.isAfter(s.route.beg))
                    && (!s.beg.isAfter(s.route.beg) || s.fact())) {
                res.put(s.route.id, s.route);
            }
        }
        return res.values().stream().sorted(Comparator.comparing(r -> r.beg)).toList();
    }

    // --- расположение вагона

    /** Смены расположения по планам, по времени; в один момент - прибытие, отцепка, передача. */
    List<Move> moves(Wagon w) {
        List<Move> res = new ArrayList<>();
        Set<Long> arrivals = new HashSet<>();
        for (Stay s : stays(w)) {
            if (s.arrives && arrivals.add(s.route.id)) {
                OffsetDateTime dt = s.route.fin.isAfter(s.beg) ? s.route.fin : s.beg;
                res.add(new Move(dt, WagonLocationCause.ARRIVAL, s.route.id, LocationType.STATION,
                        s.route.arrivalStation, null));
            }
        }
        for (Event e : w.plans) {
            if (e.is(WagonLocationCause.DETACH) && detaches(w, e)) {
                res.add(new Move(e.dt(), e.cause(), e.tripRoute(), LocationType.STATION, e.station(), e));
            } else if (e.is(WagonLocationCause.TRANSFER) && !w.handedOver(e)) {
                res.add(new Move(e.dt(), e.cause(), null, e.to().locationType(), placeId(e.to()), e));
            }
        }
        // передача, которая ожидает приёма: вагон сдан, приём ожидается
        for (Event e : w.pendingTransfers()) {
            res.add(new Move(e.dt(), e.cause(), null, e.to().locationType(), placeId(e.to()), e));
        }
        res.sort(Comparator.comparing(Move::dt).thenComparingInt(m -> m.cause() == WagonLocationCause.ARRIVAL ? 0
                : m.cause() == WagonLocationCause.DETACH ? 1 : 2));
        return res;
    }

    /**
     * Где вагон в момент at по планам: по последней смене расположения не позже at, нет такой - где сейчас.
     *
     * @param except план передачи, который не учитывается; null - учитываются все
     */
    Spot spot(Wagon w, OffsetDateTime at, Event except) {
        Move last = null;
        for (Move m : moves(w)) {
            if (!m.dt().isAfter(at) && (except == null || m.event() != except)) {
                last = m;
            }
        }
        return last != null ? new Spot(last.type(), last.place(), last.dt(), last) : spot(w.location());
    }

    private static Spot spot(Location l) {
        return l == null ? new Spot(null, null, null, null) : new Spot(l.type(), l.place(), l.dbeg(), null);
    }

    /**
     * Где вагон в момент at с учётом маршрутов рейса: в составе - маршрут рейса (вагон, прицепленный фактом, до
     * отправления стоит на станции).
     *
     * @param plan true - по планам, false - только по фактам
     */
    Spot placeAt(Wagon w, OffsetDateTime at, boolean plan) {
        Location was = w.locationAt(at);
        if (!plan) {
            return spot(was != null ? was : w.location());
        }
        Stay stay = stayAt(w, at);
        if (stay != null && stay.route.active() && (!stay.fact() || !at.isBefore(stay.route.beg))) {
            OffsetDateTime since = stay.fact() && stay.beg.isBefore(stay.route.beg) ? stay.route.beg : stay.beg;
            return new Spot((long) LocationType.TRIP, stay.route.id, since, null);
        }
        Spot spot = spot(w, at, null);
        return spot.move() == null && was != null && at.isBefore(now) ? spot(was) : spot;
    }

    /** Участок расположения; в рейсе и у неизвестного места - null. */
    Long section(Long type, Long place) {
        if (type == null || place == null || type == LocationType.TRIP) {
            return null;
        }
        Point p = points(type).get(place);
        return p == null ? null : p.section();
    }

    String name(long type, Long place) {
        Point p = place == null ? null : points(type).get(place);
        return p == null ? "" : p.name();
    }

    /** Станции одного узла: та же станция или тот же участок. */
    boolean sameNode(long a, long b) {
        Long section = section((long) LocationType.STATION, a);
        return a == b || section != null && section.equals(section((long) LocationType.STATION, b));
    }

    private Map<Long, Point> points(long type) {
        return type == LocationType.STATION ? stations : type == LocationType.DEPOT ? depots : yards;
    }

    // --- общее

    static Long placeId(TransferPlace place) {
        return place.station() != null ? place.station() : place.depot() != null ? place.depot() : place.yard();
    }

    /** a раньше b; время сравнивается до миллисекунд: журналы вагона разделяют события одного момента микросекундой. */
    static boolean before(OffsetDateTime a, OffsetDateTime b) {
        return a.truncatedTo(ChronoUnit.MILLIS).isBefore(b.truncatedTo(ChronoUnit.MILLIS));
    }

    static OffsetDateTime time(DbRec rec, String field) {
        return rec.get(field) == null ? null : rec.getDateTimeTZ(field);
    }
}
