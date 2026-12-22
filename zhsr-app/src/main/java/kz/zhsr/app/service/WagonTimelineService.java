package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kiscore.utils.UtCnv;
import kz.kis.kiscore.utils.UtDb;
import kz.kis.kisdbtools.ref.RefResolver;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.constants.TripRouteWagonChangeType;
import kz.zhsr.app.constants.TripRouteWagonPlanStatus;
import kz.zhsr.app.constants.TransferKind;
import kz.zhsr.app.constants.WagonLocationCause;
import kz.zhsr.app.dto.ref.TripRouteRef;
import kz.zhsr.app.dto.ref.WagonRef;
import kz.zhsr.app.dto.timeline.TimelineEvent;
import kz.zhsr.app.dto.timeline.TimelineLane;
import kz.zhsr.app.dto.timeline.TimelineSegment;
import kz.zhsr.app.dto.timeline.TimelineTrip;
import kz.zhsr.app.dto.timeline.TimelineWagon;
import kz.zhsr.app.dto.timeline.WagonTimeline;
import kz.zhsr.app.dto.wagon.TransferPlace;
import kz.zhsr.core.constants.LocationType;
import kz.zhsr.core.constants.TripRouteWagonKind;
import kz.zhsr.core.constants.TripStatus;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Таймлайн вагонов: события (прицепка, отцепка, передача) и расположения (в рейсе, на станции, в депо, в парке отстоя).
 * <p>
 * Первая полоса вагона - факт (журнал расположения и выполненные события), продолженный планами. Невыполненные планы
 * по времени продолжают полосу, если события можно выстроить без противоречий: прицепить можно вагон, который стоит на
 * станции прицепки и не прицеплен к маршруту рейса; отцепить - вагон, который прицеплен к этому маршруту рейса;
 * передать - вагон, не прицепленный к маршруту рейса и в расположении «откуда». Расположение к моменту события
 * считается по порядку событий, как в {@link WagonModel}: маршрут рейса, к которому прицеплен вагон, отправляет его в
 * рейс и приводит на станцию прибытия. Событие, которое нельзя продолжить ни от одной полосы, начинает новую полосу.
 */
@Service
public class WagonTimelineService {

    /** На сколько раньше первого невыполненного плана начинается период расписания без рейса. */
    private static final Duration SCHEDULE_BEFORE = Duration.ofDays(2);
    /** На сколько назад от настоящего момента или времени операции окна подгружается история выбранных вагонов. */
    private static final Duration HISTORY = Duration.ofDays(1);

    /**
     * Что показать.
     *
     * @param wagons    вагоны; пусто - вагоны маршрута рейса или поезда
     * @param train     поезд: его вагоны сейчас; null - не задан
     * @param tripRoute маршрут рейса: вагоны, которые так или иначе будут в его составе; null - не задан
     * @param from      начало периода; null - по правилу
     * @param to        конец периода; null - по правилу
     * @param candidate операция, которую готовит окно: её план добавляется каждому вагону и раскладывается по полосам
     *                  так же, как записанные планы; null - нет
     * @param candidateWagons вагоны, которым готовится операция; пусто - всем вагонам запроса
     * @param wagonCandidates операции окна отдельных вагонов (POST): каждая добавляется к планам своего вагона, как
     *                        candidate; null - нет
     * @param shownTripRoute  маршрут рейса окна: всегда показывается своей строкой (WagonTimeline.route), период по
     *                        правилу его захватывает; null - нет
     * @param operationAt     время операции окна: период по правилу его захватывает (выноска «Время операции» видна
     *                        всегда); null - нет
     */
    public record Query(List<Long> wagons,
                        Long train,
                        Long tripRoute,
                        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
                        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
                        Candidate candidate,
                        List<Long> candidateWagons,
                        List<WagonCandidate> wagonCandidates,
                        Long shownTripRoute,
                        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime operationAt) {
    }

    /**
     * Операция окна одного вагона: формирующая операция перед прицепкой (отцепка от другого маршрута рейса, передача
     * из депо) или сама прицепка.
     */
    public record WagonCandidate(long wagon, Candidate candidate) {
    }

    /**
     * Операция окна: прицепка, отцепка или передача.
     *
     * @param cause     WagonLocationCause.ATTACH, DETACH или TRANSFER
     * @param dt        время операции
     * @param tripRoute маршрут рейса прицепки или отцепки
     * @param station   станция прицепки или отцепки; null у отцепки - станция, на которой вагон
     * @param fromStation передача: откуда (одно из трёх полей)
     * @param toStation   передача: куда (одно из трёх полей)
     * @param markPlan    отметка выполнения записанного плана (trip_route_wagon_change.id): событие плана
     *                    помечается marked: у отцепки - в его время, прицепка переносится на время операции окна
     * @param replacePlan передача: записанный план (transfer_wagon.id), который окно исправляет или отмечает: вместо него
     *                    на таймлайне - операция окна; null - новая передача
     */
    public record Candidate(Integer cause,
                            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime dt,
                            Long tripRoute, Long station,
                            Long fromStation, Long fromDepot, Long fromYard,
                            Long toStation, Long toDepot, Long toYard, Long markPlan,
                            Long replacePlan) {
    }

    /** Невыполненный план вагона: прицепка, отцепка или передача; pending - передача по акту, который ожидает приёма. */
    private record Plan(int cause, OffsetDateTime dt, Long tripRoute, long fromType, Long fromPlace, long toType,
                        Long toPlace, boolean candidate, boolean marked, boolean pending) {

        /** Порядок событий одного времени: отцепка, передача, прицепка. */
        int rank() {
            return cause == WagonLocationCause.DETACH ? 0 : cause == WagonLocationCause.TRANSFER ? 1 : 2;
        }
    }

    /** Полоса в построении: участки и состояние после последнего. */
    private static final class Lane {
        final List<TimelineSegment> segments = new ArrayList<>();
        /** маршрут рейса, к которому вагон прицеплен и который ещё не прибыл; null - не прицеплен */
        Long tripRoute;
        /** время, раньше которого маршруты рейса уже учтены */
        OffsetDateTime cursor;
        /** в полосе есть операция окна: в неё идут следующие операции окна вагона */
        boolean window;
        /**
         * участок рейса после прицепки окна, когда маршрут рейса к её времени уже прибыл: схема показывает намерение -
         * вагон в рейсе, - и участок остаётся без конца; null - нет
         */
        TimelineSegment held;

        TimelineSegment last() {
            return segments.isEmpty() ? null : segments.get(segments.size() - 1);
        }
    }

    private final Db db;
    private final CurrentUserService currentUserService;
    private final RefResolver refResolver;
    private final WagonPlans wagonPlans;
    private final TripRouteJournalStore journalStore;

    public WagonTimelineService(Db db, CurrentUserService currentUserService, RefResolver refResolver,
                                WagonPlans wagonPlans, TripRouteJournalStore journalStore) {
        this.db = db;
        this.currentUserService = currentUserService;
        this.refResolver = refResolver;
        this.wagonPlans = wagonPlans;
        this.journalStore = journalStore;
    }

    /**
     * Таймлайн вагонов (GET /wagon-timeline).
     * <p>
     * Период по умолчанию. Маршрут рейса задан: начало - отправление маршрута рейса, расширенное его прицепками и
     * отцепками (см. tripBounds) и операцией окна. Конец выполненного маршрута рейса - его конец (или последняя отцепка),
     * у остальных - самое позднее из событий и маршрутов рейса планов, настоящего момента и конца маршрута рейса. Вагоны
     * выбраны, маршрута рейса нет: начало - самое раннее из последней фактической прицепки, последней фактической
     * передачи и текущего расположения (у вагона, отцепленного от рейса, - и начала этого рейса), но не раньше чем за
     * сутки до настоящего момента или времени операции окна (что раньше); конец - как выше. Только поезд: начало - на
     * два дня раньше первого невыполненного плана вагонов (или настоящего момента); конец - как выше.
     * <p>
     * Период по умолчанию расширяется до начала каждой ветки: причина ветки (рейс или план) видна.
     */
    public WagonTimeline timeline(Query query) throws Exception {
        currentUserService.get();
        OffsetDateTime now = OffsetDateTime.now();
        DbRec trip = query.tripRoute() == null ? null : tripRoute(query.tripRoute());
        List<Long> wagons = wagonIds(query, trip);
        WagonTimeline res = new WagonTimeline();
        res.setNow(now);
        if (wagons.isEmpty()) {
            res.setFrom(query.from() != null ? query.from() : now);
            res.setTo(query.to() != null ? query.to() : now);
            return res;
        }

        // маршруты рейса операций окна нужны таймлайну, даже если вагонов в них ещё нет: прицепка окна отправляет вагон
        // в рейс по расписанию маршрута рейса
        List<Long> extraRoutes = new ArrayList<>();
        if (query.tripRoute() != null) {
            extraRoutes.add(query.tripRoute());
        }
        if (query.candidate() != null && query.candidate().tripRoute() != null) {
            extraRoutes.add(query.candidate().tripRoute());
        }
        List<WagonCandidate> perWagon = query.wagonCandidates() == null ? List.of() : query.wagonCandidates();
        perWagon.stream().map(WagonCandidate::candidate).filter(Objects::nonNull).map(Candidate::tripRoute)
                .filter(Objects::nonNull).forEach(extraRoutes::add);
        WagonModel data = wagonPlans.load(wagons, extraRoutes.stream().distinct().toList(), null);
        Map<Long, List<Plan>> plans = new HashMap<>();
        for (long wagon : wagons) {
            Set<Long> marks = perWagon.stream()
                    .filter(wc -> wc.wagon() == wagon && wc.candidate() != null && wc.candidate().markPlan() != null)
                    .map(wc -> wc.candidate().markPlan()).collect(Collectors.toSet());
            Set<Long> replaced = perWagon.stream()
                    .filter(wc -> wc.wagon() == wagon && wc.candidate() != null && wc.candidate().replacePlan() != null)
                    .map(wc -> wc.candidate().replacePlan()).collect(Collectors.toSet());
            List<Plan> list = plans(data, wagon, marks, replaced);
            List<Plan> added = new ArrayList<>();
            Plan candidate = candidate(query.candidate());
            boolean forWagon = query.candidateWagons() == null || query.candidateWagons().isEmpty()
                    || query.candidateWagons().contains(wagon);
            if (candidate != null && forWagon) {
                added.add(candidate);
            }
            for (WagonCandidate wc : perWagon) {
                Plan p = wc.wagon() == wagon ? candidate(wc.candidate()) : null;
                if (p != null) {
                    added.add(p);
                }
            }
            if (!added.isEmpty()) {
                // операции окна - среди планов по времени: они продолжают цепочку и готовят место следующим планам,
                // а если вагон к их времени не там, уходят в свою полосу
                list.addAll(added);
                list.sort(Comparator.comparing(Plan::dt).thenComparingInt(Plan::rank));
            }
            plans.put(wagon, list);
        }
        Map<Long, List<DbRec>> factChanges = UtDb.collectGroupBy_records(journalStore.wagonChanges(
                Map.of("wagon", wagons, "kind", TripRouteWagonKind.FACT)), "wagon");
        Map<Long, List<DbRec>> factTransfers = UtDb.collectGroupBy_records(db.loadList("transfer_wagon",
                Map.of("wagon", wagons, "kind", TransferKind.FACT)), "wagon");

        Map<Long, List<DbRec>> factRoutes = UtDb.collectGroupBy_records(db.loadList("trip_route_wagon",
                Map.of("wagon", wagons, "kind", TripRouteWagonKind.FACT)), "wagon");
        Map<Long, List<DbRec>> factTrains = UtDb.collectGroupBy_records(db.loadList("train_wagon",
                Map.of("wagon", wagons, "kind", TripRouteWagonKind.FACT)), "wagon");

        boolean tripDone = trip != null && UtCnv.toLong(trip.getLong("trip_status_type")) == TripStatus.DONE;
        OffsetDateTime[] tripBounds = trip != null ? tripBounds(trip, wagons) : null;
        OffsetDateTime from = query.from() != null ? query.from()
                : trip != null ? (candidateDt(query) != null
                        ? earlier(tripBounds[0], candidateDt(query)) : tripBounds[0])
                : defaultFrom(query, trip, wagons, plans, factChanges, factTransfers, now);
        // журнал расположения нужен и раньше начала периода: по нему видно, продолжает ли план или рейс цепочку
        OffsetDateTime since = from;
        for (long wagon : wagons) {
            for (Plan plan : plans.get(wagon)) {
                since = earlier(since, plan.dt());
            }
            for (DbRec planned : plannedRoutes(data, wagon)) {
                since = earlier(since, planned.getDateTimeTZ("beg"));
            }
        }
        Map<Long, List<DbRec>> locations = UtDb.collectGroupBy_records(
                db.loadSql(WagonTimelineSql.locations(), Map.of("wagons", wagons, "since", since)), "wagon");
        Map<Long, DbRec> trips = trips(data, locations);

        List<TimelineWagon> list = new ArrayList<>();
        OffsetDateTime last = now;
        // начало периода, который считает Система, захватывает начало каждой ветки - её причину
        OffsetDateTime causes = from;
        for (long wagon : wagons) {
            List<Lane> lanes = lanes(data, trips, wagon, locations.getOrDefault(wagon, List.of()),
                    events(factChanges.getOrDefault(wagon, List.of()), factTransfers.getOrDefault(wagon, List.of())),
                    factRoutes.getOrDefault(wagon, List.of()), factTrains.getOrDefault(wagon, List.of()),
                    plans.get(wagon));
            // передача, которая ожидает приёма, видна всегда, даже если акт оформлен раньше начала периода
            for (Plan plan : plans.get(wagon)) {
                if (plan.pending() && trip == null) {
                    causes = earlier(causes, plan.dt());
                }
            }
            for (Lane lane : lanes.subList(Math.min(1, lanes.size()), lanes.size())) {
                causes = earlier(causes, lane.segments.get(0).getDbeg());
            }
            for (Lane lane : lanes) {
                for (TimelineSegment s : lane.segments) {
                    last = later(last, s.getDbeg());
                    last = later(last, s.getDend());
                }
            }
            TimelineWagon w = new TimelineWagon();
            w.setWagon(new WagonRef(wagon));
            w.setModelType(data.wagon(wagon) == null ? null : data.wagon(wagon).modelType);
            w.setLanes(lanes.stream().map(l -> {
                TimelineLane lane = new TimelineLane();
                lane.setSegments(l.segments);
                return lane;
            }).toList());
            list.add(w);
        }
        if (trip != null) {
            last = later(last, trip.getDateTimeTZ("fin"));
        }
        OffsetDateTime toByRule = query.to() != null ? query.to()
                : tripDone ? tripBounds[1] : last;
        OffsetDateTime fromByRule = query.from() != null ? from : causes;
        // маршрут рейса окна - своей строкой, всегда; период по правилу - от его отправления до прибытия тоже
        TimelineSegment route = shownRoute(query.shownTripRoute());
        if (route != null) {
            if (query.from() == null) {
                fromByRule = earlier(fromByRule, route.getDbeg());
            }
            if (query.to() == null) {
                toByRule = later(toByRule, route.getDend());
            }
            res.setRoute(route);
        }
        // время операции окна - в периоде по правилу всегда, даже без операции на ленте
        if (query.operationAt() != null) {
            if (query.from() == null) {
                fromByRule = earlier(fromByRule, query.operationAt());
            }
            if (query.to() == null) {
                toByRule = later(toByRule, query.operationAt());
            }
        }
        OffsetDateTime to = toByRule;
        OffsetDateTime shownFrom = fromByRule;
        for (TimelineWagon w : list) {
            w.setLanes(w.getLanes().stream().map(l -> clip(l, shownFrom, to)).filter(l -> !l.getSegments().isEmpty())
                    .toList());
        }
        res.setFrom(shownFrom);
        res.setTo(to);
        res.setWagons(list);
        res.setTrips(tripTimes(res));
        refResolver.resolve(res);
        return res;
    }

    /** План и факт отправления и прибытия маршрутов рейса участков и событий таймлайна - для подсказки. */
    private List<TimelineTrip> tripTimes(WagonTimeline tl) throws Exception {
        List<TimelineSegment> segs = new ArrayList<>();
        tl.getWagons().forEach(w -> w.getLanes().forEach(l -> segs.addAll(l.getSegments())));
        if (tl.getRoute() != null) {
            segs.add(tl.getRoute());
        }
        Set<Long> ids = new HashSet<>();
        for (TimelineSegment s : segs) {
            if (s.getTripRoute() != null) {
                ids.add(s.getTripRoute().getId());
            }
            s.getEvents().stream().filter(e -> e.getTripRoute() != null).forEach(e -> ids.add(e.getTripRoute().getId()));
        }
        if (ids.isEmpty()) {
            return List.of();
        }
        return db.loadSql(WagonTimelineSql.tripTimes(), Map.of("tripRoutes", List.copyOf(ids)), TimelineTrip.class);
    }

    // --- вагоны и период

    /**
     * Период выбранного маршрута рейса: от начала до конца, расширенный временем его прицепок и отцепок (выполненных и
     * ожидающих) и началом стоянки его вагонов на станции перед отправлением, но не раньше первой прицепки (а без
     * прицепок - не раньше чем за сутки до начала).
     *
     * @return {начало, конец}
     */
    private OffsetDateTime[] tripBounds(DbRec trip, List<Long> wagons) throws Exception {
        OffsetDateTime beg = trip.getDateTimeTZ("beg");
        OffsetDateTime from = beg;
        OffsetDateTime to = trip.getDateTimeTZ("fin");
        for (DbRec change : journalStore.wagonChanges(Map.of("trip_route", trip.getLong("id")))) {
            boolean valid = change.getInt("kind") == TripRouteWagonKind.FACT
                    || UtCnv.toLong(change.get("plan_status")) == TripRouteWagonPlanStatus.WAITING;
            if (valid) {
                from = earlier(from, change.getDateTimeTZ("dt"));
                to = later(to, change.getDateTimeTZ("dt"));
            }
        }
        OffsetDateTime limit = from.isBefore(beg) ? from : beg.minus(HISTORY);
        // нахождение вагонов на станции перед отправлением - с начала стоянки, но не раньше границы
        for (DbRec stay : db.loadSql(WagonTimelineSql.stationBefore(),
                Map.of("wagons", wagons, "station", LocationType.STATION, "beg", beg))) {
            OffsetDateTime dt = stay.getDateTimeTZ("dbeg");
            from = earlier(from, dt.isBefore(limit) ? limit : dt);
        }
        return new OffsetDateTime[]{from, to};
    }

    private List<Long> wagonIds(Query query, DbRec trip) throws Exception {
        if (query.wagons() != null && !query.wagons().isEmpty()) {
            return new ArrayList<>(new LinkedHashSet<>(query.wagons()));
        }
        if (trip != null) {
            return db.loadSql(WagonTimelineSql.tripRouteWagons(), Map.of("tripRoute", trip.getLong("id"))).stream()
                    .map(r -> r.getLong("wagon")).toList();
        }
        if (query.train() != null) {
            return db.loadSql(WagonTimelineSql.currentTrainWagons(),
                    Map.of("train", query.train(), "kind", TripRouteWagonKind.FACT)).stream()
                    .map(r -> r.getLong("wagon")).toList();
        }
        return List.of();
    }

    private DbRec tripRoute(long id) throws Exception {
        List<DbRec> rows = db.loadSql(WagonTimelineSql.tripRoutes(), Map.of("tripRoutes", List.of(id)));
        if (rows.isEmpty()) {
            throw ApiException.notFound("Маршрут рейса не найден");
        }
        return rows.get(0);
    }

    /** Самое раннее время операций окна: общей и отдельных вагонов; операций нет - null. */
    private static OffsetDateTime candidateDt(Query query) {
        OffsetDateTime res = query.candidate() == null ? null : query.candidate().dt();
        if (query.wagonCandidates() != null) {
            for (WagonCandidate wc : query.wagonCandidates()) {
                OffsetDateTime dt = wc.candidate() == null ? null : wc.candidate().dt();
                if (dt != null) {
                    res = res == null ? dt : earlier(res, dt);
                }
            }
        }
        return res;
    }

    private OffsetDateTime defaultFrom(Query query, DbRec trip, List<Long> wagons, Map<Long, List<Plan>> plans,
                                       Map<Long, List<DbRec>> factChanges, Map<Long, List<DbRec>> factTransfers,
                                       OffsetDateTime now) throws Exception {
        boolean schedule = trip == null && query.train() != null
                && (query.wagons() == null || query.wagons().isEmpty());
        if (schedule) {
            OffsetDateTime first = now;
            for (List<Plan> list : plans.values()) {
                for (Plan plan : list) {
                    first = earlier(first, plan.dt());
                }
            }
            return first.minus(SCHEDULE_BEFORE);
        }
        Map<Long, DbRec> current = new HashMap<>();
        for (DbRec r : db.loadSql(WagonTimelineSql.currentLocations(), Map.of("wagons", wagons))) {
            current.put(r.getLong("wagon"), r);
        }
        Map<Long, DbRec> previous = new HashMap<>();
        for (DbRec r : db.loadSql(WagonTimelineSql.previousLocations(), Map.of("wagons", wagons))) {
            previous.put(r.getLong("wagon"), r);
        }
        OffsetDateTime res = trip == null ? now : earlier(now, trip.getDateTimeTZ("beg"));
        if (candidateDt(query) != null) {
            res = earlier(res, candidateDt(query));
        }
        for (long wagon : wagons) {
            res = earlier(res, start(current.get(wagon), previous.get(wagon),
                    factChanges.getOrDefault(wagon, List.of()), factTransfers.getOrDefault(wagon, List.of()), now));
        }
        if (trip == null) {
            // история назад - не дальше суток от настоящего момента или времени операции (что раньше)
            OffsetDateTime anchor = candidateDt(query) != null ? earlier(now, candidateDt(query)) : now;
            res = later(res, anchor.minus(HISTORY));
        }
        return res;
    }

    /**
     * Начало периода одного вагона: самое раннее из текущего расположения, последней фактической прицепки и
     * последней фактической передачи; если вагон отцеплен от рейса - ещё и начало этого рейса. Вагон, который просто
     * стоит на станции (рейс закончился прибытием), рейс не захватывает.
     */
    private static OffsetDateTime start(DbRec current, DbRec previous, List<DbRec> changes, List<DbRec> transfers,
                                        OffsetDateTime now) {
        OffsetDateTime res = current == null ? now : current.getDateTimeTZ("dbeg");
        OffsetDateTime attach = null;
        for (DbRec change : changes) {
            if (change.getInt("change_type") == TripRouteWagonChangeType.ATTACH) {
                attach = later(attach == null ? change.getDateTimeTZ("dt") : attach, change.getDateTimeTZ("dt"));
            }
        }
        if (attach != null) {
            res = earlier(res, attach);
        }
        OffsetDateTime received = null;
        for (DbRec transfer : transfers) {
            OffsetDateTime dt = time(transfer, "received_dt");
            if (dt != null) {
                received = received == null ? dt : later(received, dt);
            }
        }
        if (received != null) {
            res = earlier(res, received);
        }
        if (current != null && previous != null && UtCnv.toLong(previous.getLong("location_type")) == LocationType.TRIP
                && UtCnv.toLong(current.getLong("location_type")) != LocationType.TRIP
                && changes.stream().anyMatch(c -> c.getInt("change_type") == TripRouteWagonChangeType.DETACH
                && c.getDateTimeTZ("dt").isEqual(current.getDateTimeTZ("dbeg")))) {
            res = earlier(res, previous.getDateTimeTZ("dbeg"));
        }
        return res;
    }

    /** Маршрут рейса окна участком «в рейсе» от отправления до прибытия (фактических или плановых); нет - null. */
    private TimelineSegment shownRoute(Long tripRoute) throws Exception {
        if (tripRoute == null) {
            return null;
        }
        List<DbRec> recs = db.loadSql(WagonTimelineSql.tripRoutes(), Map.of("tripRoutes", List.of(tripRoute)));
        if (recs.isEmpty()) {
            return null;
        }
        DbRec r = recs.get(0);
        TimelineSegment s = segment(Map.of(tripRoute, r), r.getDateTimeTZ("beg"), r.getDateTimeTZ("fin"),
                LocationType.TRIP, tripRoute, false, null);
        s.setInTrain(true);
        return s;
    }

    private static OffsetDateTime earlier(OffsetDateTime a, OffsetDateTime b) {
        return b != null && b.isBefore(a) ? b : a;
    }

    private static OffsetDateTime later(OffsetDateTime a, OffsetDateTime b) {
        return b != null && b.isAfter(a) ? b : a;
    }

    /**
     * Маршруты рейса вагонов и маршруты рейса журнала расположения: id маршрута рейса - запись с началом, концом и
     * станциями.
     */
    private Map<Long, DbRec> trips(WagonModel data, Map<Long, List<DbRec>> locations) throws Exception {
        Map<Long, DbRec> res = new HashMap<>();
        data.routes.values().stream().filter(WagonModel.Route::active).forEach(r -> res.put(r.id, r.rec));
        List<Long> missing = locations.values().stream().flatMap(List::stream)
                .map(r -> r.getLong("trip_route")).filter(Objects::nonNull).filter(id -> !res.containsKey(id))
                .distinct().toList();
        if (!missing.isEmpty()) {
            for (DbRec r : db.loadSql(WagonTimelineSql.tripRoutes(), Map.of("tripRoutes", missing))) {
                res.put(r.getLong("id"), r);
            }
        }
        return res;
    }

    // --- планы и факты

    /**
     * Записанные планы вагона и передача, которая ожидает приёма.
     *
     * @param marks    планы отцепки и прицепки (trip_route_wagon_change.id), которые окно отметит выполненными;
     *                 прицепка пропускается: её показывает операция окна в своё время
     * @param replaced планы передачи (transfer_wagon.id), вместо которых показывается операция окна: пропускаются
     */
    private static List<Plan> plans(WagonModel data, long wagon, Set<Long> marks, Set<Long> replaced) {
        List<Plan> res = new ArrayList<>();
        WagonModel.Wagon w = data.wagon(wagon);
        if (w == null) {
            return res;
        }
        // передача по акту, который ожидает приёма: расположение она сменит при приёме; план, который она отработает,
        // отдельно не показывается
        for (WagonModel.Event e : w.pendingTransfers()) {
            res.add(new Plan(e.cause(), e.dt(), null, e.from().locationType(), WagonModel.placeId(e.from()),
                    e.to().locationType(), WagonModel.placeId(e.to()), false, false, true));
        }
        for (WagonModel.Event e : w.plans) {
            if (e.is(WagonLocationCause.TRANSFER)) {
                if (replaced.contains(e.id()) || w.handedOver(e)) {
                    continue;
                }
                res.add(new Plan(e.cause(), e.dt(), null, e.from().locationType(), WagonModel.placeId(e.from()),
                        e.to().locationType(), WagonModel.placeId(e.to()), false, false, false));
            } else if (e.tripRoute() != null && !(e.is(WagonLocationCause.ATTACH) && marks.contains(e.id()))) {
                res.add(new Plan(e.cause(), e.dt(), e.tripRoute(), LocationType.STATION, e.station(),
                        LocationType.STATION, e.station(), false,
                        e.is(WagonLocationCause.DETACH) && marks.contains(e.id()), false));
            }
        }
        res.sort(Comparator.comparing(Plan::dt).thenComparingInt(Plan::rank));
        return res;
    }

    /** Неотмеченные маршруты рейса, которыми по ожидаемому составу едет вагон, по отправлению. */
    private static List<DbRec> plannedRoutes(WagonModel data, long wagon) {
        WagonModel.Wagon w = data.wagon(wagon);
        return w == null ? List.of() : data.plannedRoutes(w).stream().map(r -> r.rec).toList();
    }

    /** План операции окна; null - операции нет или она задана не полностью. */
    private static Plan candidate(Candidate c) {
        if (c == null || c.cause() == null || c.dt() == null) {
            return null;
        }
        // отметка записанного плана отцепки - своей операции нет: событие плана помечается (marks)
        if (c.markPlan() != null && c.cause() != WagonLocationCause.ATTACH) {
            return null;
        }
        if (c.cause() == WagonLocationCause.TRANSFER) {
            TransferPlace from = new TransferPlace(c.fromStation(), c.fromDepot(), c.fromYard());
            TransferPlace to = new TransferPlace(c.toStation(), c.toDepot(), c.toYard());
            if (from.filled() > 1 || to.filled() > 1) {
                return null;
            }
            // место «откуда» или «куда» ещё не выбрано: передача без места, она ни одну полосу не продолжает
            long fromType = from.filled() == 1 ? from.locationType() : LocationType.STATION;
            long toType = to.filled() == 1 ? to.locationType() : LocationType.STATION;
            return new Plan(c.cause(), c.dt(), null, fromType, from.filled() == 1 ? WagonModel.placeId(from) : null,
                    toType, to.filled() == 1 ? WagonModel.placeId(to) : null, true, false, false);
        }
        boolean attach = c.cause() == WagonLocationCause.ATTACH;
        boolean detach = c.cause() == WagonLocationCause.DETACH;
        if ((!attach && !detach) || c.tripRoute() == null || (attach && c.station() == null)) {
            return null;
        }
        return new Plan(c.cause(), c.dt(), c.tripRoute(), LocationType.STATION, c.station(), LocationType.STATION,
                c.station(), true, c.markPlan() != null, false);
    }

    /**
     * Выполненные прицепки, отцепки и передачи вагона по времени. Передача без времени приёма не состоялась. Операции
     * вне рейса (отцепка от поезда, расформирование) расположение не меняют и событиями не показываются.
     */
    private static List<TimelineEvent> events(List<DbRec> changes, List<DbRec> transfers) {
        List<TimelineEvent> res = new ArrayList<>();
        for (DbRec r : changes) {
            int type = r.getInt("change_type");
            if (r.get("trip_route") == null || type == TripRouteWagonChangeType.SEQ_NUM) {
                continue;
            }
            boolean attach = type == TripRouteWagonChangeType.ATTACH;
            res.add(event(attach ? WagonLocationCause.ATTACH : WagonLocationCause.DETACH, r.getDateTimeTZ("dt"), true,
                    r.getLong("trip_route"), LocationType.STATION, r.getLong("place_station")));
        }
        List<DbRec> byTime = new ArrayList<>(transfers);
        byTime.sort(Comparator.comparing((DbRec r) -> r.getLong("id")));
        for (DbRec r : byTime) {
            if (time(r, "received_dt") == null) {
                continue;
            }
            TransferPlace to = new TransferPlace(r.getLong("to_station"), r.getLong("to_depot"),
                    r.getLong("to_yard"));
            TransferPlace from = new TransferPlace(r.getLong("from_station"), r.getLong("from_depot"),
                    r.getLong("from_yard"));
            TimelineEvent e = event(WagonLocationCause.TRANSFER, time(r, "received_dt"), true, null,
                    to.locationType(), WagonModel.placeId(to));
            e.setFromLocationType(from.locationType());
            e.setFromPlace(WagonModel.placeId(from));
            res.add(e);
        }
        // одно время: формирующие операции раньше целевой - отцепка, передача, прицепка; внутри вида - по записи (id)
        res.sort(Comparator.comparing(TimelineEvent::getDt).thenComparingInt(WagonTimelineService::rank));
        return res;
    }

    /** Порядок событий одного времени: отцепка, передача, прицепка. */
    private static int rank(TimelineEvent e) {
        return e.getCause() == WagonLocationCause.DETACH ? 0 : e.getCause() == WagonLocationCause.TRANSFER ? 1 : 2;
    }

    private static TimelineEvent event(int cause, OffsetDateTime dt, boolean fact, Long tripRoute, long type,
                                       Long place) {
        TimelineEvent e = new TimelineEvent();
        e.setCause(cause);
        e.setDt(dt);
        e.setFact(fact);
        e.setTripRoute(tripRoute == null ? null : new TripRouteRef(tripRoute));
        e.setLocationType(type);
        e.setPlace(place);
        return e;
    }

    // --- полосы

    /**
     * Полосы вагона. Основное правило: факты и планы, которые по времени складываются в непрерывную цепочку по
     * расположению, идут одной полосой, остальные - отдельными ветками. Первая полоса - от фактов.
     */
    private List<Lane> lanes(WagonModel data, Map<Long, DbRec> trips, long wagon, List<DbRec> locations,
                             List<TimelineEvent> facts, List<DbRec> factRoutes, List<DbRec> factTrains,
                             List<Plan> plans) {
        Lane first = new Lane();
        for (DbRec r : locations) {
            first.segments.add(segment(trips, r.getDateTimeTZ("dbeg"), time(r, "dend"),
                    r.getLong("location_type"), r.getLong("place"), true, null));
        }
        for (TimelineEvent e : facts) {
            insertFact(first, e);
        }
        for (TimelineSegment s : first.segments) {
            s.setInTrain(inTrain(factTrains, s.getDbeg()));
        }
        if (first.last() != null) {
            // маршруты рейса по плану, в том числе просроченные, - после начала последнего участка факта
            first.cursor = first.last().getDbeg();
            // маршрут рейса, к которому вагон прицеплен по факту: последний участок факта - рейс - это он; иначе
            // открытое участие в составе по факту (вагон в поезде после прибытия, до отцепки)
            TimelineSegment lastFact = first.last();
            first.tripRoute = lastFact.getLocationType() == LocationType.TRIP && lastFact.getPlace() != null
                    ? lastFact.getPlace()
                    : data.wagon(wagon) == null ? null : data.factStays(data.wagon(wagon)).stream()
                            .map(stay -> stay.route.id).findFirst().orElse(null);
        }
        List<Lane> lanes = new ArrayList<>(List.of(first));
        // планы и неотмеченные рейсы - по времени; при равном времени план раньше рейса
        List<DbRec> planned = plannedRoutes(data, wagon);
        int p = 0;
        int t = 0;
        while (p < plans.size() || t < planned.size()) {
            if (t >= planned.size()
                    || p < plans.size() && !plans.get(p).dt().isAfter(planned.get(t).getDateTimeTZ("beg"))) {
                Plan plan = plans.get(p++);
                if (plan.candidate()) {
                    // операция окна - так, как её задумал пользователь: продолжает цепочку факта или свою ветку
                    // операций окна; чужие ветки планов (другие рейсы) она не продолжает. Кроме отцепки: она обрывает
                    // рейс в той полосе, где вагон в этом рейсе, и следующие операции окна идут в эту же полосу
                    boolean detach = plan.cause() == WagonLocationCause.DETACH;
                    Lane lane = lanes.stream().filter(l -> l == first || l.window || detach)
                            .filter(l -> accept(data, trips, l, plan)).findFirst().orElse(null);
                    if (lane == null) {
                        lane = newLane(trips, plan);
                        lanes.add(lane);
                    }
                    lane.window = true;
                } else if (lanes.stream().noneMatch(lane -> accept(data, trips, lane, plan))
                        && !insertEarlier(trips, first, factRoutes, plan)) {
                    lanes.add(newLane(trips, plan));
                }
            } else {
                DbRec trip = planned.get(t++);
                if (!shown(lanes, trip.getLong("id"))
                        && lanes.stream().noneMatch(lane -> continueTrip(trips, lane, trip))
                        && !insertEarlier(trips, first, factRoutes, trip)) {
                    lanes.add(newLane(trips, trip));
                }
            }
        }
        for (Lane lane : lanes) {
            if (lane.last() != null) {
                advance(trips, lane, null);
            }
        }
        return lanes.stream().filter(l -> !l.segments.isEmpty()).toList();
    }

    private static boolean shown(List<Lane> lanes, long trip) {
        return lanes.stream().flatMap(l -> l.segments.stream())
                .anyMatch(s -> s.getTripRoute() != null && s.getTripRoute().getId() == trip);
    }

    /** Продолжить полосу маршрутом рейса, если вагон к отправлению прицеплен к нему. */
    private static boolean continueTrip(Map<Long, DbRec> trips, Lane lane, DbRec trip) {
        if (lane.last() == null) {
            return false;
        }
        advance(trips, lane, trip.getDateTimeTZ("beg"));
        if (!canDepart(lane, trip)) {
            return false;
        }
        openTrip(lane, trips, trip);
        return true;
    }

    /**
     * Маршрут рейса продолжает полосу: вагон прицеплен к нему, маршрут рейса ещё не учтён (прибывает позже учтённого
     * времени), а вагон не в пути.
     */
    private static boolean canDepart(Lane lane, DbRec trip) {
        return lane.tripRoute != null && lane.tripRoute.equals(trip.getLong("id"))
                && lane.last().getLocationType() != LocationType.TRIP
                && (lane.cursor == null || trip.getDateTimeTZ("fin").isAfter(lane.cursor));
    }

    private static void openTrip(Lane lane, Map<Long, DbRec> trips, DbRec trip) {
        OffsetDateTime beg = trip.getDateTimeTZ("beg");
        OffsetDateTime start = lane.cursor != null && lane.cursor.isAfter(beg) ? lane.cursor : beg;
        open(lane, trips, start, LocationType.TRIP, trip.getLong("id"), null);
        lane.last().setInTrain(true);
        lane.cursor = start;
    }

    /** Начать ветку рейсом, который не продолжает ни одну из полос. */
    private static Lane newLane(Map<Long, DbRec> trips, DbRec trip) {
        Lane lane = new Lane();
        lane.segments.add(segment(trips, trip.getDateTimeTZ("beg"), null, LocationType.TRIP, trip.getLong("id"),
                false, null));
        lane.tripRoute = trip.getLong("id");
        lane.last().setInTrain(true);
        lane.cursor = trip.getDateTimeTZ("beg");
        return lane;
    }

    /**
     * Вставить среди участков факта план со временем раньше последнего из них: вагон к этому времени в нужном
     * расположении и состоянии, а следующий участок факта - в расположении после плана.
     */
    private static boolean insertEarlier(Map<Long, DbRec> trips, Lane lane, List<DbRec> factRoutes, Plan plan) {
        int i = coverIndex(lane, plan.dt());
        if (plan.candidate() || i < 0 || i + 1 >= lane.segments.size()) {
            return false;
        }
        TimelineSegment cover = lane.segments.get(i);
        Long route = factRoute(factRoutes, plan.dt());
        boolean detach = plan.cause() == WagonLocationCause.DETACH;
        if (cover.getLocationType() == LocationType.TRIP
                || (detach ? !Objects.equals(route, plan.tripRoute()) : route != null)
                || (plan.fromPlace() != null && !isAt(cover, plan.fromType(), plan.fromPlace()))
                || !isAt(lane.segments.get(i + 1), plan.toType(), plan.toPlace())) {
            return false;
        }
        if (cover.getDbeg().isEqual(plan.dt())) {
            cover.addEvent(planEvent(plan));
            return true;
        }
        TimelineSegment tail = copy(cover, plan.dt(), planEvent(plan));
        tail.setDend(cover.getDend());
        tail.setInTrain(plan.cause() == WagonLocationCause.ATTACH);
        cover.setDend(plan.dt());
        lane.segments.add(i + 1, tail);
        return true;
    }

    /**
     * То же для неотмеченного маршрута рейса: во время маршрута рейса нет участков факта, вагон к отправлению на станции
     * отправления прицеплен к маршруту рейса, а следующий участок факта - на станции прибытия.
     */
    private static boolean insertEarlier(Map<Long, DbRec> trips, Lane lane, List<DbRec> factRoutes, DbRec trip) {
        OffsetDateTime beg = trip.getDateTimeTZ("beg");
        OffsetDateTime fin = trip.getDateTimeTZ("fin");
        int i = coverIndex(lane, beg);
        if (i < 0 || i + 1 >= lane.segments.size()) {
            return false;
        }
        TimelineSegment cover = lane.segments.get(i);
        TimelineSegment next = lane.segments.get(i + 1);
        if (!Objects.equals(factRoute(factRoutes, beg), trip.getLong("id"))
                || cover.getLocationType() != LocationType.STATION
                || !Objects.equals(cover.getPlace(), trip.getLong("departure_station"))
                || next.getDbeg().isBefore(fin)
                || !isAt(next, LocationType.STATION, trip.getLong("arrival_station"))) {
            return false;
        }
        TimelineSegment way = segment(trips, beg, next.getDbeg(), LocationType.TRIP, trip.getLong("id"), false, null);
        way.setInTrain(true);
        cover.setDend(beg);
        lane.segments.add(i + 1, way);
        if (next.getDbeg().isAfter(fin)) {
            way.setDend(fin);
            TimelineSegment arrived = segment(trips, fin, next.getDbeg(), LocationType.STATION,
                    trip.getLong("arrival_station"), false, null);
            arrived.setInTrain(true);
            lane.segments.add(i + 2, arrived);
        }
        // участок нулевой длины убирается, его событие остаётся
        if (cover.getDbeg().isEqual(beg)) {
            way.setEvents(cover.getEvents());
            lane.segments.remove(i);
        }
        return true;
    }

    /** Номер участка полосы, который начался не позже time; -1 - такого нет. */
    private static int coverIndex(Lane lane, OffsetDateTime time) {
        int res = -1;
        while (res + 1 < lane.segments.size() && !lane.segments.get(res + 1).getDbeg().isAfter(time)) {
            res++;
        }
        return res;
    }

    /** Маршрут рейса, к которому вагон прицеплен по факту в момент time; null - не прицеплен. */
    private static Long factRoute(List<DbRec> factRoutes, OffsetDateTime time) {
        for (DbRec r : factRoutes) {
            OffsetDateTime end = time(r, "dend");
            if (!r.getDateTimeTZ("dbeg").isAfter(time) && (end == null || end.isAfter(time))) {
                return r.getLong("trip_route");
            }
        }
        return null;
    }

    /** Вагон по факту в составе поезда в момент time: запись состава началась не позже и не кончилась. */
    private static boolean inTrain(List<DbRec> factTrains, OffsetDateTime time) {
        for (DbRec r : factTrains) {
            OffsetDateTime end = time(r, "dend");
            if (!r.getDateTimeTZ("dbeg").isAfter(time) && (end == null || end.isAfter(time))) {
                return true;
            }
        }
        return false;
    }

    private static TimelineSegment segment(Map<Long, DbRec> trips, OffsetDateTime dbeg, OffsetDateTime dend,
                                           long type, Long place, boolean fact, TimelineEvent event) {
        TimelineSegment s = new TimelineSegment();
        s.setDbeg(dbeg);
        s.setDend(dend);
        s.setLocationType(type);
        s.setPlace(place);
        s.setFact(fact);
        s.setEvent(event);
        if (type == LocationType.TRIP && place != null) {
            s.setTripRoute(new TripRouteRef(place));
            DbRec trip = trips.get(place);
            if (trip != null) {
                s.setDepartureStation(trip.getLong("departure_station"));
                s.setArrivalStation(trip.getLong("arrival_station"));
                // рейс отправлен фактом (в пути или выполнен) - участок рейса фактом, даже если вагон в нём по плану:
                // план вагона задним числом - к рейсу, который уже идёт
                if (UtCnv.toLong(trip.get("trip_status_type")) != TripStatus.PLANNED) {
                    s.setFact(true);
                }
            }
        }
        return s;
    }

    /** Выполненное событие делит участок факта на два или открывает свой участок. */
    private static void insertFact(Lane lane, TimelineEvent e) {
        for (int i = 0; i < lane.segments.size(); i++) {
            TimelineSegment s = lane.segments.get(i);
            // события одного времени - все, по порядку
            if (s.getDbeg().isEqual(e.getDt())) {
                s.addEvent(e);
                return;
            }
            if (s.getDbeg().isBefore(e.getDt()) && (s.getDend() == null || e.getDt().isBefore(s.getDend()))) {
                TimelineSegment tail = copy(s, e.getDt(), e);
                tail.setDend(s.getDend());
                s.setDend(e.getDt());
                lane.segments.add(i + 1, tail);
                return;
            }
        }
    }

    private static TimelineSegment copy(TimelineSegment s, OffsetDateTime dbeg, TimelineEvent event) {
        TimelineSegment res = new TimelineSegment();
        res.setDbeg(dbeg);
        res.setLocationType(s.getLocationType());
        res.setPlace(s.getPlace());
        res.setTripRoute(s.getTripRoute() == null ? null : new TripRouteRef(s.getTripRoute().getId()));
        res.setDepartureStation(s.getDepartureStation());
        res.setArrivalStation(s.getArrivalStation());
        res.setFact(s.isFact());
        res.setInTrain(s.isInTrain());
        res.setEvent(event);
        return res;
    }

    /** Новый участок полосы с момента dbeg: предыдущий кончается в это время. */
    private static void open(Lane lane, Map<Long, DbRec> trips, OffsetDateTime dbeg, long type, Long place,
                             TimelineEvent event) {
        TimelineSegment prev = lane.last();
        List<TimelineEvent> carried = new ArrayList<>();
        if (prev != null) {
            if (prev.getDbeg().isEqual(dbeg)) {
                // участок нулевой длины убирается, его события остаются - раньше нового
                lane.segments.remove(prev);
                carried.addAll(prev.getEvents());
            } else {
                prev.setDend(dbeg);
            }
        }
        if (event != null) {
            carried.add(event);
        }
        TimelineSegment s = segment(trips, dbeg, null, type, place, false, null);
        s.setEvents(carried);
        lane.segments.add(s);
    }

    /** То же расположение, что у последнего участка. */
    private static void split(Lane lane, Map<Long, DbRec> trips, OffsetDateTime dbeg, TimelineEvent event) {
        TimelineSegment prev = lane.last();
        open(lane, trips, dbeg, prev.getLocationType(), prev.getPlace(), event);
    }

    private static TimelineEvent planEvent(Plan plan) {
        TimelineEvent e = event(plan.cause(), plan.dt(), false, plan.tripRoute(), plan.toType(), plan.toPlace());
        if (plan.cause() == WagonLocationCause.TRANSFER && plan.fromPlace() != null) {
            e.setFromLocationType(plan.fromType());
            e.setFromPlace(plan.fromPlace());
        }
        // отмеченный план - уже записанный: показывается планом, а не новой операцией окна
        e.setCandidate(plan.candidate() && !plan.marked());
        e.setMarked(plan.marked());
        e.setPending(plan.pending());
        return e;
    }

    /**
     * После прицепки окна к маршруту рейса, который к её времени уже отправился, вагон сразу в рейсе: схема показывает
     * намерение пользователя. Рейс к этому времени уже прибыл - участок рейса без конца (выполнимость - дело проверок).
     * Прицепка до отправления - вагон ждёт отправления на станции, рейс откроет advance.
     */
    private static void rideAfterAttach(Map<Long, DbRec> trips, Lane lane, Plan plan) {
        DbRec trip = trips.get(plan.tripRoute());
        if (trip == null || trip.getDateTimeTZ("beg").isAfter(plan.dt())) {
            return;
        }
        open(lane, trips, plan.dt(), LocationType.TRIP, plan.tripRoute(), null);
        lane.last().setInTrain(true);
        if (!trip.getDateTimeTZ("fin").isAfter(plan.dt())) {
            lane.held = lane.last();
            lane.tripRoute = null;
        }
    }

    /** Начать полосу с плана, который не продолжает ни одну из полос. */
    private static Lane newLane(Map<Long, DbRec> trips, Plan plan) {
        Lane lane = new Lane();
        lane.segments.add(segment(trips, plan.dt(), null, plan.toType(), plan.toPlace(), false, planEvent(plan)));
        lane.tripRoute = plan.cause() == WagonLocationCause.ATTACH ? plan.tripRoute() : null;
        lane.last().setInTrain(lane.tripRoute != null);
        lane.cursor = plan.dt();
        return lane;
    }

    /**
     * Продолжить полосу планом, если вагон к этому времени в нужном месте и состоянии: прицепка - вагон на станции
     * прицепки и не прицеплен к маршруту рейса; отцепка - вагон прицеплен к этому маршруту рейса (на остановке станции
     * отцепки или в пути); передача - вагон не прицеплен к маршруту рейса и в расположении «откуда». События идут по
     * времени: раньше последнего участка план не продолжает.
     */
    private boolean accept(WagonModel data, Map<Long, DbRec> trips, Lane lane, Plan plan) {
        if (lane.last() == null) {
            return false;
        }
        // операция окна без места - всегда конфликт, в отдельной полосе
        if (plan.candidate() && plan.cause() == WagonLocationCause.TRANSFER
                && (plan.fromPlace() == null || plan.toPlace() == null)) {
            return false;
        }
        advance(trips, lane, plan.dt());
        TimelineSegment last = lane.last();
        if (plan.dt().isBefore(last.getDbeg())) {
            return false;
        }
        boolean inTrip = last.getLocationType() == LocationType.TRIP;
        switch (plan.cause()) {
            case WagonLocationCause.ATTACH -> {
                if (lane.tripRoute != null || inTrip || !isAt(last, plan.fromType(), plan.fromPlace())) {
                    return false;
                }
                split(lane, trips, plan.dt(), planEvent(plan));
                lane.tripRoute = plan.tripRoute();
                lane.last().setInTrain(true);
                lane.cursor = plan.dt();
                if (plan.candidate()) {
                    rideAfterAttach(trips, lane, plan);
                }
            }
            case WagonLocationCause.DETACH -> {
                if (!Objects.equals(lane.tripRoute, plan.tripRoute())) {
                    return false;
                }
                // станция отцепки не задана: вагон отцепляется там, где он сейчас
                boolean anyStation = plan.fromPlace() == null;
                if (inTrip) {
                    open(lane, trips, plan.dt(), plan.toType(), plan.toPlace(), planEvent(plan));
                } else if (anyStation || isAt(last, plan.fromType(), plan.fromPlace())) {
                    split(lane, trips, plan.dt(), planEvent(plan));
                } else {
                    return false;
                }
                lane.tripRoute = null;
                lane.last().setInTrain(false);
                lane.cursor = plan.dt();
            }
            default -> {
                if (lane.tripRoute != null || inTrip || !fromMatches(data, last, plan)) {
                    return false;
                }
                open(lane, trips, plan.dt(), plan.toType(), plan.toPlace(), planEvent(plan));
                lane.cursor = plan.dt();
            }
        }
        return true;
    }

    /**
     * Вагон в расположении «откуда» передачи. Передача окна продолжает цепочку от гипотетически исполненных планов:
     * ей достаточно, чтобы вагон был на том же участке, что и «откуда».
     */
    private static boolean fromMatches(WagonModel data, TimelineSegment last, Plan plan) {
        if (isAt(last, plan.fromType(), plan.fromPlace())) {
            return true;
        }
        if (!plan.candidate() || plan.fromPlace() == null || last.getPlace() == null) {
            return false;
        }
        Long wanted = data.section(plan.fromType(), plan.fromPlace());
        return wanted != null && wanted.equals(data.section(last.getLocationType(), last.getPlace()));
    }

    private static boolean isAt(TimelineSegment s, long type, Long place) {
        return s.getLocationType() == type && Objects.equals(s.getPlace(), place);
    }

    /**
     * Маршрут рейса, к которому прицеплен вагон, до времени until (null - весь): вагон выходит в рейс на отправлении и
     * приходит на станцию прибытия по прибытии; после прибытия вагон остаётся в поезде, но не прицеплен к маршруту рейса.
     */
    private static void advance(Map<Long, DbRec> trips, Lane lane, OffsetDateTime until) {
        while (true) {
            TimelineSegment last = lane.last();
            if (last == lane.held) {
                return;
            }
            if (last.getLocationType() == LocationType.TRIP) {
                DbRec trip = last.getPlace() == null ? null : trips.get(last.getPlace());
                if (trip == null) {
                    return;
                }
                OffsetDateTime fin = trip.getDateTimeTZ("fin");
                if (until != null && fin.isAfter(until)) {
                    return;
                }
                open(lane, trips, fin.isAfter(last.getDbeg()) ? fin : last.getDbeg(), LocationType.STATION,
                        trip.getLong("arrival_station"), null);
                lane.last().setInTrain(true);
                lane.tripRoute = null;
                lane.cursor = fin;
                continue;
            }
            if (lane.tripRoute == null) {
                return;
            }
            DbRec next = trips.get(lane.tripRoute);
            if (next == null || !canDepart(lane, next)
                    || (until != null && !next.getDateTimeTZ("beg").isBefore(until))) {
                return;
            }
            openTrip(lane, trips, next);
        }
    }

    // --- период

    /**
     * Оставить участки полосы, которые попадают в период. Начало и событие участка, начавшегося раньше периода, не
     * меняются: даты на таймлайне настоящие. Участок, не успевший кончиться к концу периода, - без конца.
     */
    private static TimelineLane clip(TimelineLane lane, OffsetDateTime from, OffsetDateTime to) {
        List<TimelineSegment> res = new ArrayList<>();
        for (TimelineSegment s : lane.getSegments()) {
            if ((s.getDend() != null && !s.getDend().isAfter(from)) || s.getDbeg().isAfter(to)) {
                continue;
            }
            if (s.getDend() != null && s.getDend().isAfter(to)) {
                s.setDend(null);
            }
            res.add(s);
        }
        lane.setSegments(res);
        return lane;
    }

    /** Время поля записи; пустое поле - null. */
    private static OffsetDateTime time(DbRec rec, String field) {
        return rec.get(field) == null ? null : rec.getDateTimeTZ(field);
    }
}
