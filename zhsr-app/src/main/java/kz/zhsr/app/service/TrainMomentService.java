package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.ref.RefResolver;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.constants.CategoryCode;
import kz.zhsr.app.constants.TrainWagonChangeType;
import kz.zhsr.app.constants.TrainWagonPlanStatus;
import kz.zhsr.app.constants.TransferKind;
import kz.zhsr.app.constants.TransferPlanStatus;
import kz.zhsr.app.constants.WagonResponsibleKind;
import kz.zhsr.app.constants.WagonResponsibleTripPoint;
import kz.zhsr.app.dto.ref.TripRef;
import kz.zhsr.app.dto.ref.UserRef;
import kz.zhsr.app.dto.train.TrainMoment;
import kz.zhsr.app.dto.train.TrainMomentWagon;
import kz.zhsr.app.dto.wagon.TransferPlace;
import kz.zhsr.core.constants.LocationType;
import kz.zhsr.core.constants.TrainWagonKind;
import kz.zhsr.core.constants.TripStatus;
import kz.zhsr.core.constants.WagonStatus;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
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
 * Расположение, состояние и ответственные вагонов состава поезда на момент (Ф-ПОЕ-02).
 * <p>
 * Момент по факту - записи журналов вагона, действующие в момент: запись, начатая этим моментом, уже действует.
 * <p>
 * Момент по плану - ожидаемые данные: текущие, к которым по порядку времени применены события не позже момента -
 * ожидающие плановые отцепки, прицепки в пути и передачи вагонов и плановые отправления и прибытия рейсов. Каждое событие меняет данные
 * так же, как его отметка.
 */
@Service
public class TrainMomentService {

    // порядок событий одного времени: сначала прибытие, потом отцепка, передача, прицепка и отправление
    private static final int ARRIVAL = 0;
    private static final int DETACH = 1;
    private static final int TRANSFER = 2;
    private static final int ATTACH = 3;
    private static final int DEPARTURE = 4;

    private final Db db;
    private final CurrentUserService currentUserService;
    private final TrainService trainService;
    private final RouteService routeService;
    private final TrainJournal trainJournal;
    private final WagonJournal wagonJournal;
    private final RefResolver refResolver;
    private final TrainJournalStore journalStore;

    public TrainMomentService(Db db, CurrentUserService currentUserService, TrainService trainService,
                              RouteService routeService, TrainJournal trainJournal, WagonJournal wagonJournal,
                              RefResolver refResolver, TrainJournalStore journalStore) {
        this.journalStore = journalStore;
        this.db = db;
        this.currentUserService = currentUserService;
        this.trainService = trainService;
        this.routeService = routeService;
        this.trainJournal = trainJournal;
        this.wagonJournal = wagonJournal;
        this.refResolver = refResolver;
    }

    /** Изменение данных вагонов. */
    private interface Change {
        void apply() throws Exception;
    }

    private record Event(OffsetDateTime dt, int order, Change change) {
    }

    /**
     * @param id     поезд
     * @param at     момент
     * @param plan   true - момент по плану, false - по факту
     * @param wagons вагоны (wagon.id)
     * @param trip   рейс, в бригаде которого нужны старшие проводники; null - не нужны
     */
    public TrainMoment moment(long id, OffsetDateTime at, boolean plan, List<Long> wagons, Long trip)
            throws Exception {
        currentUserService.get();
        trainService.requireTrain(id);
        TrainMoment res = new TrainMoment();
        if (!wagons.isEmpty()) {
            Map<Long, TrainMomentWagon> states = plan ? planned(at, wagons) : fact(at, wagons);
            res.setWagons(new ArrayList<>(states.values()));
            refResolver.resolve(res.getWagons());
        }
        if (trip != null) {
            res.setSeniors(db.loadSql(TrainMomentSql.crewWithCategory(),
                            Map.of("trip", trip, "senior", CategoryCode.SENIOR, "at", at))
                    .stream().map(r -> r.getLong("usr")).toList());
        }
        return res;
    }

    private Map<Long, TrainMomentWagon> fact(OffsetDateTime at, List<Long> wagons) throws Exception {
        Map<Long, TrainMomentWagon> res = empty(wagons);
        Map<String, Object> params = Map.of("wagons", wagons, "at", at);
        for (DbRec r : db.loadSql(TrainMomentSql.locations(), params)) {
            place(res.get(r.getLong("wagon")), r.getLong("location_type"), r.getLong("place"), r.getLong("station"),
                    r.getLong("trip"));
        }
        for (DbRec r : db.loadSql(TrainMomentSql.statuses(), params)) {
            TrainMomentWagon w = res.get(r.getLong("wagon"));
            w.setWagonStatusType(r.getLong("wagon_status_type"));
            w.setDbegStatus(r.getDateTimeTZ("dbeg"));
        }
        for (DbRec r : db.loadSql(TrainMomentSql.responsibleUsrs(),
                Map.of("wagons", wagons, "at", at, "fact", WagonResponsibleKind.FACT))) {
            res.get(r.getLong("wagon")).getResponsibleUsrs().add(new UserRef(r.getLong("usr")));
        }
        return res;
    }

    private Map<Long, TrainMomentWagon> planned(OffsetDateTime at, List<Long> wagons) throws Exception {
        Map<Long, TrainMomentWagon> res = empty(wagons);
        for (DbRec r : db.loadSql(TrainSql.wagons(), Map.of("wagons", wagons))) {
            TrainMomentWagon w = res.get(r.getLong("wagon"));
            place(w, r.getLong("location_type"), r.getLong("place"), r.getLong("station"), r.getLong("trip"));
            w.setWagonStatusType(r.getLong("wagon_status_type"));
            w.setDbegStatus(r.getDateTimeTZ("dbeg_status"));
        }
        wagonJournal.currentUsrs(wagons)
                .forEach((wagon, usrs) -> setUsrs(res.get(wagon), usrs));

        List<DbRec> trips = db.loadSql(TrainMomentSql.trips(), Map.of("wagons", wagons,
                "planned", TripStatus.PLANNED, "inProgress", TripStatus.IN_PROGRESS));
        Map<Long, List<DbRec>> stations = trips.isEmpty() ? Map.of()
                : routeService.stations(trips.stream().map(t -> t.getLong("route")).distinct().toList());
        // остановка отправления рейса (route_station.id)
        Set<Long> departureStops = new HashSet<>();
        List<Event> events = new ArrayList<>();
        for (DbRec t : trips) {
            List<DbRec> stops = stations.getOrDefault(t.getLong("route"), List.of()).stream()
                    .filter(rs -> rs.getBoolean("have_stop")).toList();
            if (stops.isEmpty()) {
                continue;
            }
            departureStops.add(stops.get(0).getLong("id"));
            addTripEvents(events, res, wagons, t, stops.get(0).getLong("station"),
                    stops.get(stops.size() - 1).getLong("station"), at);
        }

        for (DbRec c : journalStore.wagonChanges(Map.of("wagon", wagons, "kind", TrainWagonKind.PLAN,
                "plan_status", TrainWagonPlanStatus.WAITING))) {
            OffsetDateTime dt = c.getDateTimeTZ("dt");
            if (dt.isAfter(at)) {
                continue;
            }
            TrainMomentWagon w = res.get(c.getLong("wagon"));
            if (c.getLong("change_type") == TrainWagonChangeType.DETACH) {
                events.add(new Event(dt, DETACH, () -> {
                    toStation(w, c.getLong("station"), dt);
                    setUsrs(w, List.of());
                }));
                continue;
            }
            Long changeTrip = c.getLong("trip");
            // прицепка на отправлении и вне рейса расположение не меняет: его меняет отправление рейса
            if (changeTrip != null && !departureStops.contains(c.getLong("route_station"))) {
                events.add(new Event(dt, ATTACH, () -> toTrip(w, changeTrip, dt)));
            }
        }

        addTransferEvents(events, res, wagons, at);

        events.sort(Comparator.<Event, OffsetDateTime>comparing(Event::dt).thenComparingInt(Event::order));
        for (Event e : events) {
            e.change().apply();
        }
        return res;
    }

    /** Ожидающие планы передачи вагонов не позже момента at: расположение «куда» и выбранные в плане ответственные. */
    private void addTransferEvents(List<Event> events, Map<Long, TrainMomentWagon> res, List<Long> wagons,
                                   OffsetDateTime at) throws Exception {
        for (DbRec t : db.loadList("transfer_wagon", Map.of("wagon", wagons, "kind", TransferKind.PLAN,
                "plan_status", TransferPlanStatus.WAITING))) {
            OffsetDateTime dt = t.getDateTimeTZ("dt");
            if (dt.isAfter(at)) {
                continue;
            }
            TrainMomentWagon w = res.get(t.getLong("wagon"));
            List<Long> usrs = db.loadList("transfer_wagon_usr", Map.of("transfer_wagon", t.getLong("id"))).stream()
                    .map(r -> r.getLong("usr")).toList();
            events.add(new Event(dt, TRANSFER, () -> {
                TransferPlace to = TransferService.to(t);
                Long place = to.station() != null ? to.station() : to.depot() != null ? to.depot() : to.yard();
                place(w, to.locationType(), place, to.station(), null);
                if (!usrs.isEmpty()) {
                    setUsrs(w, usrs);
                }
            }));
        }
    }

    /** Отправление (у рейса в статусе «план») и прибытие рейса не позже момента at. */
    private void addTripEvents(List<Event> events, Map<Long, TrainMomentWagon> res, List<Long> wagons, DbRec t,
                               long departure, long arrivalStation, OffsetDateTime at) throws Exception {
        long trip = t.getLong("id");
        OffsetDateTime planned = t.getDateTimeTZ("planned_dt");
        OffsetDateTime arrival = t.getDateTimeTZ("arrival");
        // вагоны состава на отправление
        Set<Long> members = new HashSet<>();
        if (t.getLong("trip_status_type") == TripStatus.PLANNED && !planned.isAfter(at)) {
            long train = t.getLong("train");
            OffsetDateTime last = trainJournal.lastFact(train);
            OffsetDateTime moment = last != null && last.isAfter(planned) ? last : planned;
            db.loadSql(TrainMomentSql.composition(), Map.of("train", train, "kind", TrainWagonKind.PLAN,
                    "at", moment, "wagons", wagons)).forEach(r -> members.add(r.getLong("wagon")));
            events.add(new Event(planned, DEPARTURE, () -> {
                for (long wagon : members) {
                    TrainMomentWagon w = res.get(wagon);
                    // ответственные на рейс - по плану; без плана в рейсе отвечает бригада
                    List<Long> usrs = wagonJournal.waitingPlanUsrs(wagon, trip, WagonResponsibleTripPoint.DEPARTURE);
                    setUsrs(w, usrs == null ? List.of() : usrs);
                    // в рейсе только вагон, который окажется на станции отправления
                    if (Objects.equals(w.getLocationType(), LocationType.STATION)
                            && Objects.equals(w.getStation(), departure)) {
                        toTrip(w, trip, planned);
                    }
                }
            }));
        }
        if (!arrival.isAfter(at)) {
            events.add(new Event(arrival, ARRIVAL, () -> {
                for (TrainMomentWagon w : res.values()) {
                    boolean inTrip = w.getTrip() != null && w.getTrip().getId() == trip;
                    if (!inTrip && !members.contains(w.getWagon())) {
                        continue;
                    }
                    List<Long> usrs = wagonJournal.waitingPlanUsrs(w.getWagon(), trip,
                            WagonResponsibleTripPoint.ARRIVAL);
                    if (usrs != null) {
                        setUsrs(w, usrs);
                    }
                    if (inTrip) {
                        toStation(w, arrivalStation, arrival);
                    }
                }
            }));
        }
    }

    private static Map<Long, TrainMomentWagon> empty(List<Long> wagons) {
        Map<Long, TrainMomentWagon> res = new LinkedHashMap<>();
        for (long wagon : wagons) {
            TrainMomentWagon w = new TrainMomentWagon();
            w.setWagon(wagon);
            res.put(wagon, w);
        }
        return res;
    }

    private static void place(TrainMomentWagon w, Long locationType, Long place, Long station, Long trip) {
        w.setLocationType(locationType);
        w.setPlace(place);
        w.setStation(station);
        w.setTrip(trip == null ? null : new TripRef(trip));
    }

    private static void toStation(TrainMomentWagon w, long station, OffsetDateTime since) {
        place(w, (long) LocationType.STATION, station, station, null);
        w.setWagonStatusType((long) WagonStatus.IN_IDLE);
        w.setDbegStatus(since);
    }

    private static void toTrip(TrainMomentWagon w, long trip, OffsetDateTime since) {
        place(w, (long) LocationType.TRIP, trip, null, trip);
        w.setWagonStatusType((long) WagonStatus.IN_TRIP);
        w.setDbegStatus(since);
    }

    private static void setUsrs(TrainMomentWagon w, List<Long> usrs) {
        w.setResponsibleUsrs(new ArrayList<>(usrs.stream().map(UserRef::new).toList()));
    }

}
