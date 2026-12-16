package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kiscore.utils.UtCnv;
import kz.kis.kiscore.utils.UtDb;
import kz.kis.kisdbtools.ref.RefResolver;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.constants.TrainWagonChangeType;
import kz.zhsr.app.constants.TransferKind;
import kz.zhsr.app.constants.WagonLocationCause;
import kz.zhsr.app.dto.ref.TrainRef;
import kz.zhsr.app.dto.ref.TripRef;
import kz.zhsr.app.dto.ref.WagonRef;
import kz.zhsr.app.dto.timeline.TimelineEvent;
import kz.zhsr.app.dto.timeline.TimelineLane;
import kz.zhsr.app.dto.timeline.TimelineSegment;
import kz.zhsr.app.dto.timeline.TimelineWagon;
import kz.zhsr.app.dto.timeline.WagonTimeline;
import kz.zhsr.app.dto.wagon.TransferPlace;
import kz.zhsr.core.constants.LocationType;
import kz.zhsr.core.constants.TrainWagonKind;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Таймлайн вагонов: события (прицепка, отцепка, передача) и расположения (в рейсе, на станции, в депо, в парке отстоя).
 * <p>
 * Первая полоса вагона - факт (журнал расположения и выполненные события), продолженный планами. Невыполненные планы
 * по времени продолжают полосу, если события можно выстроить без противоречий: прицепить можно вагон, который стоит на
 * станции прицепки и не в поезде; отцепить - вагон, который в этом поезде; передать - вагон не в поезде и в
 * расположении «откуда». Расположение к моменту события считается по порядку событий, как в {@link WagonProblems}:
 * рейсы поезда, в котором едет вагон, отправляют его в рейс и приводят на станцию прибытия. Событие, которое нельзя
 * продолжить ни от одной полосы, начинает новую полосу.
 */
@Service
public class WagonTimelineService {

    /** На сколько раньше первого невыполненного плана начинается период расписания без рейса. */
    private static final Duration SCHEDULE_BEFORE = Duration.ofDays(2);

    /**
     * Что показать.
     *
     * @param wagons вагоны; пусто - вагоны рейса или поезда
     * @param train  поезд: его вагоны сейчас; null - не задан
     * @param trip   рейс: вагоны, которые так или иначе будут в нём; null - не задан
     * @param from   начало периода; null - по правилу
     * @param to     конец периода; null - по правилу
     * @param candidate операция, которую готовит окно: её план добавляется каждому вагону и раскладывается по полосам
     *                  так же, как записанные планы; null - нет
     */
    public record Query(List<Long> wagons,
                        Long train,
                        Long trip,
                        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
                        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
                        Candidate candidate) {
    }

    /**
     * Операция окна: прицепка, отцепка или передача.
     *
     * @param cause   WagonLocationCause.ATTACH, DETACH или TRANSFER
     * @param dt      время операции
     * @param train   поезд прицепки или отцепки
     * @param station станция прицепки или отцепки; null у отцепки - станция, на которой вагон
     * @param fromStation передача: откуда (одно из трёх полей)
     * @param toStation   передача: куда (одно из трёх полей)
     */
    public record Candidate(Integer cause,
                            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime dt,
                            Long train, Long station,
                            Long fromStation, Long fromDepot, Long fromYard,
                            Long toStation, Long toDepot, Long toYard) {
    }

    /** Невыполненный план вагона: прицепка, отцепка или передача. */
    private record Plan(int cause, OffsetDateTime dt, Long train, long fromType, Long fromPlace, long toType,
                        Long toPlace, boolean candidate) {

        /** Порядок событий одного времени: отцепка, передача, прицепка. */
        int rank() {
            return cause == WagonLocationCause.DETACH ? 0 : cause == WagonLocationCause.TRANSFER ? 1 : 2;
        }
    }

    /** Полоса в построении: участки и состояние после последнего. */
    private static final class Lane {
        final List<TimelineSegment> segments = new ArrayList<>();
        /** поезд, в котором вагон; null - не в поезде */
        Long train;
        /** время, раньше которого рейсы поезда уже учтены */
        OffsetDateTime cursor;

        TimelineSegment last() {
            return segments.isEmpty() ? null : segments.get(segments.size() - 1);
        }
    }

    private final Db db;
    private final CurrentUserService currentUserService;
    private final RefResolver refResolver;
    private final WagonProblems wagonProblems;
    private final TrainJournalStore journalStore;

    public WagonTimelineService(Db db, CurrentUserService currentUserService, RefResolver refResolver,
                                WagonProblems wagonProblems, TrainJournalStore journalStore) {
        this.db = db;
        this.currentUserService = currentUserService;
        this.refResolver = refResolver;
        this.wagonProblems = wagonProblems;
        this.journalStore = journalStore;
    }

    /**
     * Таймлайн вагонов (GET /wagon-timeline).
     * <p>
     * Период по умолчанию. Вагоны выбраны или рейс задан: начало - самое раннее из последней фактической прицепки,
     * последней фактической передачи и текущего расположения (у вагона, отцепленного от рейса, - и начала этого
     * рейса), у вагонов рейса - и начало рейса; конец - самое позднее из событий и рейсов планов, настоящего момента
     * и конца рейса. Только поезд: начало - на два дня раньше первого невыполненного плана вагонов (или настоящего
     * момента); конец - как выше.
     */
    public WagonTimeline timeline(Query query) throws Exception {
        currentUserService.get();
        OffsetDateTime now = OffsetDateTime.now();
        DbRec trip = query.trip() == null ? null : trip(query.trip());
        List<Long> wagons = wagonIds(query, trip);
        WagonTimeline res = new WagonTimeline();
        res.setNow(now);
        if (wagons.isEmpty()) {
            res.setFrom(query.from() != null ? query.from() : now);
            res.setTo(query.to() != null ? query.to() : now);
            return res;
        }

        WagonProblems.Data data = wagonProblems.load(wagons, null);
        Map<Long, List<Plan>> plans = new HashMap<>();
        for (long wagon : wagons) {
            List<Plan> list = plans(data, wagon);
            Plan candidate = candidate(query.candidate());
            if (candidate != null) {
                // операция окна - после всех записанных планов: она не ломает их цепочку, а продолжает её, если позже
                // всех событий полосы, иначе уходит в свою полосу
                list.add(candidate);
            }
            plans.put(wagon, list);
        }
        Map<Long, List<DbRec>> factChanges = UtDb.collectGroupBy_records(journalStore.wagonChanges(
                Map.of("wagon", wagons, "kind", TrainWagonKind.FACT)), "wagon");
        Map<Long, List<DbRec>> factTransfers = UtDb.collectGroupBy_records(db.loadList("transfer_wagon",
                Map.of("wagon", wagons, "kind", TransferKind.FACT)), "wagon");

        OffsetDateTime from = query.from() != null ? query.from()
                : defaultFrom(query, trip, wagons, plans, factChanges, factTransfers, now);
        Map<Long, List<DbRec>> locations = UtDb.collectGroupBy_records(
                db.loadSql(WagonTimelineSql.locations(), Map.of("wagons", wagons, "since", from)), "wagon");
        Map<Long, DbRec> trips = trips(data, locations);

        List<TimelineWagon> list = new ArrayList<>();
        OffsetDateTime last = now;
        for (long wagon : wagons) {
            List<Lane> lanes = lanes(data, trips, wagon, locations.getOrDefault(wagon, List.of()),
                    events(factChanges.getOrDefault(wagon, List.of()), factTransfers.getOrDefault(wagon, List.of())),
                    plans.get(wagon), now);
            for (Lane lane : lanes) {
                for (TimelineSegment s : lane.segments) {
                    last = later(last, s.getDbeg());
                    last = later(last, s.getDend());
                }
            }
            TimelineWagon w = new TimelineWagon();
            w.setWagon(new WagonRef(wagon));
            w.setModelType(data.places().get(wagon) == null ? null : data.places().get(wagon).getLong("model_type"));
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
        OffsetDateTime to = query.to() != null ? query.to() : last;
        for (TimelineWagon w : list) {
            w.setLanes(w.getLanes().stream().map(l -> clip(l, from, to)).filter(l -> !l.getSegments().isEmpty())
                    .toList());
        }
        res.setFrom(from);
        res.setTo(to);
        res.setWagons(list);
        refResolver.resolve(res);
        return res;
    }

    // --- вагоны и период

    private List<Long> wagonIds(Query query, DbRec trip) throws Exception {
        if (query.wagons() != null && !query.wagons().isEmpty()) {
            return new ArrayList<>(new LinkedHashSet<>(query.wagons()));
        }
        if (trip != null) {
            if (trip.getLong("train") == null) {
                return List.of();
            }
            return db.loadSql(WagonTimelineSql.trainWagons(), Map.of("train", trip.getLong("train"),
                    "beg", trip.getDateTimeTZ("beg"), "fin", trip.getDateTimeTZ("fin"))).stream()
                    .map(r -> r.getLong("wagon")).toList();
        }
        if (query.train() != null) {
            return db.loadSql(WagonTimelineSql.currentTrainWagons(),
                    Map.of("train", query.train(), "kind", TrainWagonKind.FACT)).stream()
                    .map(r -> r.getLong("wagon")).toList();
        }
        return List.of();
    }

    private DbRec trip(long id) throws Exception {
        List<DbRec> rows = db.loadSql(WagonTimelineSql.trips(), Map.of("trips", List.of(id)));
        if (rows.isEmpty()) {
            throw ApiException.notFound("Рейс не найден");
        }
        return rows.get(0);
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
        if (query.candidate() != null) {
            res = earlier(res, query.candidate().dt());
        }
        for (long wagon : wagons) {
            res = earlier(res, start(current.get(wagon), previous.get(wagon),
                    factChanges.getOrDefault(wagon, List.of()), factTransfers.getOrDefault(wagon, List.of()), now));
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
        for (DbRec change : changes) {
            if (change.getInt("change_type") == TrainWagonChangeType.ATTACH) {
                res = earlier(res, change.getDateTimeTZ("dt"));
            }
        }
        for (DbRec transfer : transfers) {
            if (time(transfer, "received_dt") != null) {
                res = earlier(res, time(transfer, "received_dt"));
            }
        }
        if (current != null && previous != null && UtCnv.toLong(previous.getLong("location_type")) == LocationType.TRIP
                && UtCnv.toLong(current.getLong("location_type")) != LocationType.TRIP
                && changes.stream().anyMatch(c -> c.getInt("change_type") == TrainWagonChangeType.DETACH
                && c.getDateTimeTZ("dt").isEqual(current.getDateTimeTZ("dbeg")))) {
            res = earlier(res, previous.getDateTimeTZ("dbeg"));
        }
        return res;
    }

    private static OffsetDateTime earlier(OffsetDateTime a, OffsetDateTime b) {
        return b != null && b.isBefore(a) ? b : a;
    }

    private static OffsetDateTime later(OffsetDateTime a, OffsetDateTime b) {
        return b != null && b.isAfter(a) ? b : a;
    }

    /** Рейсы поездов вагонов и рейсы журнала расположения: id рейса - запись с началом, концом и станциями. */
    private Map<Long, DbRec> trips(WagonProblems.Data data, Map<Long, List<DbRec>> locations) throws Exception {
        Map<Long, DbRec> res = new HashMap<>();
        data.trips().values().stream().flatMap(List::stream).forEach(t -> res.put(t.getLong("id"), t));
        List<Long> missing = locations.values().stream().flatMap(List::stream)
                .map(r -> r.getLong("trip")).filter(Objects::nonNull).filter(id -> !res.containsKey(id))
                .distinct().toList();
        if (!missing.isEmpty()) {
            for (DbRec r : db.loadSql(WagonTimelineSql.trips(), Map.of("trips", missing))) {
                res.put(r.getLong("id"), r);
            }
        }
        return res;
    }

    // --- планы и факты

    private static List<Plan> plans(WagonProblems.Data data, long wagon) {
        List<Plan> res = new ArrayList<>();
        for (DbRec r : data.attaches().getOrDefault(wagon, List.of())) {
            res.add(new Plan(WagonLocationCause.ATTACH, r.getDateTimeTZ("dt"), r.getLong("train"),
                    LocationType.STATION, r.getLong("station"), LocationType.STATION, r.getLong("station"), false));
        }
        for (DbRec r : data.detaches().getOrDefault(wagon, List.of())) {
            res.add(new Plan(WagonLocationCause.DETACH, r.getDateTimeTZ("dt"), r.getLong("train"),
                    LocationType.STATION, r.getLong("station"), LocationType.STATION, r.getLong("station"), false));
        }
        for (DbRec r : data.transfers().getOrDefault(wagon, List.of())) {
            TransferPlace from = new TransferPlace(r.getLong("from_station"), r.getLong("from_depot"),
                    r.getLong("from_yard"));
            TransferPlace to = new TransferPlace(r.getLong("to_station"), r.getLong("to_depot"),
                    r.getLong("to_yard"));
            res.add(new Plan(WagonLocationCause.TRANSFER, r.getDateTimeTZ("dt"), null, from.locationType(),
                    WagonProblems.placeId(from), to.locationType(), WagonProblems.placeId(to), false));
        }
        res.sort(Comparator.comparing(Plan::dt).thenComparingInt(Plan::rank));
        return res;
    }

    /** План операции окна; null - операции нет или она задана не полностью. */
    private static Plan candidate(Candidate c) {
        if (c == null || c.cause() == null || c.dt() == null) {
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
            return new Plan(c.cause(), c.dt(), null, fromType, from.filled() == 1 ? WagonProblems.placeId(from) : null,
                    toType, to.filled() == 1 ? WagonProblems.placeId(to) : null, true);
        }
        boolean attach = c.cause() == WagonLocationCause.ATTACH;
        boolean detach = c.cause() == WagonLocationCause.DETACH;
        if ((!attach && !detach) || c.train() == null || (attach && c.station() == null)) {
            return null;
        }
        return new Plan(c.cause(), c.dt(), c.train(), LocationType.STATION, c.station(), LocationType.STATION,
                c.station(), true);
    }

    /** Выполненные прицепки, отцепки и передачи вагона по времени. Передача без времени приёма не состоялась. */
    private static List<TimelineEvent> events(List<DbRec> changes, List<DbRec> transfers) {
        List<TimelineEvent> res = new ArrayList<>();
        for (DbRec r : changes) {
            boolean attach = r.getInt("change_type") == TrainWagonChangeType.ATTACH;
            res.add(event(attach ? WagonLocationCause.ATTACH : WagonLocationCause.DETACH, r.getDateTimeTZ("dt"), true,
                    r.getLong("train"), LocationType.STATION, r.getLong("station")));
        }
        for (DbRec r : transfers) {
            if (time(r, "received_dt") == null) {
                continue;
            }
            TransferPlace to = new TransferPlace(r.getLong("to_station"), r.getLong("to_depot"),
                    r.getLong("to_yard"));
            res.add(event(WagonLocationCause.TRANSFER, time(r, "received_dt"), true, null,
                    to.locationType(), WagonProblems.placeId(to)));
        }
        res.sort(Comparator.comparing(TimelineEvent::getDt));
        return res;
    }

    private static TimelineEvent event(int cause, OffsetDateTime dt, boolean fact, Long train, long type, Long place) {
        TimelineEvent e = new TimelineEvent();
        e.setCause(cause);
        e.setDt(dt);
        e.setFact(fact);
        e.setTrain(train == null ? null : new TrainRef(train));
        e.setLocationType(type);
        e.setPlace(place);
        return e;
    }

    // --- полосы

    /** Полосы вагона: факт с планами, затем полосы планов, которые не продолжают предыдущие. */
    private List<Lane> lanes(WagonProblems.Data data, Map<Long, DbRec> trips, long wagon, List<DbRec> locations,
                             List<TimelineEvent> facts, List<Plan> plans,
                             OffsetDateTime now) {
        Lane first = new Lane();
        for (DbRec r : locations) {
            first.segments.add(segment(trips, r.getDateTimeTZ("dbeg"), time(r, "dend"),
                    r.getLong("location_type"), r.getLong("place"), true, null));
        }
        for (TimelineEvent e : facts) {
            insertFact(first, e);
        }
        if (first.last() != null) {
            // рейсы поезда, которые уже начались без вагона, к плану не относятся: рейсы по плану - не раньше настоящего
            first.cursor = later(first.last().getDbeg(), now);
            first.train = data.facts().getOrDefault(wagon, List.of()).stream().map(r -> r.getLong("train"))
                    .findFirst().orElse(null);
        }
        List<Lane> lanes = new ArrayList<>(List.of(first));
        for (Plan plan : plans) {
            boolean done = false;
            for (Lane lane : lanes) {
                if (accept(data, trips, lane, plan)) {
                    done = true;
                    break;
                }
            }
            if (!done) {
                lanes.add(newLane(trips, plan));
            }
        }
        for (Lane lane : lanes) {
            if (lane.last() != null) {
                advance(data, trips, lane, null);
            }
        }
        return lanes.stream().filter(l -> !l.segments.isEmpty()).toList();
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
            s.setTrip(new TripRef(place));
            DbRec trip = trips.get(place);
            if (trip != null) {
                s.setDepartureStation(trip.getLong("departure_station"));
                s.setArrivalStation(trip.getLong("arrival_station"));
            }
        }
        return s;
    }

    /** Выполненное событие делит участок факта на два или открывает свой участок. */
    private static void insertFact(Lane lane, TimelineEvent e) {
        for (int i = 0; i < lane.segments.size(); i++) {
            TimelineSegment s = lane.segments.get(i);
            if (s.getDbeg().isEqual(e.getDt())) {
                if (s.getEvent() == null) {
                    s.setEvent(e);
                }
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
        res.setTrip(s.getTrip() == null ? null : new TripRef(s.getTrip().getId()));
        res.setDepartureStation(s.getDepartureStation());
        res.setArrivalStation(s.getArrivalStation());
        res.setFact(s.isFact());
        res.setEvent(event);
        return res;
    }

    /** Новый участок полосы с момента dbeg: предыдущий кончается в это время. */
    private static void open(Lane lane, Map<Long, DbRec> trips, OffsetDateTime dbeg, long type, Long place,
                             TimelineEvent event) {
        TimelineSegment prev = lane.last();
        TimelineEvent carried = event;
        if (prev != null) {
            if (prev.getDbeg().isEqual(dbeg)) {
                // участок нулевой длины убирается, его событие остаётся
                lane.segments.remove(prev);
                carried = event != null ? event : prev.getEvent();
            } else {
                prev.setDend(dbeg);
            }
        }
        lane.segments.add(segment(trips, dbeg, null, type, place, false, carried));
    }

    /** То же расположение, что у последнего участка. */
    private static void split(Lane lane, Map<Long, DbRec> trips, OffsetDateTime dbeg, TimelineEvent event) {
        TimelineSegment prev = lane.last();
        open(lane, trips, dbeg, prev.getLocationType(), prev.getPlace(), event);
    }

    private static TimelineEvent planEvent(Plan plan) {
        TimelineEvent e = event(plan.cause(), plan.dt(), false, plan.train(), plan.toType(), plan.toPlace());
        e.setCandidate(plan.candidate());
        return e;
    }

    /** Начать полосу с плана, который не продолжает ни одну из полос. */
    private static Lane newLane(Map<Long, DbRec> trips, Plan plan) {
        Lane lane = new Lane();
        lane.segments.add(segment(trips, plan.dt(), null, plan.toType(), plan.toPlace(), false, planEvent(plan)));
        lane.train = plan.cause() == WagonLocationCause.ATTACH ? plan.train() : null;
        lane.cursor = plan.dt();
        return lane;
    }

    /**
     * Продолжить полосу планом, если вагон к этому времени в нужном месте и состоянии: прицепка - вагон на станции
     * прицепки и не в поезде; отцепка - вагон в этом поезде (на остановке станции отцепки или в пути); передача -
     * вагон не в поезде (или поезд закончил рейсы) и в расположении «откуда». События идут по времени: раньше последнего участка план не
     * продолжает.
     */
    private boolean accept(WagonProblems.Data data, Map<Long, DbRec> trips, Lane lane, Plan plan) {
        if (lane.last() == null) {
            return false;
        }
        // операция окна без места - всегда конфликт, в отдельной полосе
        if (plan.candidate() && plan.cause() == WagonLocationCause.TRANSFER
                && (plan.fromPlace() == null || plan.toPlace() == null)) {
            return false;
        }
        advance(data, trips, lane, plan.dt());
        TimelineSegment last = lane.last();
        if (plan.dt().isBefore(last.getDbeg())) {
            return false;
        }
        boolean inTrip = last.getLocationType() == LocationType.TRIP;
        switch (plan.cause()) {
            case WagonLocationCause.ATTACH -> {
                if (lane.train != null || inTrip || !isAt(last, plan.fromType(), plan.fromPlace())) {
                    return false;
                }
                split(lane, trips, plan.dt(), planEvent(plan));
                lane.train = plan.train();
                lane.cursor = plan.dt();
            }
            case WagonLocationCause.DETACH -> {
                if (!Objects.equals(lane.train, plan.train())) {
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
                lane.train = null;
                lane.cursor = plan.dt();
            }
            default -> {
                // поезд, у которого рейсов больше нет, вагон уже не держит
                if ((lane.train != null && nextTrip(data, lane) != null) || inTrip || !fromMatches(data, last, plan)) {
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
    private static boolean fromMatches(WagonProblems.Data data, TimelineSegment last, Plan plan) {
        if (isAt(last, plan.fromType(), plan.fromPlace())) {
            return true;
        }
        if (!plan.candidate() || plan.fromPlace() == null || last.getPlace() == null) {
            return false;
        }
        Long wanted = section(data, plan.fromType(), plan.fromPlace());
        return wanted != null && wanted.equals(section(data, last.getLocationType(), last.getPlace()));
    }

    /** Участок станции, депо или парка отстоя; у рейса и неизвестного места null. */
    private static Long section(WagonProblems.Data data, long type, Long place) {
        if (place == null) {
            return null;
        }
        if (type == LocationType.STATION) {
            return data.sections().get(place);
        }
        if (type == LocationType.DEPOT) {
            return data.depotSections().get(place);
        }
        return type == LocationType.YARD ? data.yardSections().get(place) : null;
    }

    private static boolean isAt(TimelineSegment s, long type, Long place) {
        return s.getLocationType() == type && Objects.equals(s.getPlace(), place);
    }

    /**
     * Рейсы поезда, в котором вагон, до времени until (null - все): вагон выходит в рейс на отправлении и приходит на
     * станцию прибытия по окончании рейса.
     */
    private static void advance(WagonProblems.Data data, Map<Long, DbRec> trips, Lane lane, OffsetDateTime until) {
        while (true) {
            TimelineSegment last = lane.last();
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
                lane.cursor = fin;
                continue;
            }
            if (lane.train == null) {
                return;
            }
            DbRec next = nextTrip(data, lane);
            if (next == null || (until != null && !next.getDateTimeTZ("beg").isBefore(until))) {
                return;
            }
            OffsetDateTime beg = next.getDateTimeTZ("beg");
            OffsetDateTime start = lane.cursor != null && lane.cursor.isAfter(beg) ? lane.cursor : beg;
            open(lane, trips, start, LocationType.TRIP, next.getLong("id"), null);
            lane.cursor = start;
        }
    }

    /** Ближайший рейс поезда вагона, который кончается после уже учтённого времени. */
    private static DbRec nextTrip(WagonProblems.Data data, Lane lane) {
        return data.trips().getOrDefault(lane.train, List.of()).stream()
                .filter(t -> lane.cursor == null || t.getDateTimeTZ("fin").isAfter(lane.cursor))
                .min(Comparator.comparing(t -> t.getDateTimeTZ("beg")))
                .orElse(null);
    }

    // --- период

    /** Оставить участки полосы внутри периода: участок, который начался раньше, начинается с from, не успевший кончиться - без конца. */
    private static TimelineLane clip(TimelineLane lane, OffsetDateTime from, OffsetDateTime to) {
        List<TimelineSegment> res = new ArrayList<>();
        for (TimelineSegment s : lane.getSegments()) {
            if ((s.getDend() != null && !s.getDend().isAfter(from)) || s.getDbeg().isAfter(to)) {
                continue;
            }
            if (s.getDbeg().isBefore(from)) {
                s.setDbeg(from);
                s.setEvent(null);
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
