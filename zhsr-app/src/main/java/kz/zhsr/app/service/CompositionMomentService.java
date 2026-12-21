package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.ref.RefResolver;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.constants.CategoryCode;
import kz.zhsr.app.constants.TripRouteWagonChangeType;
import kz.zhsr.app.constants.TripRouteWagonPlanStatus;
import kz.zhsr.app.constants.TransferKind;
import kz.zhsr.app.constants.TransferPlanStatus;
import kz.zhsr.app.constants.WagonResponsibleKind;
import kz.zhsr.app.constants.WagonResponsibleTripPoint;
import kz.zhsr.app.dto.ref.TripRouteRef;
import kz.zhsr.app.dto.ref.UserRef;
import kz.zhsr.app.dto.composition.CompositionMoment;
import kz.zhsr.app.dto.composition.CompositionMomentWagon;
import kz.zhsr.app.dto.wagon.TransferPlace;
import kz.zhsr.core.constants.LocationType;
import kz.zhsr.core.constants.TripRouteWagonKind;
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
 * Расположение, состояние и ответственные вагонов состава маршрута рейса на момент (Ф-ПОЕ-02).
 * <p>
 * Момент по факту - записи журналов вагона, действующие в момент: запись, начатая этим моментом, уже действует.
 * <p>
 * Момент по плану - ожидаемые данные: текущие, к которым по порядку времени применены события не позже момента -
 * ожидающие плановые отцепки, прицепки в пути и передачи вагонов и плановые отправления и прибытия маршрутов рейса. Каждое событие меняет данные
 * так же, как его отметка.
 */
@Service
public class CompositionMomentService {

    // порядок событий одного времени: сначала прибытие, потом отцепка, передача, прицепка и отправление
    private static final int ARRIVAL = 0;
    private static final int DETACH = 1;
    private static final int TRANSFER = 2;
    private static final int ATTACH = 3;
    private static final int DEPARTURE = 4;

    private final Db db;
    private final CurrentUserService currentUserService;
    private final CompositionService compositionService;
    private final RouteService routeService;
    private final TripRouteJournal journal;
    private final WagonJournal wagonJournal;
    private final RefResolver refResolver;
    private final TripRouteJournalStore journalStore;

    public CompositionMomentService(Db db, CurrentUserService currentUserService,
                                    CompositionService compositionService, RouteService routeService,
                                    TripRouteJournal journal, WagonJournal wagonJournal, RefResolver refResolver,
                                    TripRouteJournalStore journalStore) {
        this.journalStore = journalStore;
        this.db = db;
        this.currentUserService = currentUserService;
        this.compositionService = compositionService;
        this.routeService = routeService;
        this.journal = journal;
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
     * @param id     маршрут рейса: старшие проводники - из бригады его рейса
     * @param at     момент
     * @param plan   true - момент по плану, false - по факту
     * @param wagons вагоны (wagon.id)
     */
    public CompositionMoment moment(long id, OffsetDateTime at, boolean plan, List<Long> wagons) throws Exception {
        currentUserService.get();
        long trip = compositionService.requireRoute(id).getLong("trip");
        CompositionMoment res = new CompositionMoment();
        if (!wagons.isEmpty()) {
            Map<Long, CompositionMomentWagon> states = plan ? planned(at, wagons) : fact(at, wagons);
            res.setWagons(new ArrayList<>(states.values()));
            refResolver.resolve(res.getWagons());
        }
        res.setSeniors(db.loadSql(CompositionMomentSql.crewWithCategory(),
                        Map.of("trip", trip, "senior", CategoryCode.SENIOR, "at", at))
                .stream().map(r -> r.getLong("usr")).toList());
        return res;
    }

    private Map<Long, CompositionMomentWagon> fact(OffsetDateTime at, List<Long> wagons) throws Exception {
        Map<Long, CompositionMomentWagon> res = empty(wagons);
        Map<String, Object> params = Map.of("wagons", wagons, "at", at);
        for (DbRec r : db.loadSql(CompositionMomentSql.locations(), params)) {
            place(res.get(r.getLong("wagon")), r.getLong("location_type"), r.getLong("place"), r.getLong("station"),
                    r.getLong("trip_route"));
        }
        for (DbRec r : db.loadSql(CompositionMomentSql.statuses(), params)) {
            CompositionMomentWagon w = res.get(r.getLong("wagon"));
            w.setWagonStatusType(r.getLong("wagon_status_type"));
            w.setDbegStatus(r.getDateTimeTZ("dbeg"));
        }
        for (DbRec r : db.loadSql(CompositionMomentSql.responsibleUsrs(),
                Map.of("wagons", wagons, "at", at, "fact", WagonResponsibleKind.FACT))) {
            res.get(r.getLong("wagon")).getResponsibleUsrs().add(new UserRef(r.getLong("usr")));
        }
        return res;
    }

    private Map<Long, CompositionMomentWagon> planned(OffsetDateTime at, List<Long> wagons) throws Exception {
        Map<Long, CompositionMomentWagon> res = empty(wagons);
        for (DbRec r : db.loadSql(CompositionSql.wagons(), Map.of("wagons", wagons))) {
            CompositionMomentWagon w = res.get(r.getLong("wagon"));
            place(w, r.getLong("location_type"), r.getLong("place"), r.getLong("station"), r.getLong("trip_route"));
            w.setWagonStatusType(r.getLong("wagon_status_type"));
            w.setDbegStatus(r.getDateTimeTZ("dbeg_status"));
        }
        wagonJournal.currentUsrs(wagons)
                .forEach((wagon, usrs) -> setUsrs(res.get(wagon), usrs));

        List<DbRec> trips = db.loadSql(CompositionMomentSql.tripRoutes(), Map.of("wagons", wagons,
                "planned", TripStatus.PLANNED, "inProgress", TripStatus.IN_PROGRESS));
        Map<Long, List<DbRec>> stations = trips.isEmpty() ? Map.of()
                : routeService.stations(trips.stream().map(t -> t.getLong("route")).distinct().toList());
        // остановка отправления маршрута рейса (route_station.id)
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

        for (DbRec c : journalStore.wagonChanges(Map.of("wagon", wagons, "kind", TripRouteWagonKind.PLAN,
                "plan_status", TripRouteWagonPlanStatus.WAITING))) {
            OffsetDateTime dt = c.getDateTimeTZ("dt");
            if (dt.isAfter(at)) {
                continue;
            }
            CompositionMomentWagon w = res.get(c.getLong("wagon"));
            if (changeTripRoute(c) == null) {
                // отцепка от поезда вне рейса расположение не меняет
                continue;
            }
            if (c.getLong("change_type") == TripRouteWagonChangeType.DETACH) {
                events.add(new Event(dt, DETACH, () -> {
                    toStation(w, c.getLong("place_station"), dt);
                    setUsrs(w, List.of());
                }));
                continue;
            }
            Long changeTrip = c.getLong("trip_route");
            // прицепка на отправлении расположение не меняет: его меняет отправление маршрута рейса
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
    private void addTransferEvents(List<Event> events, Map<Long, CompositionMomentWagon> res, List<Long> wagons,
                                   OffsetDateTime at) throws Exception {
        for (DbRec t : db.loadList("transfer_wagon", Map.of("wagon", wagons, "kind", TransferKind.PLAN,
                "plan_status", TransferPlanStatus.WAITING))) {
            OffsetDateTime dt = t.getDateTimeTZ("dt");
            if (dt.isAfter(at)) {
                continue;
            }
            CompositionMomentWagon w = res.get(t.getLong("wagon"));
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

    private static Long changeTripRoute(DbRec c) {
        return c.getLong("trip_route");
    }

    /** Отправление (у маршрута рейса в статусе «план») и прибытие маршрута рейса не позже момента at. */
    private void addTripEvents(List<Event> events, Map<Long, CompositionMomentWagon> res, List<Long> wagons, DbRec t,
                               long departure, long arrivalStation, OffsetDateTime at) throws Exception {
        long trip = t.getLong("id");
        OffsetDateTime planned = t.getDateTimeTZ("planned_dt");
        OffsetDateTime arrival = t.getDateTimeTZ("arrival");
        // вагоны состава на отправление
        Set<Long> members = new HashSet<>();
        if (t.getLong("trip_status_type") == TripStatus.PLANNED && !planned.isAfter(at)) {
            OffsetDateTime last = journal.lastFact(trip);
            OffsetDateTime moment = last != null && last.isAfter(planned) ? last : planned;
            db.loadSql(CompositionMomentSql.composition(), Map.of("tripRoute", trip, "kind", TripRouteWagonKind.PLAN,
                    "at", moment, "wagons", wagons)).forEach(r -> members.add(r.getLong("wagon")));
            events.add(new Event(planned, DEPARTURE, () -> {
                for (long wagon : members) {
                    CompositionMomentWagon w = res.get(wagon);
                    // ответственные на маршрут рейса - по плану; без плана отвечает бригада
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
                for (CompositionMomentWagon w : res.values()) {
                    boolean inTrip = w.getTripRoute() != null && w.getTripRoute().getId() == trip;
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

    private static Map<Long, CompositionMomentWagon> empty(List<Long> wagons) {
        Map<Long, CompositionMomentWagon> res = new LinkedHashMap<>();
        for (long wagon : wagons) {
            CompositionMomentWagon w = new CompositionMomentWagon();
            w.setWagon(wagon);
            res.put(wagon, w);
        }
        return res;
    }

    private static void place(CompositionMomentWagon w, Long locationType, Long place, Long station, Long trip) {
        w.setLocationType(locationType);
        w.setPlace(place);
        w.setStation(station);
        w.setTripRoute(trip == null ? null : new TripRouteRef(trip));
    }

    private static void toStation(CompositionMomentWagon w, long station, OffsetDateTime since) {
        place(w, (long) LocationType.STATION, station, station, null);
        w.setWagonStatusType((long) WagonStatus.IN_IDLE);
        w.setDbegStatus(since);
    }

    private static void toTrip(CompositionMomentWagon w, long trip, OffsetDateTime since) {
        place(w, (long) LocationType.TRIP, trip, null, trip);
        w.setWagonStatusType((long) WagonStatus.IN_TRIP);
        w.setDbegStatus(since);
    }

    private static void setUsrs(CompositionMomentWagon w, List<Long> usrs) {
        w.setResponsibleUsrs(new ArrayList<>(usrs.stream().map(UserRef::new).toList()));
    }

}
