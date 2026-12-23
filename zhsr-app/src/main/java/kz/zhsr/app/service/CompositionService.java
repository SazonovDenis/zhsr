package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kiscore.utils.UtCnv;
import kz.kis.kisdbtools.ref.RefResolver;
import kz.kis.kisdbtools.repository.Db;
import kz.kis.kisdbtools.repository.DbRecMapper;
import kz.zhsr.app.auth.CurrentUser;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.constants.LogActionType;
import kz.zhsr.app.constants.LogChangeType;
import kz.zhsr.app.constants.TripRouteWagonChangeType;
import kz.zhsr.app.constants.TripRouteWagonPlanStatus;
import kz.zhsr.app.constants.WagonLocationCause;
import kz.zhsr.app.constants.WagonResponsiblePlanStatus;
import kz.zhsr.app.constants.WagonResponsibleTripPoint;
import kz.zhsr.app.dto.composition.AttachDetach;
import kz.zhsr.app.dto.composition.CompositionChange;
import kz.zhsr.app.dto.composition.CompositionChangeItem;
import kz.zhsr.app.dto.composition.CompositionMark;
import kz.zhsr.app.dto.composition.CompositionState;
import kz.zhsr.app.dto.composition.CompositionWagon;
import kz.zhsr.app.dto.composition.PlanProblem;
import kz.zhsr.app.dto.composition.TripComposition;
import kz.zhsr.app.dto.composition.WagonBusy;
import kz.zhsr.app.dto.composition.WagonCheck;
import kz.zhsr.app.dto.composition.WagonTrain;
import kz.zhsr.app.dto.ref.TrainRef;
import kz.zhsr.app.dto.ref.TripRef;
import kz.zhsr.app.dto.ref.TripRouteRef;
import kz.zhsr.app.dto.ref.UserRef;
import kz.zhsr.app.dto.ref.WagonRef;
import kz.zhsr.app.dto.trip.TripCrew;
import kz.zhsr.app.dto.trip.TripRestorePreview;
import kz.zhsr.app.dto.wagon.ResponsibleCandidate;
import kz.zhsr.core.constants.CrewDuty;
import kz.zhsr.core.constants.LocationType;
import kz.zhsr.core.constants.RoleType;
import kz.zhsr.core.constants.TripRouteWagonKind;
import kz.zhsr.core.constants.TripStatus;
import kz.zhsr.core.constants.WagonStatus;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Состав рейса (Ф-ПОЕ-02) и поезд вагона (Ф-ПОЕ-04): прицепка (с отцепкой от другого маршрута рейса), отцепка вагонов маршрута рейса, порядок
 * и нумерация вагонов, отцепка от поезда и расформирование поезда вне рейса - фактом и планом. Состав маршрута рейса -
 * техника «журнал и состояние» (doc/db-doc/journal-state-plan-fact.md): журнал состава (trip_route_wagon_change) хранит
 * события плана и факта, участие вагонов в маршруте рейса (trip_route_wagon) строит {@link TripRouteJournal}, участие в
 * поезде (train_wagon) - {@link TrainMembership}. Смена порядка не меняет журналы вагона.
 * <p>
 * Прицепка ставит вагон на позицию маршрута рейса: вагоны с неё сдвигаются назад; отцепка сдвигает вагоны за
 * отцепленным вперёд. Прицепка включает вагон и в поезд маршрута рейса - поезд первой прицепки маршрута рейса, а без
 * неё - поезд вагона или новый поезд; отцепка выводит вагон из поезда. Факт вносится временем не раньше последнего
 * факта маршрута рейса и вагона. Маршрут рейса в статусе «выполняется» меняется фактом только на промежуточной
 * остановке: вагон выходит на станцию остановки (или входит в рейс), вносится участок пробега.
 * <p>
 * Правила и права прицепки и отцепки (doc/tz.checks.md) проверяет {@link WagonChecker} по данным в памяти: он один и
 * для окон, и для сохранения. Методы write* только записывают проверенное.
 */
@Service
public class CompositionService {

    private static final List<Long> ACTIVE = List.of(TripStatus.PLANNED, TripStatus.IN_PROGRESS);

    /**
     * Прицепка или отцепка вагонов маршрута рейса или порядок и нумерация вагонов.
     *
     * @param wagons          id вагонов; прицепляются подряд с позиции seq; порядок и нумерация - все вагоны состава в
     *                        новом порядке
     * @param nums            прицепка, порядок и нумерация: номера вагонов в составе, по одному на вагон из wagons;
     *                        null (весь список или номер) - номер по порядку; у отцепки не нужны
     * @param fact            true - факт (уже совершилась), false - план
     * @param time            факт: фактическое время, null - сейчас; план: плановое время, null - время стоянки на
     *                        остановке по расписанию маршрута рейса
     * @param routeStation    остановка маршрута (route_station)
     * @param seq             прицепка: позиция первого вагона, с 1; null или больше числа вагонов - в конец
     * @param comment         основания, примечания; может быть пусто
     * @param responsibleUsrs ответственные за вагоны: у факта в маршруте рейса в статусе «выполняется» - пусто, если
     *                        не назначены; у плана - выбранные заранее: пусто - «не назначен», null - не выбраны
     */
    public record ChangeBody(List<Long> wagons, List<Integer> nums, boolean fact, OffsetDateTime time,
                             Long routeStation, Integer seq, String comment, List<Long> responsibleUsrs) {
    }

    /**
     * Отцепка вагона от поезда или расформирование поезда вне рейса.
     *
     * @param fact    true - факт, false - план
     * @param time    факт: фактическое время, null - сейчас; план: плановое время
     * @param comment основания, примечания
     */
    public record TrainBody(boolean fact, OffsetDateTime time, String comment) {
    }

    /**
     * Отметка исполнения плана.
     *
     * @param time            фактическое время; null - сейчас
     * @param seq             прицепка: фактическая позиция; null - позиция плана
     * @param num             прицепка: номер вагона в составе; null - номер плана, а занят он - свободный
     * @param comment         основания, примечания факта; null - как у плана
     * @param responsibleUsrs ответственные за вагон - у отметки в маршруте рейса в статусе «выполняется»; пусто - не
     *                        назначены
     */
    public record MarkBody(OffsetDateTime time, Integer seq, Integer num, String comment, List<Long> responsibleUsrs) {
    }

    /**
     * Прицепка или отцепка, для которой нужны предупреждения до сохранения.
     *
     * @param changeType   константы TripRouteWagonChangeType
     * @param time         время; null - сейчас
     * @param routeStation остановка маршрута рейса
     * @param plan         исправляемый или отмечаемый план; null - новая запись
     */
    public record ProblemsQuery(List<Long> wagons, int changeType, boolean fact,
                                @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime time,
                                Long routeStation, Long plan) {
    }

    /**
     * Где совершается изменение состава.
     *
     * @param route        маршрут рейса (CompositionSql.tripRoute); null - вне рейса: отцепка от поезда на станции
     * @param inProgress   маршрут рейса в статусе «выполняется»: факт меняет журналы вагона
     * @param routeStation остановка маршрута; null - вне рейса
     * @param station      станция; 0 - не задана
     * @param stopIndex    номер остановки среди остановок маршрута, с 0; вне рейса -1
     * @param stopCount    число остановок маршрута; вне рейса 0
     * @param stopTime     время стоянки на остановке по расписанию маршрута рейса; вне рейса null
     */
    private record Place(DbRec route, boolean inProgress, Long routeStation, long station, int stopIndex,
                         int stopCount, OffsetDateTime stopTime) {

        static Place station(long station) {
            return new Place(null, false, null, station, -1, 0, null);
        }

        long tripRoute() {
            return route.getLong("id");
        }

        long trip() {
            return route.getLong("trip");
        }
    }

    private final Db db;
    private final CurrentUserService currentUserService;
    private final TripRouteJournal journal;
    private final TrainMembership trainMembership;
    private final WagonJournal wagonJournal;
    private final WagonRun wagonRun;
    private final ResponsibleService responsibleService;
    private final TripResponsibleService tripResponsibleService;
    private final TripRouteJournalStore journalStore;
    private final RefResolver refResolver;
    private final WagonPlans wagonPlans;
    private final ActionLog actionLog;

    public CompositionService(Db db, CurrentUserService currentUserService, TripRouteJournal journal,
                              TrainMembership trainMembership, WagonJournal wagonJournal, WagonRun wagonRun,
                              ResponsibleService responsibleService, TripResponsibleService tripResponsibleService,
                              TripRouteJournalStore journalStore, RefResolver refResolver,
                              WagonPlans wagonPlans,
                              ActionLog actionLog) {
        this.actionLog = actionLog;
        this.db = db;
        this.currentUserService = currentUserService;
        this.journal = journal;
        this.trainMembership = trainMembership;
        this.wagonJournal = wagonJournal;
        this.wagonRun = wagonRun;
        this.responsibleService = responsibleService;
        this.tripResponsibleService = tripResponsibleService;
        this.journalStore = journalStore;
        this.refResolver = refResolver;
        this.wagonPlans = wagonPlans;
    }

    // --- чтение

    /**
     * Состав рейса (GET /trips/{id}/composition, Ф-ПОЕ-02): маршруты рейса по порядку, журнал всех маршрутов рейса
     * (записи Факта и ожидающие записи Плана), участие вагонов обоих слоёв, вагоны с текущим расположением.
     */
    public TripComposition card(long trip) throws Exception {
        CurrentUser me = currentUserService.get();
        DbRec tripRec = db.loadRec("trip", trip);
        if (tripRec == null) {
            throw ApiException.notFound("Рейс не найден");
        }
        TripComposition card = new TripComposition();
        card.setTrip(new TripRef(trip));
        card.setTripStatusType(tripRec.getLong("trip_status_type"));
        List<DbRec> routes = db.loadSql(CompositionSql.tripRoutes(), Map.of("trip", trip));
        List<Long> ids = routes.stream().map(r -> r.getLong("id")).toList();
        List<CompositionMark> marks = new ArrayList<>();
        List<DbRec> recs = new ArrayList<>();
        List<DbRec> cancelledPlans = new ArrayList<>();
        List<CompositionState> states = new ArrayList<>();
        boolean couple = isPlanner(me);
        boolean active = false;
        for (DbRec r : routes) {
            long id = r.getLong("id");
            CompositionMark mark = DbRecMapper.toObject(r, CompositionMark.class);
            mark.setTripRoute(new TripRouteRef(id));
            mark.setLastFactDt(journal.lastFact(id));
            fillStops(mark, r);
            marks.add(mark);
            recs.addAll(journalOf(id));
            List<CompositionState> own = db.loadList("trip_route_wagon", Map.of("trip_route", id),
                    CompositionState.class);
            long status = r.getLong("trip_status_type");
            ActionLog.Author cancelled = status != TripStatus.CANCELLED ? null : actionLog.tripRouteCancellation(id);
            if (cancelled != null) {
                mark.setCancelledByUsr(new UserRef(cancelled.usr()));
                mark.setCancelledDt(cancelled.dt());
                own = own.stream().filter(st -> st.getKind() == TripRouteWagonKind.FACT)
                        .collect(Collectors.toCollection(ArrayList::new));
                List<DbRec> plans = cancelledPlans(id, cancelled.action());
                own.addAll(journal.expected(id, plans));
                cancelledPlans.addAll(plans);
            }
            states.addAll(own);
            active |= ACTIVE.contains(status);
            if (!couple && status == TripStatus.IN_PROGRESS) {
                couple = isChief(r, me) || isMaster(r, me);
            }
        }
        recs.sort(TripRouteJournalStore.JOURNAL_ORDER);
        card.setTripRoutes(marks);
        card.setChanges(changes(recs, me));
        cancelledPlans.sort(TripRouteJournalStore.JOURNAL_ORDER);
        card.setCancelled(changes(cancelledPlans, me));
        states.sort(Comparator.comparingLong(CompositionState::getTripRoute)
                .thenComparingInt(CompositionState::getKind).thenComparing(CompositionState::getDbeg)
                .thenComparingInt(CompositionState::getSeq));
        card.setStates(states);
        Set<Long> wagons = new LinkedHashSet<>();
        states.forEach(s -> wagons.add(s.getWagon()));
        for (CompositionChange c : card.getChanges()) {
            if (c.getWagon() != null) {
                wagons.add(c.getWagon().getId());
            }
            c.getTripRouteWagonChangeItem().forEach(item -> wagons.add(item.getWagon().getId()));
        }
        card.setCompositionWagons(wagons(List.copyOf(wagons), CompositionWagon.class));
        card.setCanEdit(isPlanner(me) && active);
        card.setCanCouple(couple && active);
        refResolver.resolve(card);
        refResolver.resolve(card.getTripRoutes());
        return card;
    }

    /**
     * Планы операций с составом маршрута рейса, отменённые тем же действием action, что и сам маршрут рейса. Планы,
     * отменённые раньше, не входят. По ним строится состав отменённого маршрута рейса, каким он был до отмены.
     */
    private List<DbRec> cancelledPlans(long tripRoute, long action) throws Exception {
        List<Long> ids = actionLog.records(ActionLog.WAGON_CHANGE, action, LogChangeType.CANCELLED);
        return ids.isEmpty() ? List.of() : journalStore.list(Map.of("id", ids, "trip_route", tripRoute,
                "plan_status", TripRouteWagonPlanStatus.CANCELLED));
    }

    /** Остановки маршрута и время стоянки на них по расписанию маршрута рейса. */
    private void fillStops(CompositionMark mark, DbRec route) throws Exception {
        List<DbRec> stops = stops(route.getLong("route"));
        Map<Long, OffsetDateTime> stationTimes = stationTimes(route);
        List<Long> stations = new ArrayList<>();
        List<Long> ids = new ArrayList<>();
        List<OffsetDateTime> times = new ArrayList<>();
        for (DbRec s : stops) {
            stations.add(s.getLong("station"));
            ids.add(s.getLong("id"));
            times.add(stationTimes.get(s.getLong("id")));
        }
        mark.setStops(stations);
        mark.setRouteStations(ids);
        mark.setStopTimes(times);
    }

    /**
     * Время стоянки маршрута рейса на станциях маршрута по расписанию - по id route_station, и у станций следования:
     * плановое отправление плюс время от начальной станции ({@link RouteService#stationMinutes}).
     */
    private Map<Long, OffsetDateTime> stationTimes(DbRec route) throws Exception {
        List<DbRec> all = allStations(route.getLong("route"));
        List<Integer> minutes = RouteService.stationMinutes(all);
        OffsetDateTime start = route.getDateTimeTZ("planned_dt");
        Map<Long, OffsetDateTime> res = new HashMap<>();
        for (int i = 0; i < all.size(); i++) {
            res.put(all.get(i).getLong("id"), start.plusMinutes(minutes.get(i)));
        }
        return res;
    }

    /** Станции маршрута по порядку, со станциями следования. */
    private List<DbRec> allStations(long route) throws Exception {
        return db.loadList("route_station", Map.of("route", route)).stream()
                .sorted(Comparator.comparingInt(a -> a.getInt("seq")))
                .toList();
    }

    /** Остановки маршрута по порядку. */
    private List<DbRec> stops(long route) throws Exception {
        return db.loadList("route_station", Map.of("route", route, "have_stop", true)).stream()
                .sorted(Comparator.comparingInt(a -> a.getInt("seq")))
                .toList();
    }

    /**
     * Вагоны маршрута рейса на время маршрута рейса: до отправления - ожидаемый состав на плановое отправление (не
     * раньше последнего факта маршрута рейса) и вагоны, которые прицепят на остановках; в пути - факт с отправления и
     * ожидаемые прицепки до прибытия; после прибытия - факт маршрута рейса. Едет ли вагон (riding): до отправления - в
     * составе на отправлении, в пути - сейчас в этом маршруте рейса, после - в составе на прибытии. У отменённого
     * маршрута рейса - состав, который ожидался до отмены. По позиции:
     * сначала едущие.
     *
     * @param route   маршрут рейса (CompositionSql.tripRoute)
     * @param changes прицепки и отцепки маршрута рейса (routeChanges): у каждого вагона - свои
     */
    List<TripCrew.Wagon> routeWagons(DbRec route, List<CompositionChange> changes) throws Exception {
        long id = route.getLong("id");
        long status = route.getLong("trip_status_type");
        OffsetDateTime now = OffsetDateTime.now();
        OffsetDateTime arrival = route.getDateTimeTZ("arrival");
        List<DbRec> recs = new ArrayList<>();
        OffsetDateTime moment;
        if (status == TripStatus.IN_PROGRESS) {
            moment = now;
            recs.addAll(between(id, TripRouteWagonKind.FACT, route.getDateTimeTZ("departed_dt"), now.plusNanos(1000)));
            if (arrival.isAfter(now)) {
                recs.addAll(between(id, TripRouteWagonKind.PLAN, now, arrival));
            }
        } else if (status == TripStatus.DONE) {
            moment = route.getDateTimeTZ("arrived_dt");
            recs.addAll(between(id, TripRouteWagonKind.FACT, route.getDateTimeTZ("departed_dt"),
                    moment.plusNanos(1000)));
        } else {
            OffsetDateTime last = journal.lastFact(id);
            OffsetDateTime planned = route.getDateTimeTZ("planned_dt");
            moment = last != null && last.isAfter(planned) ? last : planned;
            OffsetDateTime to = arrival.isAfter(moment) ? arrival : moment.plusNanos(1000);
            recs.addAll(status == TripStatus.CANCELLED ? cancelledBetween(id, moment, to)
                    : between(id, TripRouteWagonKind.PLAN, moment, to));
        }
        // одна строка на вагон: запись на момент moment, иначе первая в промежутке; запись, закрытая прибытием, у
        // выполненного маршрута рейса - на момент прибытия
        Map<Long, DbRec> byWagon = new LinkedHashMap<>();
        Set<Long> atMoment = new HashSet<>();
        for (DbRec r : recs) {
            long wagon = r.getLong("wagon");
            OffsetDateTime dend = r.get("dend") == null ? null : r.getDateTimeTZ("dend");
            boolean covers = !r.getDateTimeTZ("dbeg").isAfter(moment)
                    && (dend == null || dend.isAfter(moment) || status == TripStatus.DONE && dend.isEqual(moment));
            if (covers && atMoment.add(wagon)) {
                byWagon.put(wagon, r);
            } else {
                byWagon.putIfAbsent(wagon, r);
            }
        }
        Map<Long, TripCrew.Wagon> info = new HashMap<>();
        for (TripCrew.Wagon w : wagons(List.copyOf(byWagon.keySet()), TripCrew.Wagon.class)) {
            info.put(w.getWagon(), w);
        }
        List<TripCrew.Wagon> res = new ArrayList<>();
        for (Map.Entry<Long, DbRec> e : byWagon.entrySet()) {
            TripCrew.Wagon w = info.get(e.getKey());
            w.setSeq(e.getValue().getInt("seq"));
            w.setNum(e.getValue().getInt("num"));
            w.setRiding(status == TripStatus.IN_PROGRESS
                    ? Objects.equals(w.getLocationType(), (long) LocationType.TRIP) && w.getTripRoute() != null
                    && w.getTripRoute().getId() == id
                    : atMoment.contains(e.getKey()));
            w.setChanges(changes.stream()
                    .filter(c -> c.getWagon() != null && c.getWagon().getId() == e.getKey()).toList());
            res.add(w);
        }
        Map<Long, OffsetDateTime> starts = new HashMap<>();
        byWagon.forEach((wagon, r) -> starts.put(wagon, r.getDateTimeTZ("dbeg")));
        res.sort(Comparator.comparing((TripCrew.Wagon w) -> !w.isRiding())
                .thenComparing(w -> w.isRiding() ? OffsetDateTime.MIN : starts.get(w.getWagon()))
                .thenComparingInt(TripCrew.Wagon::getSeq));
        return res;
    }

    /** Ожидаемый состав отменённого маршрута рейса до отмены, как {@link #between}; истории отмены нет - пусто. */
    private List<DbRec> cancelledBetween(long tripRoute, OffsetDateTime from, OffsetDateTime to) throws Exception {
        ActionLog.Author cancelled = actionLog.tripRouteCancellation(tripRoute);
        List<DbRec> res = new ArrayList<>();
        if (cancelled == null) {
            return res;
        }
        for (CompositionState st : journal.expected(tripRoute, cancelledPlans(tripRoute, cancelled.action()))) {
            if (st.getDbeg().isBefore(to) && (st.getDend() == null || st.getDend().isAfter(from))) {
                DbRec rec = new DbRec();
                rec.put("wagon", st.getWagon());
                rec.put("seq", st.getSeq());
                rec.put("num", st.getNum());
                rec.put("dbeg", st.getDbeg());
                rec.put("dend", st.getDend());
                res.add(rec);
            }
        }
        res.sort(Comparator.comparing(r -> r.getDateTimeTZ("dbeg")));
        return res;
    }

    private List<DbRec> between(long tripRoute, int kind, OffsetDateTime from, OffsetDateTime to) throws Exception {
        return db.loadSql(CompositionSql.statesBetween(), Map.of("tripRoute", tripRoute, "kind", kind,
                "from", from, "to", to));
    }

    /** Операции с составом маршрута рейса: записи Факта и ожидающие записи Плана, по времени. */
    List<CompositionChange> routeChanges(long tripRoute) throws Exception {
        return changes(journalOf(tripRoute), currentUserService.get());
    }

    /**
     * Планы маршрута рейса со статусом status, по времени: отменённые (их можно вернуть) или отработанные.
     *
     * @param status статус плана - TripRouteWagonPlanStatus
     */
    List<CompositionChange> routePlans(long tripRoute, int status) throws Exception {
        List<DbRec> recs = journalStore.list(Map.of("trip_route", tripRoute, "kind", TripRouteWagonKind.PLAN,
                "plan_status", status));
        CurrentUser me = currentUserService.get();
        List<CompositionChange> res = changes(recs, me);
        if (status == TripRouteWagonPlanStatus.DONE && !res.isEmpty()) {
            // отработанный план: факт, который его отработал; отменить подтверждение - удалить этот факт (undo)
            Map<Long, CompositionChange> byPlan = new HashMap<>();
            for (CompositionChange f : changes(journalStore.list(Map.of("trip_route_wagon_change_plan",
                    res.stream().map(CompositionChange::getId).toList(), "kind", TripRouteWagonKind.FACT)), me)) {
                byPlan.put(f.getTripRouteWagonChangePlan(), f);
            }
            for (CompositionChange c : res) {
                CompositionChange f = byPlan.get(c.getId());
                if (f != null) {
                    c.setFact(f.getId());
                    c.setCanUndo(f.isCanUndo());
                }
            }
        }
        return res;
    }

    /**
     * Перенести ожидающие планы маршрута рейса вслед за его расписанием (после правки планового отправления): время
     * каждого плана сдвигается на shift; ожидаемый состав перестраивается. Вызывается внутри транзакции.
     */
    void shiftRoutePlans(long tripRoute, Duration shift) throws Exception {
        List<DbRec> plans = waiting(tripRoute);
        for (DbRec p : plans) {
            journalStore.update(Map.of("id", p.getLong("id"), "dt", p.getDateTimeTZ("dt").plus(shift)));
        }
        journal.rebuildPlan(tripRoute);
        trainMembership.rebuild(wagonsOf(plans));
        evictCrew(tripRoute);
    }

    /**
     * Отменить ожидающие планы маршрута рейса (отмена маршрута рейса или смена его маршрута) - как отмена плана:
     * ожидаемый состав перестраивается, вагоны отменённых прицепок освобождаются от планов ответственных. Вызывается
     * внутри транзакции.
     */
    void cancelRoutePlans(long tripRoute) throws Exception {
        List<DbRec> plans = waiting(tripRoute);
        if (plans.isEmpty()) {
            return;
        }
        for (DbRec p : plans) {
            journalStore.update(Map.of("id", p.getLong("id"), "plan_status", TripRouteWagonPlanStatus.CANCELLED));
        }
        journal.rebuildPlan(tripRoute);
        for (DbRec p : plans) {
            if (TripRouteJournalStore.isType(p, TripRouteWagonChangeType.ATTACH)) {
                tripResponsibleService.releasePlanned(tripRoute, p.getLong("wagon"));
            }
        }
        trainMembership.rebuild(wagonsOf(plans));
        evictCrew(tripRoute);
    }

    /** Ожидающие планы маршрута рейса на станции отправления: их надо отметить или отменить до отправления. */
    List<CompositionChange> pendingBefore(long tripRoute, long departureRouteStation) throws Exception {
        List<DbRec> recs = waiting(tripRoute).stream()
                .filter(c -> Objects.equals(c.getLong("route_station"), departureRouteStation))
                .toList();
        return changes(recs, currentUserService.get());
    }

    /**
     * Занятость вагонов в маршрутах рейса с времени from (GET /composition/busy): ожидаемый состав маршрутов рейса (в
     * нём и вагоны по факту), который не закончился к from.
     */
    public List<WagonBusy> busy(List<Long> wagons, OffsetDateTime from) throws Exception {
        currentUserService.get();
        if (wagons == null || wagons.isEmpty()) {
            return new ArrayList<>();
        }
        List<WagonBusy> res = new ArrayList<>();
        for (DbRec r : db.loadSql(CompositionSql.busy(), Map.of("wagons", wagons,
                "from", from == null ? OffsetDateTime.now() : from, "plan", TripRouteWagonKind.PLAN))) {
            WagonBusy b = new WagonBusy();
            b.setNumber(r.getString("number"));
            b.setTripRoute(new TripRouteRef(r.getLong("trip_route")));
            b.setDbeg(r.getDateTimeTZ("beg"));
            b.setDend(r.get("fin") == null ? null : r.getDateTimeTZ("fin"));
            res.add(b);
        }
        refResolver.resolve(res);
        return res;
    }

    /** Занятость вагонов по факту: маршруты рейса, в которых вагоны находятся сейчас. */
    List<WagonBusy> factBusy(List<Long> wagons) throws Exception {
        return wagonPlans.factBusy(wagons).stream().map(p -> {
            WagonBusy b = new WagonBusy();
            b.setNumber(p.getWagon().getNumber());
            b.setTripRoute(p.getTripRoute());
            b.setDbeg(p.getDbeg());
            b.setDend(p.getDend());
            return b;
        }).toList();
    }

    /**
     * Что будет мешать будущим планам вагонов, если сохранить прицепку или отцепку (GET
     * /trip-routes/{id}/wagon-problems) - предупреждения диалогов до сохранения. Можно ли сохранить, проверяет
     * сохранение.
     */
    public List<PlanProblem> wagonProblems(long tripRoute, ProblemsQuery query) throws Exception {
        currentUserService.get();
        requireRoute(tripRoute);
        if (query.wagons() == null || query.wagons().isEmpty()) {
            return new ArrayList<>();
        }
        Checked checked = check(tripRoute, query.changeType(), query.wagons(), query.fact(), query.time(),
                query.routeStation(), query.plan());
        refResolver.resolve(checked.verdict().problems());
        return checked.verdict().problems();
    }

    /**
     * Предупреждения перед действием над записью журнала (GET /composition-journal/{id}/wagon-problems): что будет
     * мешать планам вагона после отмены плана, возврата плана или удаления факта. У порядка и нумерации пусто.
     *
     * @param action cancel - отмена плана, restore - возврат плана, undo - удаление факта
     */
    public List<PlanProblem> journalProblems(long changeId, String action) throws Exception {
        currentUserService.get();
        DbRec change = requireChange(changeId);
        if (TripRouteJournalStore.isSeq(change)) {
            return new ArrayList<>();
        }
        return switch (action) {
            case "cancel" -> wagonPlans.afterCancel(change);
            case "restore" -> wagonPlans.afterRestore(change);
            case "undo" -> wagonPlans.afterUndo(change);
            default -> throw ApiException.badRequest("Неизвестное действие над записью журнала");
        };
    }

    /**
     * Поезд вагона (GET /wagons/{id}/train, Ф-ПОЕ-04): вагоны поезда по факту по порядку последнего маршрута рейса;
     * можно ли отцепить вагон от поезда и расформировать поезд вне рейса.
     */
    public WagonTrain wagonTrain(long wagon) throws Exception {
        CurrentUser me = currentUserService.get();
        requireWagon(wagon);
        WagonTrain res = new WagonTrain();
        Long train = trainMembership.currentTrain(wagon);
        if (train != null) {
            res.setTrain(new TrainRef(train));
            List<Long> wagons = trainMembership.currentWagons(train);
            res.setWagons(wagons.stream().map(WagonRef::new).toList());
        }
        DbRec info = db.loadRec("wagon_info", Map.of("wagon", wagon));
        boolean riding = UtCnv.toLong(info.get("location_type")) == LocationType.TRIP;
        if (!isPlanner(me)) {
            res.setDisabledReason("Отцепляет от поезда планировщик вагонов");
        } else if (train == null) {
            res.setDisabledReason("Вагон не в поезде");
        } else if (riding) {
            res.setDisabledReason("Вагон едет в маршруте рейса: отцепка оформляется в рейсе");
        }
        refResolver.resolve(res);
        return res;
    }

    // --- прицепка и отцепка

    /**
     * Проверенная операция.
     *
     * @param time время операции: заданное; у факта по умолчанию - сейчас, у плана - время стоянки по расписанию
     */
    record Checked(WagonPlans.Verdict verdict, OffsetDateTime time) {
    }

    /** Проверить прицепку или отцепку вагонов (changeType - TripRouteWagonChangeType). */
    private Checked check(long tripRoute, int changeType, List<Long> wagons, boolean fact, OffsetDateTime chosen,
                          Long routeStation, Long plan) throws Exception {
        WagonModel m = wagonPlans.loadForCheck(wagons, List.of(tripRoute), chosen);
        OffsetDateTime time = operationTime(m, tripRoute, routeStation, fact, chosen);
        int cause = changeType == TripRouteWagonChangeType.ATTACH ? WagonLocationCause.ATTACH
                : WagonLocationCause.DETACH;
        List<List<WagonPlanner.Operation>> ops = wagons.stream().map(w -> List.of(WagonPlanner.Operation.change(cause,
                w, fact, time, tripRoute, routeStation, plan, null))).toList();
        return new Checked(wagonPlans.check(m, ops, false), time);
    }

    /** Время операции на маршруте рейса; у плана без времени и остановки - null. */
    static OffsetDateTime operationTime(WagonModel m, long tripRoute, Long routeStation, boolean fact,
                                        OffsetDateTime chosen) {
        if (fact) {
            // минута в будущем - погрешность часов: сейчас
            return chosen == null || chosen.isAfter(m.now) && !chosen.isAfter(m.now.plusMinutes(1)) ? m.now : chosen;
        }
        if (chosen != null) {
            return chosen;
        }
        WagonModel.Route route = m.routes.get(tripRoute);
        WagonModel.Stop stop = route == null ? null : route.stop(routeStation);
        return stop == null ? null : stop.dt();
    }

    /** Прицепить вагоны к маршруту рейса фактом или планом: подряд с позиции body.seq. */
    @Transactional
    public TripComposition attach(long tripRoute, ChangeBody body) throws Exception {
        actionLog.start(LogActionType.ATTACH);
        requireRoute(tripRoute);
        List<Long> wagons = wagons(body.wagons());
        Map<Long, Integer> nums = nums(body.wagons(), body.nums());
        Checked checked = check(tripRoute, TripRouteWagonChangeType.ATTACH, wagons, body.fact(), body.time(),
                body.routeStation(), null);
        List<WagonChecker.Check> checks = checked.verdict().checks();
        checkComposition(checks, tripRoute, TripRouteWagonChangeType.ATTACH, body.fact(), checked.time(),
                body.routeStation(), nums, body.responsibleUsrs());
        WagonPlans.require(checked.verdict());
        writeAttach(tripRoute, body, wagons, nums, checked.time(), targetPlans(checks));
        return card(requireRoute(tripRoute).getLong("trip"));
    }

    /** Ожидающие планы, которые отработала целевая операция, по вагону; без плана вагона в map нет. */
    static Map<Long, Long> targetPlans(List<WagonChecker.Check> checks) {
        Map<Long, Long> res = new HashMap<>();
        for (WagonChecker.Check c : checks) {
            Long plan = c.plans.isEmpty() ? null : c.plans.get(c.plans.size() - 1);
            if (plan != null) {
                res.put(c.wagon, plan);
            }
        }
        return res;
    }

    /**
     * Дополнить проверку вагонов правилами состава: номера свободны и не повторяются, выбранных ответственных можно
     * назначить. Маршрут рейса или остановка не заданы - эти правила не проверяются.
     *
     * @param nums заданные номера по вагону; у отцепки пусто
     */
    void checkComposition(List<WagonChecker.Check> checks, long tripRoute, int changeType, boolean fact,
                          OffsetDateTime time, Long routeStation, Map<Long, Integer> nums, List<Long> responsibles)
            throws Exception {
        if (time == null || routeStation == null) {
            return;
        }
        DbRec rs = db.loadRec("route_station", routeStation);
        DbRec route = requireRoute(tripRoute);
        if (rs == null || !Objects.equals(rs.getLong("route"), route.getLong("route"))) {
            return;
        }
        if (!nums.isEmpty()) {
            Set<Long> own = checks.stream().map(c -> c.wagon).collect(Collectors.toSet());
            Set<Integer> used = composition(tripRoute, fact, time).stream()
                    .filter(i -> !own.contains(i.wagon())).map(TripRouteJournalStore.Item::num)
                    .collect(Collectors.toSet());
            for (WagonChecker.Check c : checks) {
                Integer num = nums.get(c.wagon);
                if (num != null && num < 1) {
                    c.block("Номер вагона в составе - с 1");
                } else if (num != null && !used.add(num)) {
                    c.block("Номер {num} в составе уже занят: укажите другой", "num", num);
                }
            }
        }
        if (responsibles != null) {
            checkResponsibles(checks, placeAny(route, routeStation), changeType, fact, responsibles);
        }
    }

    /** Выбранных ответственных можно назначить: фактом в пути и планом. */
    private void checkResponsibles(List<WagonChecker.Check> checks, Place place, int changeType, boolean fact,
                                   List<Long> usrs) throws Exception {
        boolean attach = changeType == TripRouteWagonChangeType.ATTACH;
        boolean departure = place.stopIndex() == 0;
        try {
            if (fact) {
                if (place.inProgress()) {
                    responsibleService.check(usrs, place.station(), place.trip());
                }
                return;
            }
            if (departure && attach) {
                requireCrew(usrs, place.trip());
            } else {
                responsibleService.check(usrs, place.station(), place.trip());
            }
        } catch (ApiException e) {
            checks.forEach(c -> c.block(e.getMsg()));
            return;
        }
        if (attach && !departure) {
            for (WagonChecker.Check c : checks) {
                if (!holdsResponsibles(place.tripRoute(), c.wagon, changeType, place)) {
                    c.block("Вагон на отправлении маршрута рейса уже в составе: ответственных для прицепки в пути "
                            + "выбирают при отметке выполнения");
                }
            }
        }
    }

    /**
     * Записать проверенную прицепку вагонов.
     *
     * @param nums  заданные номера по вагону
     * @param plans отработанные планы по вагону
     */
    void writeAttach(long tripRoute, ChangeBody body, List<Long> wagons, Map<Long, Integer> nums, OffsetDateTime time,
                     Map<Long, Long> plans) throws Exception {
        Place place = placeAny(requireRoute(tripRoute), body.routeStation());
        try {
            int kind = body.fact() ? TripRouteWagonKind.FACT : TripRouteWagonKind.PLAN;
            int seq = position(tripRoute, kind, time, body.seq());
            List<Integer> all = attachNums(composition(tripRoute, body.fact(), time), wagons, nums, seq);
            for (int i = 0; i < wagons.size(); i++) {
                long wagon = wagons.get(i);
                if (body.fact()) {
                    insertFact(place, wagon, TripRouteWagonChangeType.ATTACH, time, seq + i, all.get(i),
                            plans.get(wagon), false, body.comment(), body.responsibleUsrs());
                } else {
                    insertPlan(place, wagon, TripRouteWagonChangeType.ATTACH, time, seq + i, all.get(i),
                            body.comment(), body.responsibleUsrs());
                }
            }
            if (body.fact()) {
                journal.applyFact(tripRoute, time);
            }
            journal.rebuildPlan(tripRoute);
            trainMembership.rebuild(wagons);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        evictCrew(tripRoute);
    }

    /**
     * Где вагоны пришлось бы отцепить перед прицепкой (GET /trip-routes/{id}/attach-detaches): вагон в составе
     * другого маршрута рейса, который проходит станцию узла прицепки, - отцепка от него на этой станции
     * ({@link WagonChecker#detachOf}). Формирующую операцию из этих данных составляет окно прицепки.
     */
    public List<AttachDetach> attachDetaches(long tripRoute, ProblemsQuery query) throws Exception {
        currentUserService.get();
        requireRoute(tripRoute);
        List<AttachDetach> res = new ArrayList<>();
        if (query.routeStation() == null || query.wagons() == null || query.wagons().isEmpty()) {
            return res;
        }
        DbRec rs = db.loadRec("route_station", query.routeStation());
        if (rs == null) {
            return res;
        }
        WagonModel m = wagonPlans.loadForCheck(query.wagons(), List.of(tripRoute), query.time());
        OffsetDateTime time = query.time() == null ? m.now : query.time();
        for (WagonModel.Wagon w : m.wagons.values()) {
            AttachDetach d = WagonChecker.detachOf(m, w, tripRoute, rs.getLong("station"), query.fact(), time);
            if (d != null) {
                res.add(d);
            }
        }
        refResolver.resolve(res);
        return res;
    }

    /** Проверка отцепки по вагонам перед сохранением (POST /trip-routes/{id}/detach-check). */
    public List<WagonCheck> detachCheck(long tripRoute, ChangeBody body) throws Exception {
        requireRoute(tripRoute);
        List<Long> wagons = body.wagons() == null ? List.of()
                : body.wagons().stream().filter(Objects::nonNull).distinct().toList();
        return wagons.isEmpty() ? List.of() : WagonPlans.dto(checkDetach(tripRoute, body, wagons).verdict().checks());
    }

    private Checked checkDetach(long tripRoute, ChangeBody body, List<Long> wagons) throws Exception {
        Checked checked = check(tripRoute, TripRouteWagonChangeType.DETACH, wagons, body.fact(), body.time(),
                body.routeStation(), null);
        checkComposition(checked.verdict().checks(), tripRoute, TripRouteWagonChangeType.DETACH, body.fact(),
                checked.time(), body.routeStation(), Map.of(), body.responsibleUsrs());
        return checked;
    }

    /** Отцепить вагоны от маршрута рейса фактом или планом (POST /trip-routes/{id}/detach). */
    @Transactional
    public TripComposition detach(long tripRoute, ChangeBody body) throws Exception {
        actionLog.start(LogActionType.DETACH);
        requireRoute(tripRoute);
        List<Long> wagons = wagons(body.wagons());
        Checked checked = checkDetach(tripRoute, body, wagons);
        WagonPlans.require(checked.verdict());
        writeDetach(tripRoute, body.routeStation(), wagons, body.fact(), checked.time(), body.comment(),
                body.responsibleUsrs(), targetPlans(checked.verdict().checks()));
        return card(requireRoute(tripRoute).getLong("trip"));
    }

    /**
     * Записать проверенную отцепку вагонов; станция - остановка или станция следования (отцепка перед прицепкой).
     *
     * @param plans отработанные планы по вагону
     */
    void writeDetach(long tripRoute, long routeStation, List<Long> wagons, boolean fact, OffsetDateTime time,
                     String comment, List<Long> responsibles, Map<Long, Long> plans) throws Exception {
        Place place = placeAny(requireRoute(tripRoute), routeStation);
        try {
            for (long wagon : wagons) {
                if (fact) {
                    insertFact(place, wagon, TripRouteWagonChangeType.DETACH, time, null, null, plans.get(wagon),
                            false, comment, responsibles);
                } else {
                    insertPlan(place, wagon, TripRouteWagonChangeType.DETACH, time, null, null, comment,
                            responsibles);
                }
            }
            if (fact) {
                journal.applyFact(tripRoute, time);
            }
            journal.rebuildPlan(tripRoute);
            trainMembership.rebuild(wagons);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        evictCrew(tripRoute);
    }

    /** Записать план прицепки или отцепки и выбранных ответственных. Участие строит вызывающий. */
    private void insertPlan(Place place, long wagon, int changeType, OffsetDateTime time, Integer seq, Integer num,
                            String comment, List<Long> responsibles) throws Exception {
        long tripRoute = place.tripRoute();
        journalStore.insert(changeValues(TripRouteWagonKind.PLAN, time, place, null, comment), wagon, changeType,
                seq, num, trainFor(tripRoute, wagon, TripRouteWagonKind.PLAN, time), Map.of());
        setPlanResponsibles(tripRoute, wagon, changeType, place, time, responsibles);
    }

    /**
     * Задать порядок и нумерацию вагонов маршрута рейса фактом или планом (POST /trip-routes/{id}/seq): body.wagons -
     * все вагоны состава в новом порядке, body.nums - их номера: факт - вагоны текущего состава, план - ожидаемого
     * состава на плановое время.
     */
    @Transactional
    public TripComposition seq(long tripRoute, ChangeBody body) throws Exception {
        actionLog.start(LogActionType.SEQ_NUM);
        CurrentUser me = currentUserService.get();
        Place place = placeFor(tripRoute, body.routeStation());
        requireRight(me, place, body.fact());
        List<TripRouteJournalStore.Item> items = seqItems(body.wagons(), body.nums());
        OffsetDateTime time = time(body.fact(), body.time(), place);
        try {
            requireRouteFactTime(tripRoute, time);
            requireNewSeqNum(composition(tripRoute, body.fact(), time), items);
            if (body.fact()) {
                insertSeqFact(tripRoute, items, time, place, null, body.comment());
                journal.applyFact(tripRoute, time);
            } else {
                journalStore.insertSeq(changeValues(TripRouteWagonKind.PLAN, time, place, null, body.comment()),
                        items);
            }
            journal.rebuildPlan(tripRoute);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        evictCrew(tripRoute);
        return card(place.trip());
    }

    // --- поезд вне рейса

    /**
     * Отцепить вагон от поезда на станции фактом или планом (POST /wagons/{id}/train-detach, Ф-ПОЕ-04): вагон стоит
     * на станции и не едет в маршруте рейса; журналы вагона не меняются.
     */
    @Transactional
    public WagonTrain trainDetach(long wagonId, TrainBody body) throws Exception {
        actionLog.start(LogActionType.DETACH);
        CurrentUser me = currentUserService.get();
        requirePlanner(me);
        DbRec wagon = requireWagon(wagonId);
        OffsetDateTime time = trainTime(body);
        try {
            detachFromTrain(wagon, body.fact(), time, body.comment());
            trainMembership.rebuild(List.of(wagonId));
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        return wagonTrain(wagonId);
    }

    /**
     * Расформировать поезд фактом или планом (POST /trains/{id}/dissolve, Ф-ПОЕ-04): отцепка от поезда каждого его
     * вагона на время body.time - по факту сейчас или по плану на это время.
     */
    @Transactional
    public void dissolve(long train, TrainBody body) throws Exception {
        actionLog.start(LogActionType.DETACH);
        CurrentUser me = currentUserService.get();
        requirePlanner(me);
        OffsetDateTime time = trainTime(body);
        List<Long> wagons = db.loadSql(CompositionSql.trainWagonsAt(), Map.of("train", train,
                        "kind", body.fact() ? TripRouteWagonKind.FACT : TripRouteWagonKind.PLAN, "time", time))
                .stream().map(r -> r.getLong("wagon")).toList();
        if (wagons.isEmpty()) {
            throw ApiException.conflict("В поезде на это время нет вагонов");
        }
        try {
            for (long wagonId : wagons) {
                detachFromTrain(requireWagon(wagonId), body.fact(), time, body.comment());
            }
            trainMembership.rebuild(wagons);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
    }

    private static OffsetDateTime trainTime(TrainBody body) {
        if (body.fact()) {
            return notFuture(body.time());
        }
        if (body.time() == null) {
            throw ApiException.badRequest("Укажите плановое время");
        }
        return body.time();
    }

    /** Отцепка вагона от поезда вне рейса: проверки и запись журнала. Поезд вагона строит вызывающий. */
    private void detachFromTrain(DbRec wagon, boolean fact, OffsetDateTime time, String comment)
            throws Exception {
        long wagonId = wagon.getLong("id");
        String number = wagon.getString("number");
        requireTrainDetachTime(wagonId, fact, time);
        int kind = fact ? TripRouteWagonKind.FACT : TripRouteWagonKind.PLAN;
        Long train = trainMembership.trainAt(wagonId, kind, time);
        if (train == null) {
            throw ApiException.conflict("Вагон {number} на {time} не в поезде", "number", number, "time", time);
        }
        if (db.loadSqlRec(CompositionSql.inRouteAt(), Map.of("wagon", wagonId, "plan", TripRouteWagonKind.PLAN,
                "time", time)) != null) {
            throw ApiException.conflict("Вагон {number} на {time} едет в маршруте рейса: отцепка оформляется в рейсе",
                    "number", number, "time", time);
        }
        Place place;
        if (fact) {
            place = stationOf(wagon, time);
        } else {
            place = currentStationOf(wagon, time);
        }
        journalStore.insert(changeValues(kind, time, place, null, comment), wagonId,
                TripRouteWagonChangeType.DETACH, null, null, train, Map.of());
    }

    /** Время отцепки от поезда вне рейса: не раньше последнего факта вагона; фактом - вагон не ожидает приёма. */
    private void requireTrainDetachTime(long wagon, boolean fact, OffsetDateTime time) throws Exception {
        WagonModel m = wagonPlans.loadForCheck(List.of(wagon), List.of(), time);
        WagonPlans.require(new WagonPlans.Verdict(m, List.of(WagonChecker.trainDetach(m, wagon, fact, time)),
                List.of()));
    }

    // --- записи журнала

    /**
     * Отметить исполнение плана (POST /composition-journal/{id}/done): факт по плану, план - «отработан». Время и
     * позицию прицепки можно исправить.
     */
    @Transactional
    public TripComposition mark(long changeId, MarkBody body) throws Exception {
        actionLog.start(LogActionType.PLAN_MARK);
        CurrentUser me = currentUserService.get();
        DbRec plan = requireChange(changeId);
        if (plan.getInt("kind") != TripRouteWagonKind.PLAN
                || plan.getInt("plan_status") != TripRouteWagonPlanStatus.WAITING) {
            throw ApiException.conflict("Отмечается только ожидающий план");
        }
        Place place = placeOf(plan);
        boolean reorder = TripRouteJournalStore.isSeq(plan);
        if (!canMark(me, place)) {
            throw ApiException.forbidden(place.route() == null
                    ? "Отцепку от поезда вне рейса отмечает планировщик вагонов"
                    : "План маршрута рейса отмечает планировщик вагонов или ЛНП рейса");
        }
        if (reorder) {
            requireActiveRoute(place.route());
            if (!place.inProgress() && place.stopIndex() != 0) {
                throw ApiException.conflict(
                        "Изменение состава на остановке в пути отмечается после отправления маршрута рейса");
            }
        } else if (place.route() != null) {
            return markWagon(plan, place, body);
        }
        OffsetDateTime time = place.inProgress() ? ActTime.check(body.time()) : notFuture(body.time());
        String comment = body.comment() != null ? body.comment() : plan.getString("comment");
        try {
            if (reorder) {
                long tripRoute = place.tripRoute();
                requireRouteFactTime(tripRoute, time);
                List<TripRouteJournalStore.Item> composition = composition(tripRoute, true, time);
                if (composition.isEmpty()) {
                    throw ApiException.conflict("В составе маршрута рейса нет вагонов");
                }
                insertSeqFact(tripRoute, TripRouteJournal.applied(composition, TripRouteJournalStore.items(plan)),
                        time, place, changeId, comment);
                journal.applyFact(tripRoute, time);
                journal.rebuildPlan(tripRoute);
            } else {
                DbRec wagon = db.loadRec("wagon", plan.getLong("wagon"));
                requireTrainDetachTime(wagon.getLong("id"), true, time);
                journalStore.update(Map.of("id", changeId, "plan_status", TripRouteWagonPlanStatus.DONE));
                Place where = stationOf(wagon, time);
                Long train = trainMembership.trainAt(wagon.getLong("id"), TripRouteWagonKind.FACT, time);
                if (train == null) {
                    throw ApiException.conflict("Вагон {number} на {time} не в поезде",
                            "number", wagon.getString("number"), "time", time);
                }
                journalStore.insert(changeValues(TripRouteWagonKind.FACT, time, where, changeId, comment),
                        wagon.getLong("id"), TripRouteWagonChangeType.DETACH, null, null, train, Map.of());
                trainMembership.rebuild(List.of(wagon.getLong("id")));
                return null;
            }
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        evictCrew(place.tripRoute());
        return card(place.trip());
    }

    /** Отметить план прицепки или отцепки вагона маршрута рейса. */
    private TripComposition markWagon(DbRec plan, Place place, MarkBody body) throws Exception {
        long changeId = plan.getLong("id");
        long tripRoute = place.tripRoute();
        long wagon = plan.getLong("wagon");
        int changeType = plan.getInt("change_type");
        boolean attach = changeType == TripRouteWagonChangeType.ATTACH;
        Map<Long, Integer> nums = body.num() == null ? Map.of() : Map.of(wagon, body.num());
        Checked checked = check(tripRoute, changeType, List.of(wagon), true, body.time(), place.routeStation(),
                changeId);
        OffsetDateTime time = checked.time();
        checkComposition(checked.verdict().checks(), tripRoute, changeType, true, time, place.routeStation(), nums,
                null);
        WagonPlans.require(checked.verdict());
        responsibleService.check(body.responsibleUsrs(), place.station(), place.trip());
        String comment = body.comment() != null ? body.comment() : plan.getString("comment");
        try {
            Integer seq = null;
            Integer num = null;
            if (attach) {
                seq = body.seq() != null ? body.seq() : Integer.valueOf(plan.getInt("seq"));
                num = markNum(composition(tripRoute, true, time), body.num(), plan.getInt("num"), seq);
            }
            insertFact(place, wagon, changeType, time, seq, num, changeId, true, comment, body.responsibleUsrs());
            journal.applyFact(tripRoute, time);
            journal.rebuildPlan(tripRoute);
            trainMembership.rebuild(List.of(wagon));
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        evictCrew(tripRoute);
        return card(place.trip());
    }

    /**
     * Исправить запись журнала (PUT /composition-journal/{id}). Ожидающий план - целиком: плановое время, остановка,
     * позиция и номер прицепки, основания; проверки - как у нового плана на новое время. Факт - только основания и
     * примечания: ошибочный факт удаляется и вносится заново. Права: план - как у отмены плана, факт - как у удаления
     * факта.
     *
     * @param body у плана - время, остановка, позиция, номер прицепки (nums - один номер) и основания (у порядка и
     *             нумерации wagons и nums - как при создании); у факта - только comment
     * @return состав рейса; у отцепки от поезда вне рейса - null
     */
    @Transactional
    public TripComposition edit(long changeId, ChangeBody body) throws Exception {
        actionLog.start(LogActionType.CHANGE_EDIT);
        CurrentUser me = currentUserService.get();
        DbRec change = requireChange(changeId);
        Place old = placeOf(change);
        String comment = body.comment() == null || body.comment().isBlank() ? null : body.comment().trim();
        if (change.getInt("kind") == TripRouteWagonKind.FACT) {
            if (!canUndo(me, old)) {
                throw ApiException.forbidden("Основания факта исправляет тот, кто может удалить факт");
            }
            Map<String, Object> values = new HashMap<>();
            values.put("id", changeId);
            values.put("comment", comment);
            try {
                journalStore.update(values);
            } catch (Exception e) {
                throw DbErrors.translate(e);
            }
            return old.route() == null ? null : card(old.trip());
        }
        if (change.getInt("plan_status") != TripRouteWagonPlanStatus.WAITING) {
            throw ApiException.conflict("Исправляется только ожидающий план");
        }
        if (!canCancelPlan(me, old)) {
            throw ApiException.forbidden("План исправляет планировщик вагонов или ЛНП рейса");
        }
        if (old.route() == null) {
            return editTrainDetach(change, body, comment, me);
        }
        long tripRoute = old.tripRoute();
        if (TripRouteJournalStore.isSeq(change)) {
            Place place = placeFor(tripRoute, body.routeStation());
            return editSeq(changeId, tripRoute, seqItems(body.wagons(), body.nums()), place,
                    time(false, body.time(), place), comment);
        }
        long wagonId = change.getLong("wagon");
        int changeType = change.getInt("change_type");
        boolean attach = changeType == TripRouteWagonChangeType.ATTACH;
        Integer chosen = body.nums() == null || body.nums().isEmpty() ? null : body.nums().get(0);
        Map<Long, Integer> nums = !attach || chosen == null ? Map.of() : Map.of(wagonId, chosen);
        Checked checked = check(tripRoute, changeType, List.of(wagonId), false, body.time(), body.routeStation(),
                changeId);
        OffsetDateTime time = checked.time();
        checkComposition(checked.verdict().checks(), tripRoute, changeType, false, time, body.routeStation(), nums,
                body.responsibleUsrs());
        WagonPlans.require(checked.verdict());
        Place place = placeAny(old.route(), body.routeStation());
        try {
            // выбор ответственных прежнего места снимается; новый записывается после изменения плана
            switchPlanResponsibles(change, old, WagonResponsiblePlanStatus.WAITING,
                    WagonResponsiblePlanStatus.CANCELLED);
            // позиция и номер - по ожидаемому составу без исправляемого плана
            journalStore.update(Map.of("id", changeId, "plan_status", TripRouteWagonPlanStatus.CANCELLED));
            journal.rebuildPlan(tripRoute);
            Map<String, Object> values = new HashMap<>();
            values.put("id", changeId);
            values.put("plan_status", TripRouteWagonPlanStatus.WAITING);
            values.put("dt", time);
            values.put("route_station", place.routeStation());
            values.put("comment", comment);
            if (attach) {
                int seq = position(tripRoute, TripRouteWagonKind.PLAN, time, body.seq());
                journalStore.updateAttach(changeId, seq, attachNums(composition(tripRoute, false, time),
                        List.of(wagonId), nums, seq).get(0));
            }
            journalStore.update(values);
            setPlanResponsibles(tripRoute, wagonId, changeType, place, time, body.responsibleUsrs());
            journal.rebuildPlan(tripRoute);
            trainMembership.rebuild(List.of(wagonId));
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        evictCrew(tripRoute);
        return card(place.trip());
    }

    /** Исправить ожидающий план отцепки от поезда вне рейса: время и основания. */
    private TripComposition editTrainDetach(DbRec change, ChangeBody body, String comment, CurrentUser me)
            throws Exception {
        OffsetDateTime time = trainTime(new TrainBody(false, body.time(), comment));
        long wagonId = change.getLong("wagon");
        requireTrainDetachTime(wagonId, false, time);
        try {
            journalStore.update(Map.of("id", change.getLong("id"), "plan_status",
                    TripRouteWagonPlanStatus.CANCELLED));
            trainMembership.rebuild(List.of(wagonId));
            Long train = trainMembership.trainAt(wagonId, TripRouteWagonKind.PLAN, time);
            if (train == null) {
                throw ApiException.conflict("Вагон на {time} по плану не в поезде", "time", time);
            }
            Map<String, Object> values = new HashMap<>();
            values.put("id", change.getLong("id"));
            values.put("plan_status", TripRouteWagonPlanStatus.WAITING);
            values.put("dt", time);
            values.put("comment", comment);
            journalStore.update(values);
            journalStore.updateTrain(change.getLong("id"), train);
            trainMembership.rebuild(List.of(wagonId));
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        return null;
    }

    /**
     * Отменить план (POST /composition-journal/{id}/cancel): статус «отменён», ожидаемый состав и поезд
     * перестраиваются.
     *
     * @return состав рейса; у отцепки от поезда вне рейса - null
     */
    @Transactional
    public TripComposition cancelPlan(long changeId) throws Exception {
        actionLog.start(LogActionType.PLAN_CANCEL);
        CurrentUser me = currentUserService.get();
        DbRec plan = requireChange(changeId);
        if (plan.getInt("kind") != TripRouteWagonKind.PLAN
                || plan.getInt("plan_status") != TripRouteWagonPlanStatus.WAITING) {
            throw ApiException.conflict("Отменяется только ожидающий план");
        }
        Place place = placeOf(plan);
        if (!canCancelPlan(me, place)) {
            throw ApiException.forbidden("План отменяет планировщик вагонов или ЛНП рейса");
        }
        try {
            if (place.route() != null) {
                switchPlanResponsibles(plan, place, WagonResponsiblePlanStatus.WAITING,
                        WagonResponsiblePlanStatus.CANCELLED);
            }
            journalStore.update(Map.of("id", changeId, "plan_status", TripRouteWagonPlanStatus.CANCELLED));
            if (place.route() != null) {
                journal.rebuildPlan(place.tripRoute());
                if (TripRouteJournalStore.isType(plan, TripRouteWagonChangeType.ATTACH)) {
                    tripResponsibleService.releasePlanned(place.tripRoute(), plan.getLong("wagon"));
                }
            }
            trainMembership.rebuild(wagonsOf(List.of(plan)));
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        if (place.route() == null) {
            return null;
        }
        evictCrew(place.tripRoute());
        return card(place.trip());
    }

    /**
     * Вернуть отменённый план (POST /composition-journal/{id}/restore): статус снова «ожидает»; проверки - как у нового
     * плана на его время. Права - как у отмены плана.
     *
     * @return состав рейса; у отцепки от поезда вне рейса - null
     */
    @Transactional
    public TripComposition restorePlan(long changeId) throws Exception {
        actionLog.start(LogActionType.PLAN_RESTORE);
        CurrentUser me = currentUserService.get();
        DbRec plan = requireChange(changeId);
        if (plan.getInt("kind") != TripRouteWagonKind.PLAN
                || plan.getInt("plan_status") != TripRouteWagonPlanStatus.CANCELLED) {
            throw ApiException.conflict("Возвращается только отменённый план");
        }
        Place place = placeOf(plan);
        if (!canCancelPlan(me, place)) {
            throw ApiException.forbidden("План возвращает планировщик вагонов или ЛНП рейса");
        }
        boolean reorder = TripRouteJournalStore.isSeq(plan);
        DbRec wagon = reorder ? null : db.loadRec("wagon", plan.getLong("wagon"));
        OffsetDateTime time = plan.getDateTimeTZ("dt");
        if (place.route() == null) {
            requireTrainDetachTime(wagon.getLong("id"), false, time);
        } else {
            requireRestorable(plan, place);
        }
        try {
            if (place.route() == null) {
                if (trainMembership.trainAt(wagon.getLong("id"), TripRouteWagonKind.PLAN, time) == null) {
                    throw ApiException.conflict("Вагон {number} на {time} по плану не в поезде",
                            "number", wagon.getString("number"), "time", time);
                }
                journalStore.update(Map.of("id", changeId, "plan_status", TripRouteWagonPlanStatus.WAITING));
                trainMembership.rebuild(List.of(wagon.getLong("id")));
                return null;
            }
            restoreRoutePlan(plan);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        evictCrew(place.tripRoute());
        return card(place.trip());
    }

    /** Проблемы планов вагонов по данным на сейчас ({@link WagonPlans#conflicts}). */
    List<PlanProblem> planConflicts(Set<Long> wagons, List<Long> tripRoutes) throws Exception {
        return wagonPlans.conflicts(wagons, tripRoutes);
    }

    /**
     * Проверить возврат отменённого плана маршрута рейса - как новый план на его время.
     *
     * @return предупреждения
     * @throws ApiException план вернуть нельзя
     */
    private List<Msg> requireRestorable(DbRec plan, Place place) throws Exception {
        if (TripRouteJournalStore.isSeq(plan)) {
            requireActiveRoute(place.route());
            requireRouteFactTime(place.tripRoute(), plan.getDateTimeTZ("dt"));
            return List.of();
        }
        WagonPlans.Verdict verdict = check(place.tripRoute(), plan.getInt("change_type"),
                List.of(plan.getLong("wagon")), false, plan.getDateTimeTZ("dt"), place.routeStation(),
                plan.getLong("id")).verdict();
        WagonPlans.require(verdict);
        return verdict.checks().stream().flatMap(c -> c.warnings.stream()).toList();
    }

    /** Отменённый план маршрута рейса снова ожидает; ожидаемый состав и поезд вагона пересчитываются. */
    private void restoreRoutePlan(DbRec plan) throws Exception {
        journalStore.update(Map.of("id", plan.getLong("id"), "plan_status", TripRouteWagonPlanStatus.WAITING));
        journal.rebuildPlan(plan.getLong("trip_route"));
        if (!TripRouteJournalStore.isSeq(plan)) {
            trainMembership.rebuild(List.of(plan.getLong("wagon")));
        }
    }

    /**
     * Вернуть планы, отменённые вместе с маршрутом рейса действием action: по порядку журнала, каждый проверяется с
     * учётом уже возвращённых. План, который не прошёл проверку, остаётся отменённым. Вызывается внутри транзакции,
     * когда маршрут рейса уже в статусе «план».
     *
     * @param required планы, которые пользователь ждёт возвращёнными: такой план не прошёл проверку - ошибка
     * @return все планы с причиной невозврата или предупреждениями
     */
    List<TripRestorePreview.Change> restoreRoutePlans(long tripRoute, long action, Set<Long> required)
            throws Exception {
        List<DbRec> plans = new ArrayList<>(cancelledPlans(tripRoute, action));
        plans.sort(TripRouteJournalStore.JOURNAL_ORDER);
        Map<Long, Msg> blockers = new HashMap<>();
        Map<Long, List<Msg>> warnings = new HashMap<>();
        for (DbRec plan : plans) {
            long id = plan.getLong("id");
            try {
                warnings.put(id, requireRestorable(plan, placeOf(plan)));
            } catch (ApiException e) {
                if (required.contains(id)) {
                    throw e;
                }
                // вагон назван в самом плане: из сообщения - только причина
                blockers.put(id, e.getMsg().params().get("reason") instanceof Msg reason ? reason : e.getMsg());
                continue;
            }
            restoreRoutePlan(plan);
        }
        List<TripRestorePreview.Change> res = new ArrayList<>();
        for (CompositionChange c : changes(plans, currentUserService.get())) {
            TripRestorePreview.Change row = new TripRestorePreview.Change();
            row.setChange(c);
            Msg blocker = blockers.get(c.getId());
            row.setBlocker(blocker == null ? null : blocker.json());
            row.setWarnings(warnings.getOrDefault(c.getId(), List.of()).stream().map(Msg::json).toList());
            res.add(row);
        }
        return res;
    }

    /**
     * Удалить ошибочный факт без истории (DELETE /composition-journal/{id}): прицепку или отцепку, после которой вагон
     * больше не прицепляли и не отцепляли; порядок и нумерацию, после которых маршрут рейса не отправлялся.
     *
     * @return состав рейса; у отцепки от поезда вне рейса - null
     */
    @Transactional
    public TripComposition undo(long changeId) throws Exception {
        actionLog.start(LogActionType.FACT_DELETE);
        CurrentUser me = currentUserService.get();
        DbRec change = requireChange(changeId);
        if (change.getInt("kind") != TripRouteWagonKind.FACT) {
            throw ApiException.conflict("Удаляется только факт");
        }
        Place place = placeOf(change);
        if (!canUndo(me, place)) {
            throw ApiException.forbidden(place.route() == null
                    ? "Отцепку от поезда вне рейса отменяет планировщик вагонов"
                    : "Изменение состава маршрута рейса отменяет ЛНП рейса");
        }
        if (TripRouteJournalStore.isSeq(change)) {
            undoOrder(change);
        } else {
            wagonPlans.requireLastFact(change);
            undoWagonFact(change);
        }
        return place.route() == null ? null : card(place.trip());
    }

    /**
     * Отменить факт прицепки или отцепки вагона: журналы вагона, участие в маршруте рейса и в поезде. Права и порядок
     * фактов проверяет вызывающий.
     */
    private void undoWagonFact(DbRec change) throws Exception {
        long changeId = change.getLong("id");
        Long tripRoute = change.getLong("trip_route");
        long wagon = change.getLong("wagon");
        OffsetDateTime dt = change.getDateTimeTZ("dt");
        WagonJournal.Opened opened = opened(change);
        boolean attach = change.getInt("change_type") == TripRouteWagonChangeType.ATTACH;
        try {
            if (!attach && tripRoute != null && opened != null) {
                Long attachChange = journal.attachOf(tripRoute, wagon, dt);
                if (attachChange != null) {
                    wagonRun.removeSegment(tripRoute, attachChange);
                }
            }
            if (attach && tripRoute != null) {
                tripResponsibleService.releasePlanned(tripRoute, wagon);
                if (opened != null) {
                    tripResponsibleService.releaseAfter(tripRoute, wagon);
                }
            }
            // запись журнала ссылается на записи журналов вагона: сначала она, затем они
            actionLog.deleted((attach ? "Прицепка вагона " : "Отцепка вагона ")
                    + db.loadRec("wagon", wagon).getString("number") + ", факт " + dt);
            journalStore.delete(changeId);
            if (opened != null) {
                wagonJournal.undo(opened);
            } else if (change.get("wagon_responsible") != null || change.get("closed_wagon_responsible") != null) {
                // отцепка на станции отправления меняла только ответственных
                wagonJournal.unassign(wagon, new WagonJournal.Responsibles(change.getLong("wagon_responsible"),
                        change.getLong("closed_wagon_responsible")));
            }
            Long plan = change.getLong("trip_route_wagon_change_plan");
            if (plan != null) {
                journalStore.update(Map.of("id", plan, "plan_status", TripRouteWagonPlanStatus.WAITING));
                if (tripRoute != null) {
                    switchPlanResponsibles(plan, WagonResponsiblePlanStatus.DONE, WagonResponsiblePlanStatus.WAITING);
                }
            }
            if (tripRoute != null) {
                journal.applyFact(tripRoute, dt);
                journal.rebuildPlan(tripRoute);
            }
            trainMembership.rebuild(List.of(wagon));
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        if (tripRoute != null) {
            evictCrew(tripRoute);
        }
    }

    /**
     * Удалить ошибочный факт порядка и нумерации: участие с этого времени строится заново по оставшимся фактам,
     * отработанный фактом план - снова «ожидает». Факт до отправления не удаляется, если маршрут рейса после него
     * отправился.
     */
    private void undoOrder(DbRec change) throws Exception {
        long tripRoute = change.getLong("trip_route");
        OffsetDateTime dt = change.getDateTimeTZ("dt");
        try {
            requireNotDepartedSince(tripRoute, dt);
            actionLog.deleted("Порядок и нумерация вагонов, факт " + dt);
            journalStore.delete(change.getLong("id"));
            Long plan = change.getLong("trip_route_wagon_change_plan");
            if (plan != null) {
                journalStore.update(Map.of("id", plan, "plan_status", TripRouteWagonPlanStatus.WAITING));
            }
            journal.applyFact(tripRoute, dt);
            journal.rebuildPlan(tripRoute);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        evictCrew(tripRoute);
    }

    /**
     * Вагон принятой передачи в депо уходит из поезда: если вагон в поезде по факту, записывается факт отцепки от
     * поезда вне рейса временем передачи на станции, где вагон стоял. Прав не проверяет: отцепку делает сама передача.
     * Вызывается до смены расположения вагона.
     */
    @Transactional
    public void detachOnTransfer(long wagonId, OffsetDateTime time) throws Exception {
        Long train = trainMembership.trainAt(wagonId, TripRouteWagonKind.FACT, time);
        if (train == null) {
            return;
        }
        Long station = stationAt(wagonId, time);
        if (station == null) {
            return;
        }
        try {
            journalStore.insert(changeValues(TripRouteWagonKind.FACT, time, Place.station(station), null,
                            "Передача в депо"), wagonId, TripRouteWagonChangeType.DETACH,
                    null, null, train, Map.of());
            trainMembership.rebuild(List.of(wagonId));
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
    }

    /**
     * Отменить отцепку, которую записала передача в депо ({@link #detachOnTransfer}): факт отцепки от поезда вне рейса
     * временем передачи. Такой отцепки нет - ничего не делает. Прав не проверяет.
     */
    @Transactional
    public void undoDetachOnTransfer(long wagonId, OffsetDateTime time) throws Exception {
        for (DbRec r : journalStore.wagonChanges(Map.of("wagon", wagonId, "kind", TripRouteWagonKind.FACT,
                "change_type", TripRouteWagonChangeType.DETACH))) {
            if (r.getDateTimeTZ("dt").isEqual(time) && r.get("trip_route") == null) {
                undoWagonFact(r);
                return;
            }
        }
    }

    // --- внутреннее: порядок и нумерация

    /** Исправить ожидающий план порядка и нумерации: порядок, номера, время, остановка и основания. */
    private TripComposition editSeq(long id, long tripRoute, List<TripRouteJournalStore.Item> items, Place place,
                                    OffsetDateTime time, String comment) throws Exception {
        try {
            // проверки - по ожидаемому составу без исправляемого плана: он на время проверок отменён
            journalStore.update(Map.of("id", id, "plan_status", TripRouteWagonPlanStatus.CANCELLED));
            journal.rebuildPlan(tripRoute);
            requireRouteFactTime(tripRoute, time);
            requireNewSeqNum(composition(tripRoute, false, time), items);
            Map<String, Object> values = new HashMap<>();
            values.put("id", id);
            values.put("plan_status", TripRouteWagonPlanStatus.WAITING);
            values.put("dt", time);
            values.put("route_station", place.routeStation());
            values.put("comment", comment);
            journalStore.update(values);
            journalStore.setItems(id, items);
            journal.rebuildPlan(tripRoute);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        evictCrew(tripRoute);
        return card(place.trip());
    }

    /**
     * Внести запись Факта порядка и нумерации. Участие применяет вызывающий.
     *
     * @param plan отработанный план; null - факт без плана: тогда факт отрабатывает первый по времени ожидающий план
     *             порядка и нумерации маршрута рейса с временем не позже факта, если он есть
     */
    private void insertSeqFact(long tripRoute, List<TripRouteJournalStore.Item> items, OffsetDateTime time,
                               Place place, Long plan, String comment) throws Exception {
        if (plan == null) {
            plan = waiting(tripRoute).stream()
                    .filter(w -> TripRouteJournalStore.isSeq(w) && !w.getDateTimeTZ("dt").isAfter(time))
                    .map(w -> w.getLong("id"))
                    .findFirst().orElse(null);
        }
        if (plan != null) {
            journalStore.update(Map.of("id", plan, "plan_status", TripRouteWagonPlanStatus.DONE));
        }
        journalStore.insertSeq(changeValues(TripRouteWagonKind.FACT, time, place, plan, comment), items);
    }

    /** Состав маршрута рейса по позициям с номерами: факт - текущий, план - ожидаемый на время time. */
    private List<TripRouteJournalStore.Item> composition(long tripRoute, boolean fact, OffsetDateTime time)
            throws Exception {
        List<DbRec> states = fact
                ? db.loadSql(CompositionSql.openStates(), Map.of("tripRoute", tripRoute,
                "kind", TripRouteWagonKind.FACT))
                : journal.at(tripRoute, TripRouteWagonKind.PLAN, time);
        return states.stream()
                .map(r -> new TripRouteJournalStore.Item(r.getLong("wagon"), r.getInt("seq"), r.getInt("num")))
                .toList();
    }

    /** Те же вагоны, что в составе, и другой порядок или другие номера. */
    private static void requireNewSeqNum(List<TripRouteJournalStore.Item> composition,
                                         List<TripRouteJournalStore.Item> items) {
        if (composition.size() != items.size()
                || !composition.stream().map(TripRouteJournalStore.Item::wagon).collect(Collectors.toSet())
                .equals(items.stream().map(TripRouteJournalStore.Item::wagon).collect(Collectors.toSet()))) {
            throw ApiException.conflict("Состав маршрута рейса на это время другой: откройте окно заново");
        }
        boolean same = true;
        for (int i = 0; i < items.size(); i++) {
            same &= composition.get(i).wagon() == items.get(i).wagon()
                    && composition.get(i).num() == items.get(i).num();
        }
        if (same) {
            throw ApiException.badRequest("Порядок и номера вагонов не изменены");
        }
    }

    // --- внутреннее: номера

    /** Номера из запроса по вагонам; вагон без номера в map не входит. */
    private static Map<Long, Integer> nums(List<Long> wagons, List<Integer> nums) {
        Map<Long, Integer> res = new HashMap<>();
        if (nums == null) {
            return res;
        }
        if (wagons == null || nums.size() != wagons.size()) {
            throw ApiException.badRequest("Номера не соответствуют вагонам");
        }
        for (int i = 0; i < nums.size(); i++) {
            Integer num = nums.get(i);
            if (num == null) {
                continue;
            }
            if (num < 1) {
                throw ApiException.badRequest("Номер вагона в составе - с 1");
            }
            res.put(wagons.get(i), num);
        }
        return res;
    }

    /** Номера прицепляемых вагонов: заданные (проверены), а вагон без номера получает номер по своей позиции. */
    private static List<Integer> attachNums(List<TripRouteJournalStore.Item> composition, List<Long> wagons,
                                            Map<Long, Integer> chosen, int seq) {
        Set<Integer> used = composition.stream().map(TripRouteJournalStore.Item::num).collect(Collectors.toSet());
        for (Long wagon : wagons) {
            Integer num = chosen.get(wagon);
            if (num != null) {
                used.add(num);
            }
        }
        List<Integer> res = new ArrayList<>();
        for (int i = 0; i < wagons.size(); i++) {
            Integer num = chosen.get(wagons.get(i));
            if (num == null) {
                num = TripRouteJournal.freeNum(used, seq + i);
                used.add(num);
            }
            res.add(num);
        }
        return res;
    }

    /** Номер прицепки при отметке плана: заданный (проверен), иначе номер плана или свободный. */
    private static int markNum(List<TripRouteJournalStore.Item> composition, Integer chosen, int planned, int seq) {
        if (chosen != null) {
            return chosen;
        }
        Set<Integer> used = composition.stream().map(TripRouteJournalStore.Item::num).collect(Collectors.toSet());
        return used.contains(planned) ? TripRouteJournal.freeNum(used, seq) : planned;
    }

    /**
     * Вагоны порядка и нумерации из запроса: позиция - по порядку wagons; вагон без номера получает номер по порядку;
     * номера не повторяются.
     */
    private static List<TripRouteJournalStore.Item> seqItems(List<Long> wagonList, List<Integer> numList) {
        List<Long> wagons = wagons(wagonList);
        Map<Long, Integer> chosen = nums(wagonList, numList);
        Set<Integer> used = new HashSet<>();
        for (Integer num : chosen.values()) {
            if (!used.add(num)) {
                throw ApiException.badRequest("Номер {num} задан двум вагонам", "num", num);
            }
        }
        List<TripRouteJournalStore.Item> res = new ArrayList<>();
        for (int i = 0; i < wagons.size(); i++) {
            Integer num = chosen.get(wagons.get(i));
            if (num == null) {
                num = TripRouteJournal.freeNum(used, i + 1);
                used.add(num);
            }
            res.add(new TripRouteJournalStore.Item(wagons.get(i), i + 1, num));
        }
        return res;
    }

    // --- внутреннее: прицепка и отцепка

    /**
     * Поезд строки прицепки или отцепки маршрута рейса: поезд маршрута рейса (первой неотменённой прицепки), а у
     * маршрута рейса без прицепок - поезд вагона на время в слое kind или новый поезд.
     */
    private long trainFor(long tripRoute, long wagon, int kind, OffsetDateTime time) throws Exception {
        DbRec rec = db.loadSqlRec(CompositionSql.routeTrain(), Map.of("tripRoute", tripRoute,
                "attach", TripRouteWagonChangeType.ATTACH, "plan", TripRouteWagonKind.PLAN,
                "cancelled", TripRouteWagonPlanStatus.CANCELLED));
        if (rec != null && rec.get("train") != null) {
            return rec.getLong("train");
        }
        Long train = trainMembership.trainAt(wagon, kind, time);
        return train != null ? train : trainMembership.create();
    }

    /**
     * Внести запись Факта прицепки или отцепки вагона маршрута рейса (проверена): журналы вагона в маршруте рейса в
     * статусе «выполняется», участок пробега отцепки, снятие планов ответственных, отработанный план - «отработан».
     * Участие применяет вызывающий.
     *
     * @param plan   отработанный план; null - факт без плана
     * @param marked план отмечает пользователь; false - план отработал факт, внесённый без плана
     */
    private void insertFact(Place place, long wagonId, int type, OffsetDateTime time, Integer seq, Integer num,
                            Long plan, boolean marked, String comment, List<Long> responsibles) throws Exception {
        long tripRoute = place.tripRoute();
        boolean attach = type == TripRouteWagonChangeType.ATTACH;
        // до отправления отметка отцепки на станции отправления назначает вагону выбранных; читается до отработки выбора
        List<Long> afterDetach = plan != null && !attach && !place.inProgress()
                ? departureDetachResponsibles(plan, marked ? responsibles : null) : null;
        // выбор ответственных плана отработан - до изменения журналов вагона: отцепка отменяет ожидающий план на прибытие
        if (plan != null) {
            switchPlanResponsibles(plan, WagonResponsiblePlanStatus.WAITING, WagonResponsiblePlanStatus.DONE);
            journalStore.update(Map.of("id", plan, "plan_status", TripRouteWagonPlanStatus.DONE));
        }
        Map<String, Object> values = changeValues(TripRouteWagonKind.FACT, time, place, plan, comment);
        Map<String, Object> effect = new HashMap<>();
        if (place.inProgress()) {
            if (attach) {
                putOpened(effect, wagonJournal.move(wagonId, time, LocationType.TRIP, null, tripRoute,
                        WagonStatus.IN_TRIP, responsibles));
            } else {
                putOpened(effect, wagonJournal.move(wagonId, time, LocationType.STATION, place.station(), null,
                        WagonStatus.IN_IDLE, responsibles));
            }
        }
        if (afterDetach != null
                && !WagonJournal.sameUsrs(afterDetach, wagonJournal.currentUsrs(List.of(wagonId)).get(wagonId))) {
            WagonJournal.Responsibles changed = wagonJournal.assign(wagonId,
                    wagonJournal.freeResponsibleTime(wagonId, time), afterDetach);
            effect.put("wagon_responsible", changed.opened());
            effect.put("closed_wagon_responsible", changed.closed());
        }
        long train = trainFor(tripRoute, wagonId, TripRouteWagonKind.FACT, time);
        journalStore.insert(values, wagonId, type, seq, num, train, effect);
        if (!attach) {
            if (place.inProgress()) {
                Long attachChange = journal.attachOf(tripRoute, wagonId, time);
                if (attachChange != null) {
                    wagonRun.addSegment(tripRoute, attachChange, place.routeStation());
                }
                tripResponsibleService.releaseAfter(tripRoute, wagonId);
            }
            tripResponsibleService.releasePlanned(tripRoute, wagonId);
        }
    }

    /** Позиция прицепки: заданная (не больше числа вагонов плюс 1) или в конец - по составу слоя kind на время time. */
    private int position(long tripRoute, int kind, OffsetDateTime time, Integer seq) throws Exception {
        int size = kind == TripRouteWagonKind.FACT
                ? db.loadSql(CompositionSql.openStates(), Map.of("tripRoute", tripRoute, "kind", kind)).size()
                : journal.at(tripRoute, kind, time).size();
        if (seq == null || seq > size + 1) {
            return size + 1;
        }
        if (seq < 1) {
            throw ApiException.badRequest("Позиция в составе - с 1");
        }
        return seq;
    }

    /** Время порядка и нумерации, факта и плана, - не раньше последнего факта маршрута рейса. */
    private void requireRouteFactTime(long tripRoute, OffsetDateTime time) throws Exception {
        OffsetDateTime last = journal.lastFact(tripRoute);
        if (last != null && time.isBefore(last)) {
            throw ApiException.badRequest("Время не раньше {time}", "time", last);
        }
    }

    /** Место порядка и нумерации по выбранной остановке. */
    private Place placeFor(long tripRoute, Long routeStation) throws Exception {
        DbRec route = requireRoute(tripRoute);
        requireActiveRoute(route);
        if (routeStation == null) {
            throw ApiException.badRequest("Выберите остановку маршрута рейса");
        }
        return place(route, routeStation);
    }

    /** Место изменения состава: маршрут рейса и его остановка. */
    private Place place(DbRec route, long routeStation) throws Exception {
        DbRec rs = db.loadRec("route_station", routeStation);
        if (rs == null || rs.getLong("route").longValue() != route.getLong("route") || !rs.getBoolean("have_stop")) {
            throw ApiException.badRequest("Выберите остановку маршрута рейса");
        }
        List<DbRec> stops = stops(route.getLong("route"));
        int index = 0;
        for (int i = 0; i < stops.size(); i++) {
            if (stops.get(i).getLong("id").longValue() == routeStation) {
                index = i;
            }
        }
        return new Place(route, route.getLong("trip_status_type") == TripStatus.IN_PROGRESS, routeStation,
                rs.getLong("station"), index, stops.size(), stationTimes(route).get(routeStation));
    }

    /**
     * Место изменения состава на любой станции маршрута рейса, остановке или станции следования (отцепка перед
     * прицепкой); номер остановки - последней остановки не позже станции.
     */
    private Place placeAny(DbRec route, long routeStation) throws Exception {
        DbRec rs = db.loadRec("route_station", routeStation);
        if (rs == null || rs.getLong("route").longValue() != route.getLong("route")) {
            throw ApiException.badRequest("Станции нет на маршруте рейса");
        }
        List<DbRec> stops = stops(route.getLong("route"));
        int index = 0;
        for (int i = 0; i < stops.size(); i++) {
            if (stops.get(i).getInt("seq") <= rs.getInt("seq")) {
                index = i;
            }
        }
        return new Place(route, route.getLong("trip_status_type") == TripStatus.IN_PROGRESS, routeStation,
                rs.getLong("station"), index, stops.size(), stationTimes(route).get(routeStation));
    }

    /** Место записи журнала: маршрут рейса и остановка или станция вне рейса. */
    private Place placeOf(DbRec change) throws Exception {
        Long tripRoute = change.getLong("trip_route");
        if (tripRoute == null) {
            return Place.station(UtCnv.toLong(change.get("station")));
        }
        return placeAny(requireRoute(tripRoute), change.getLong("route_station"));
    }

    /**
     * Место планового изменения состава вне рейса: станция, где вагон сейчас.
     *
     * @param time плановое время изменения
     */
    private Place currentStationOf(DbRec wagon, OffsetDateTime time) throws Exception {
        DbRec rec = db.loadSqlRec(CompositionSql.wagonStation(), Map.of("wagon", wagon.getLong("id")));
        Long station = rec == null ? null : rec.getLong("station");
        if (station == null && rec != null && isYardOrDepot(rec.getLong("location_type"))) {
            throw ApiException.conflict(
                    "Вагон {number} сейчас в депо или парке отстоя, не на станции: сначала передайте его на станцию",
                    "number", wagon.getString("number"));
        }
        if (station == null) {
            throw ApiException.conflict("Вагон {number} сейчас в рейсе: отцепку от поезда на {time} планируйте после "
                    + "прибытия", "number", wagon.getString("number"), "time", time);
        }
        return Place.station(station);
    }

    /**
     * Время порядка и нумерации: факт - не в будущем (в маршруте рейса в статусе «выполняется» - не раньше суток назад), сейчас
     * по умолчанию; план - в любое время, и задним числом: указанное, а по умолчанию - время стоянки на остановке.
     */
    private OffsetDateTime time(boolean fact, OffsetDateTime chosen, Place place) {
        if (fact) {
            if (!place.inProgress() && place.stopIndex() != 0) {
                throw ApiException.badRequest("До отправления состав фактом меняют только на станции отправления");
            }
            if (place.inProgress() && (place.stopIndex() <= 0 || place.stopIndex() >= place.stopCount() - 1)) {
                throw ApiException.badRequest("Выберите промежуточную остановку маршрута");
            }
            return place.inProgress() ? ActTime.check(chosen) : notFuture(chosen);
        }
        if (place.stopIndex() >= place.stopCount() - 1) {
            throw ApiException.badRequest("На станции прибытия изменения состава не планируются");
        }
        if (place.inProgress() && place.stopIndex() <= 0) {
            throw ApiException.badRequest("Маршрут рейса отправлен: выберите остановку в пути");
        }
        OffsetDateTime time = chosen != null ? chosen : place.stopTime();
        if (time == null) {
            throw ApiException.badRequest("Укажите плановое время");
        }
        return time;
    }

    private static OffsetDateTime notFuture(OffsetDateTime time) {
        OffsetDateTime now = OffsetDateTime.now();
        if (time == null) {
            return now;
        }
        if (time.isAfter(now.plusMinutes(1))) {
            throw ApiException.badRequest("Время не может быть в будущем");
        }
        return time.isAfter(now) ? now : time;
    }

    private static boolean isYardOrDepot(Long locationType) {
        return locationType != null && (locationType == LocationType.DEPOT || locationType == LocationType.YARD);
    }

    /** Расположение вагона на время по журналу; записи на это время нет - текущее; нет и его - null. */
    private DbRec locationAt(long wagon, OffsetDateTime time) throws Exception {
        DbRec rec = db.loadSqlRec(CompositionSql.wagonStationAt(), Map.of("wagon", wagon, "time", time));
        return rec != null ? rec : db.loadSqlRec(CompositionSql.wagonStation(), Map.of("wagon", wagon));
    }

    /** Станция, на которой вагон стоял на время; null - вагон был в рейсе, в депо или парке отстоя. */
    private Long stationAt(long wagon, OffsetDateTime time) throws Exception {
        DbRec rec = locationAt(wagon, time);
        return rec == null ? null : rec.getLong("station");
    }

    /** Отказ: вагон на время был не на станции - в депо или парке отстоя либо в рейсе. */
    private ApiException notOnStation(DbRec wagon, OffsetDateTime time) throws Exception {
        DbRec rec = locationAt(wagon.getLong("id"), time);
        if (rec != null && isYardOrDepot(rec.getLong("location_type"))) {
            return ApiException.conflict(
                    "Вагон {number} на {time} в депо или парке отстоя, не на станции: сначала передайте его на станцию",
                    "number", wagon.getString("number"), "time", time);
        }
        return ApiException.conflict("Вагон {number} на {time} был в рейсе, не на станции",
                "number", wagon.getString("number"), "time", time);
    }

    /** Место отцепки от поезда вне рейса - станция, на которой вагон был на время отцепки. */
    private Place stationOf(DbRec wagon, OffsetDateTime time) throws Exception {
        Long station = stationAt(wagon.getLong("id"), time);
        if (station == null) {
            throw notOnStation(wagon, time);
        }
        return Place.station(station);
    }

    /** Маршрут рейса не отправлялся после времени since: иначе изменение до отправления уже не отменить. */
    private void requireNotDepartedSince(long tripRoute, OffsetDateTime since) throws Exception {
        DbRec route = db.loadRec("trip_route", tripRoute);
        OffsetDateTime departed = route == null ? null : route.getDateTimeTZ("departed_dt");
        if (departed != null && departed.isAfter(since)) {
            throw ApiException.conflict("После этого маршрут рейса уже отправился - отменить нельзя");
        }
    }

    private static Map<String, Object> changeValues(int kind, OffsetDateTime time, Place place, Long plan,
                                                    String comment) {
        Map<String, Object> values = new HashMap<>();
        values.put("kind", kind);
        values.put("plan_status", kind == TripRouteWagonKind.PLAN
                ? Integer.valueOf(TripRouteWagonPlanStatus.WAITING) : null);
        values.put("dt", time);
        values.put("trip_route", place.route() == null ? null : place.tripRoute());
        values.put("route_station", place.routeStation());
        values.put("station", place.route() == null ? place.station() : null);
        values.put("trip_route_wagon_change_plan", plan);
        values.put("comment", comment == null || comment.isBlank() ? null : comment.trim());
        return values;
    }

    private static void putOpened(Map<String, Object> values, WagonJournal.Opened opened) {
        values.put("wagon_location", opened.location());
        values.put("wagon_status", opened.status());
        values.put("wagon_responsible", opened.responsibles().opened());
        values.put("closed_wagon_responsible", opened.responsibles().closed());
    }

    /** Записи журналов вагона, открытые фактом; не открывал - null. */
    private static WagonJournal.Opened opened(DbRec change) {
        Long location = change.getLong("wagon_location");
        Long status = change.getLong("wagon_status");
        return location == null || status == null ? null
                : new WagonJournal.Opened(location, status, new WagonJournal.Responsibles(
                change.getLong("wagon_responsible"), change.getLong("closed_wagon_responsible")));
    }

    private static List<Long> wagons(List<Long> list) {
        List<Long> wagons = list == null ? List.of() : new ArrayList<>(new LinkedHashSet<>(list));
        if (wagons.isEmpty()) {
            throw ApiException.badRequest("Отметьте вагоны");
        }
        return wagons;
    }

    /** Вагоны записей журнала: прицепок, отцепок и порядка и нумерации. */
    private static List<Long> wagonsOf(List<DbRec> recs) {
        Set<Long> res = new LinkedHashSet<>();
        for (DbRec r : recs) {
            if (TripRouteJournalStore.isSeq(r)) {
                TripRouteJournalStore.items(r).forEach(i -> res.add(i.wagon()));
            } else {
                res.add(r.getLong("wagon"));
            }
        }
        return List.copyOf(res);
    }

    // --- права

    private static boolean isPlanner(CurrentUser me) {
        return me.hasRole(RoleType.WAGON_PLANNER) || me.hasRole(RoleType.ADMIN);
    }

    private static void requirePlanner(CurrentUser me) {
        if (!isPlanner(me)) {
            throw ApiException.forbidden("Состав меняет планировщик вагонов");
        }
    }

    /** ЛНП рейса маршрута рейса route. */
    private boolean isChief(DbRec route, CurrentUser me) throws Exception {
        return db.loadSqlRec(CompositionSql.crewDuty(), Map.of("trip", route.getLong("trip"), "usr", me.id(),
                "duty", CrewDuty.LNP)) != null;
    }

    /** Мастер депо участка, через станцию которого идёт маршрут рейса. */
    private boolean isMaster(DbRec route, CurrentUser me) throws Exception {
        if (!me.hasRole(RoleType.MASTER) || me.section() == null) {
            return false;
        }
        return db.loadSqlRec(CompositionSql.routeStopInSection(),
                Map.of("route", route.getLong("route"), "section", me.section())) != null;
    }

    /**
     * Право на изменение состава: планировщик вагонов и администратор; факт в маршруте рейса в статусе «выполняется» -
     * ещё ЛНП рейса и мастер депо станции маршрута; план маршрута рейса в пути - ещё ЛНП рейса.
     */
    private void requireRight(CurrentUser me, Place place, boolean fact) throws Exception {
        if (hasRight(me, place, fact)) {
            return;
        }
        if (fact && place.inProgress()) {
            throw ApiException.forbidden("Состав маршрута рейса в пути меняет планировщик вагонов, ЛНП рейса или "
                    + "мастер депо станции маршрута");
        }
        requirePlanner(me);
    }

    private RouteRights rights(CurrentUser me, Place place) throws Exception {
        boolean planner = isPlanner(me);
        return RouteRights.of(planner, !planner && isChief(place.route(), me), !planner && isMaster(place.route(), me),
                place.inProgress());
    }

    /** Есть ли у сотрудника право на изменение состава - правило {@link #requireRight}. */
    private boolean hasRight(CurrentUser me, Place place, boolean fact) throws Exception {
        RouteRights rights = rights(me, place);
        return fact ? rights.fact() : rights.plan();
    }

    /**
     * Может ли сотрудник отметить план: вне рейса - планировщик; план маршрута рейса - ещё ЛНП рейса, в пути - и мастер
     * депо станции маршрута.
     */
    private boolean canMark(CurrentUser me, Place place) throws Exception {
        return place.route() == null ? isPlanner(me) : rights(me, place).mark();
    }

    /** Может ли сотрудник отменить план: кто может отметить его, и планировщик вагонов. */
    private boolean canCancelPlan(CurrentUser me, Place place) throws Exception {
        return canMark(me, place) || isPlanner(me);
    }

    /** Может ли сотрудник удалить факт (trip_route_wagon_change.id): журнал вагона. */
    boolean canUndo(CurrentUser me, long changeId) throws Exception {
        DbRec change = journalStore.load(changeId);
        if (change == null || change.getInt("kind") != TripRouteWagonKind.FACT) {
            return false;
        }
        return canUndo(me, placeOf(change));
    }

    /** Может ли сотрудник удалить факт: так же, как отметить; факт до отправления - ещё планировщик. */
    private boolean canUndo(CurrentUser me, Place place) throws Exception {
        if (place.route() != null && !place.inProgress() && isPlanner(me)) {
            return true;
        }
        return canMark(me, place);
    }

    // --- общее

    /** Журнал маршрута рейса: записи Факта и ожидающие записи Плана, по времени. */
    private List<DbRec> journalOf(long tripRoute) throws Exception {
        List<DbRec> recs = new ArrayList<>(journalStore.list(Map.of("trip_route", tripRoute,
                "kind", TripRouteWagonKind.FACT)));
        recs.addAll(waiting(tripRoute));
        recs.sort(TripRouteJournalStore.JOURNAL_ORDER);
        return recs;
    }

    /** Ожидающие записи Плана маршрута рейса, по времени. */
    private List<DbRec> waiting(long tripRoute) throws Exception {
        return journalStore.list(Map.of("trip_route", tripRoute, "kind", TripRouteWagonKind.PLAN,
                "plan_status", TripRouteWagonPlanStatus.WAITING));
    }

    /**
     * Записи журнала для показа: время и станция отработанного плана - вторым проходом, просрочка плана, права
     * текущего сотрудника.
     */
    List<CompositionChange> changes(List<DbRec> recs, CurrentUser me) throws Exception {
        List<CompositionChange> res = DbRecMapper.toList(recs, CompositionChange.class);
        Map<Long, DbRec> planById = new HashMap<>();
        List<Long> planIds = res.stream().map(CompositionChange::getTripRouteWagonChangePlan)
                .filter(Objects::nonNull).toList();
        if (!planIds.isEmpty()) {
            for (DbRec p : journalStore.list(Map.of("id", planIds))) {
                planById.put(p.getLong("id"), p);
            }
        }
        Map<Long, ActionLog.Author> authors = actionLog.authors(ActionLog.WAGON_CHANGE,
                res.stream().map(CompositionChange::getId).toList(), LogChangeType.CREATED);
        Map<Long, OffsetDateTime> lastFacts = new HashMap<>();
        OffsetDateTime now = OffsetDateTime.now();
        Map<Long, Place> places = new HashMap<>();
        for (int i = 0; i < res.size(); i++) {
            CompositionChange c = res.get(i);
            DbRec rec = recs.get(i);
            ActionLog.Author author = authors.get(c.getId());
            c.setUsr(author == null ? null : new UserRef(author.usr()));
            Long tripRoute = rec.getLong("trip_route");
            c.setTripRoute(tripRoute == null ? null : new TripRouteRef(tripRoute));
            c.setStopStation(tripRoute == null ? null : rec.getLong("place_station"));
            if (rec.get("train") != null) {
                c.setTrain(new TrainRef(rec.getLong("train")));
            }
            if (TripRouteJournalStore.isSeq(rec)) {
                c.setTripRouteWagonChangeItem(showItems(TripRouteJournalStore.items(rec)));
            }
            DbRec plan = c.getTripRouteWagonChangePlan() == null ? null : planById.get(c.getTripRouteWagonChangePlan());
            if (plan != null) {
                c.setPlanDt(plan.getDateTimeTZ("dt"));
                c.setPlanStation(plan.getLong("place_station"));
            }
            boolean waiting = c.getKind() == TripRouteWagonKind.PLAN && c.getPlanStatus() != null
                    && c.getPlanStatus() == TripRouteWagonPlanStatus.WAITING;
            c.setOverdue(waiting && c.getDt().isBefore(now));
            if (tripRoute != null) {
                describeSeqNum(c, rec, waiting, lastFacts);
            }
            Place place = tripRoute == null ? Place.station(UtCnv.toLong(rec.get("station")))
                    : places.computeIfAbsent(tripRoute * 1_000_000L + UtCnv.toLong(rec.get("route_station")),
                    k -> placeQuiet(tripRoute, rec.getLong("route_station")));
            c.setCanMark(waiting && canMark(me, place));
            c.setCanCancel(waiting && canCancelPlan(me, place));
            c.setCanUndo(c.getKind() == TripRouteWagonKind.FACT && canUndo(me, place));
            // исправить: ожидающий план - кто может его отменить, факт (только основания) - кто может его удалить
            c.setCanEdit(waiting ? canCancelPlan(me, place) : c.isCanUndo());
            boolean cancelled = c.getKind() == TripRouteWagonKind.PLAN && c.getPlanStatus() != null
                    && c.getPlanStatus() == TripRouteWagonPlanStatus.CANCELLED;
            c.setCanRestore(cancelled && canCancelPlan(me, place));
            if (waiting && tripRoute != null && holdsResponsibles(rec, place)) {
                List<Long> chosen = wagonJournal.waitingPlanUsrs(rec.getLong("wagon"), tripRoute,
                        responsiblePoint(rec.getInt("change_type")));
                if (chosen != null) {
                    c.setResponsibleChosen(true);
                    c.setResponsibleUsrs(chosen.stream().map(UserRef::new).toList());
                }
            }
        }
        refResolver.resolve(res);
        return res;
    }

    /** Место записи для расчёта прав в списке: ошибка загрузки - исключение без проверок. */
    private Place placeQuiet(long tripRoute, Long routeStation) {
        try {
            DbRec route = db.loadSqlRec(CompositionSql.tripRoute(), Map.of("id", tripRoute));
            return placeAny(route, routeStation);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // --- ответственные, выбранные заранее у плана маршрута рейса
    //
    // Хранятся планом ответственных вагона (wagon_responsible, слой "план") на маршрут рейса плана: у прицепки - на
    // стадию "отправление", у отцепки - на стадию "прибытие". Нет плана - не выбирали, план без сотрудников -
    // "ответственный не назначен". У прицепки на станции отправления это обычный план на маршрут рейса: его
    // отрабатывает отметка отправления. У прицепки в пути вагона на отправлении в составе нет, и отметка отправления
    // этот план не трогает.

    /** Стадия маршрута рейса, на которую записан выбор у плана вида changeType. */
    private static int responsiblePoint(int changeType) {
        return changeType == TripRouteWagonChangeType.ATTACH ? WagonResponsibleTripPoint.DEPARTURE
                : WagonResponsibleTripPoint.ARRIVAL;
    }

    /**
     * Принадлежит ли выбору плана план ответственных своей стадии: на станции отправления - у маршрута рейса в статусе
     * "план"; у прицепки в пути - если вагона нет в составе на отправлении.
     */
    private boolean holdsResponsibles(long tripRoute, long wagon, int changeType, Place place) throws Exception {
        if (place.route() == null) {
            return false;
        }
        boolean planned = place.route().getLong("trip_status_type") == TripStatus.PLANNED;
        if (place.stopIndex() == 0) {
            return planned;
        }
        return changeType != TripRouteWagonChangeType.ATTACH || !planned
                || journal.at(tripRoute, TripRouteWagonKind.PLAN, place.route().getDateTimeTZ("planned_dt")).stream()
                .noneMatch(r -> r.getLong("wagon") == wagon);
    }

    /** То же по записи плана прицепки или отцепки. */
    private boolean holdsResponsibles(DbRec change, Place place) throws Exception {
        return !TripRouteJournalStore.isSeq(change) && place.route() != null
                && holdsResponsibles(place.tripRoute(), change.getLong("wagon"), change.getInt("change_type"), place);
    }

    /**
     * Записать выбранных заранее ответственных плана маршрута рейса (проверены).
     *
     * @param time плановое время прицепки или отцепки
     * @param usrs ответственные; пусто - "не назначен", null - не выбраны
     */
    private void setPlanResponsibles(long tripRoute, long wagon, int changeType, Place place, OffsetDateTime time,
                                     List<Long> usrs) throws Exception {
        if (!holdsResponsibles(tripRoute, wagon, changeType, place)) {
            return;
        }
        if (usrs == null) {
            wagonJournal.cancelPlan(wagon, tripRoute, responsiblePoint(changeType));
            return;
        }
        wagonJournal.setPlan(wagon, tripRoute, responsiblePoint(changeType), time, usrs);
    }

    /** На маршрут рейса ответственных выбирают только из бригады рейса. */
    private void requireCrew(List<Long> usrs, long trip) throws Exception {
        Set<Long> crew = responsibleService.candidates(null, trip, List.of()).stream()
                .filter(c -> c.getCrewDutyType() != null)
                .map(ResponsibleCandidate::getId)
                .collect(Collectors.toSet());
        if (!crew.containsAll(usrs)) {
            throw ApiException.badRequest("На маршрут рейса ответственных выбирают из бригады рейса");
        }
    }

    /**
     * Кто станет ответственным за вагон при отцепке на станции отправления до отправления: выбранные при отметке, а без
     * них - выбранные в плане; не выбирали или план другой - null: ответственные не меняются.
     *
     * @param plan   запись плана (trip_route_wagon_change.id)
     * @param marked выбранные при отметке; null - не выбраны
     */
    private List<Long> departureDetachResponsibles(long plan, List<Long> marked) throws Exception {
        DbRec change = journalStore.load(plan);
        if (change.get("trip_route") == null || change.getInt("change_type") != TripRouteWagonChangeType.DETACH) {
            return null;
        }
        Place place = placeOf(change);
        if (place.stopIndex() != 0) {
            return null;
        }
        return marked != null ? marked
                : wagonJournal.waitingPlanUsrs(change.getLong("wagon"), place.tripRoute(),
                WagonResponsibleTripPoint.ARRIVAL);
    }

    /** То же по id записи плана прицепки или отцепки. */
    private void switchPlanResponsibles(long plan, int status, int newStatus) throws Exception {
        DbRec change = journalStore.load(plan);
        if (change.get("trip_route") == null || TripRouteJournalStore.isSeq(change)) {
            return;
        }
        Place place = placeOf(change);
        // у прицепки на станции отправления это план на маршрут рейса: его отрабатывает отметка отправления
        if (!(change.getInt("change_type") == TripRouteWagonChangeType.ATTACH && place.stopIndex() == 0)) {
            switchPlanResponsibles(change, place, status, newStatus);
        }
    }

    /** Перевести выбор плана change из статуса status в newStatus (WagonResponsiblePlanStatus); выбора нет - ничего. */
    private void switchPlanResponsibles(DbRec change, Place place, int status, int newStatus) throws Exception {
        if (holdsResponsibles(change, place)) {
            wagonJournal.switchPlan(change.getLong("wagon"), place.tripRoute(),
                    responsiblePoint(change.getInt("change_type")), status, newStatus);
        }
    }

    /** Вагоны порядка и нумерации для показа, по позиции. */
    private static List<CompositionChangeItem> showItems(List<TripRouteJournalStore.Item> items) {
        List<CompositionChangeItem> res = new ArrayList<>();
        for (TripRouteJournalStore.Item i : items) {
            CompositionChangeItem item = new CompositionChangeItem();
            item.setWagon(new WagonRef(i.wagon()));
            item.setSeq(i.seq());
            item.setNum(i.num());
            res.add(item);
        }
        return res;
    }

    /**
     * Сведения о номерах и порядке, которые зависят от состава на время записи: у порядка и нумерации - что изменено
     * относительно состава до неё; у ожидающего плана - номера, которые вагоны получат вместо заданных, если заданные
     * заняты.
     */
    private void describeSeqNum(CompositionChange c, DbRec rec, boolean waiting, Map<Long, OffsetDateTime> lastFacts)
            throws Exception {
        boolean fact = c.getKind() == TripRouteWagonKind.FACT;
        boolean seqNum = TripRouteJournalStore.isSeq(rec);
        if (!(fact && seqNum)
                && !(waiting && (seqNum || TripRouteJournalStore.isType(rec, TripRouteWagonChangeType.ATTACH)))) {
            return;
        }
        long tripRoute = rec.getLong("trip_route");
        OffsetDateTime time = c.getDt();
        if (!fact) {
            // просроченный план действует с последнего факта маршрута рейса
            if (!lastFacts.containsKey(tripRoute)) {
                lastFacts.put(tripRoute, journal.lastFact(tripRoute));
            }
            OffsetDateTime last = lastFacts.get(tripRoute);
            if (last != null && time.isBefore(last)) {
                time = last;
            }
        }
        int kind = fact ? TripRouteWagonKind.FACT : TripRouteWagonKind.PLAN;
        if (seqNum) {
            List<DbRec> before = db.loadSql(CompositionSql.statesBefore(), Map.of("tripRoute", tripRoute,
                    "kind", kind, "time", time));
            Map<Long, Integer> items = new LinkedHashMap<>();
            TripRouteJournalStore.items(rec).forEach(i -> items.put(i.wagon(), i.num()));
            List<Long> was = before.stream().map(r -> r.getLong("wagon")).filter(items::containsKey).toList();
            List<Long> became = items.keySet().stream().filter(was::contains).toList();
            c.setSeqChanged(!was.equals(became));
            c.setNumChanged(before.stream().anyMatch(r -> items.containsKey(r.getLong("wagon").longValue())
                    && items.get(r.getLong("wagon").longValue()) != r.getInt("num")));
            Map<Long, Integer> prevNums = new HashMap<>();
            before.forEach(r -> prevNums.put(r.getLong("wagon"), r.getInt("num")));
            c.getTripRouteWagonChangeItem().forEach(item -> item.setPrevNum(prevNums.get(item.getWagon().getId())));
        }
        if (!waiting) {
            return;
        }
        Map<Long, Integer> expected = new HashMap<>();
        journal.at(tripRoute, kind, time).forEach(r -> expected.put(r.getLong("wagon"), r.getInt("num")));
        if (seqNum) {
            for (CompositionChangeItem item : c.getTripRouteWagonChangeItem()) {
                Integer num = expected.get(item.getWagon().getId());
                if (num != null && num != item.getNum()) {
                    item.setExpectedNum(num);
                }
            }
        } else {
            Integer num = expected.get(rec.getLong("wagon").longValue());
            if (num != null && num != rec.getInt("num")) {
                c.setExpectedNum(num);
            }
        }
    }

    /** Вагоны с текущими расположением, состоянием и поездом; пассажирский - по типу вагона. */
    <T extends CompositionWagon> List<T> wagons(List<Long> wagons, Class<T> clazz) throws Exception {
        if (wagons.isEmpty()) {
            return new ArrayList<>();
        }
        List<DbRec> recs = db.loadSql(CompositionSql.wagons(), Map.of("wagons", wagons));
        List<T> res = new ArrayList<>();
        for (DbRec r : recs) {
            T w = DbRecMapper.toObject(r, clazz);
            w.setPassenger(!TripService.NOT_PASSENGER.contains(r.getString("code")));
            if (r.get("trip_route") != null) {
                w.setTripRoute(new TripRouteRef(r.getLong("trip_route")));
            }
            Long train = trainMembership.currentTrain(w.getWagon());
            w.setTrain(train == null ? null : new TrainRef(train));
            res.add(w);
        }
        addResponsibles(res);
        refResolver.resolve(res);
        return res;
    }

    /** Текущие ответственные за вагоны - по текущей записи журнала ответственных вагона. */
    private void addResponsibles(List<? extends CompositionWagon> list) throws Exception {
        Map<Long, CompositionWagon> byRecord = new HashMap<>();
        for (CompositionWagon w : list) {
            if (w.getWagonResponsible() != null) {
                byRecord.put(w.getWagonResponsible(), w);
            }
        }
        if (byRecord.isEmpty()) {
            return;
        }
        for (DbRec rec : db.loadSql(WagonSql.responsibleUsrs(), Map.of("records", List.copyOf(byRecord.keySet())))) {
            byRecord.get(rec.getLong("wagon_responsible")).getResponsibleUsrs().add(new UserRef(rec.getLong("usr")));
        }
        refResolver.resolve(list.stream().flatMap(w -> w.getResponsibleUsrs().stream()).toList());
    }

    /** Маршрут рейса (CompositionSql.tripRoute). */
    DbRec requireRoute(long id) throws Exception {
        DbRec route = db.loadSqlRec(CompositionSql.tripRoute(), Map.of("id", id));
        if (route == null) {
            throw ApiException.notFound("Маршрут рейса не найден");
        }
        return route;
    }

    private static void requireActiveRoute(DbRec route) {
        if (!ACTIVE.contains(route.getLong("trip_status_type"))) {
            throw ApiException.conflict("Маршрут рейса закончен или отменён");
        }
    }

    private DbRec requireChange(long id) throws Exception {
        DbRec change = journalStore.load(id);
        if (change == null) {
            throw ApiException.notFound("Запись журнала состава не найдена");
        }
        return change;
    }

    private DbRec requireWagon(long id) throws Exception {
        DbRec wagon = db.loadRec("wagon", id);
        if (wagon == null) {
            throw ApiException.badRequest("Вагон не найден");
        }
        return wagon;
    }

    /** Сбросить кэш сотрудников бригады рейса маршрута рейса: их вагоны могли поменяться. */
    private void evictCrew(long tripRoute) throws Exception {
        DbRec route = db.loadRec("trip_route", tripRoute);
        if (route == null) {
            return;
        }
        for (DbRec r : db.loadList("trip_crew", Map.of("trip", route.getLong("trip")))) {
            currentUserService.evict(r.getLong("usr"));
        }
    }

}
