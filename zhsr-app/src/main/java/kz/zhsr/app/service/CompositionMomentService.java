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
import kz.zhsr.app.constants.WagonLocationCause;
import kz.zhsr.app.constants.WagonResponsibleKind;
import kz.zhsr.app.constants.WagonResponsibleTripPoint;
import kz.zhsr.app.dto.ref.TripRouteRef;
import kz.zhsr.app.dto.ref.UserRef;
import kz.zhsr.app.dto.composition.CompositionMoment;
import kz.zhsr.app.dto.composition.CompositionMomentWagon;
import kz.zhsr.core.constants.LocationType;
import kz.zhsr.core.constants.TripRouteWagonKind;
import kz.zhsr.core.constants.TripStatus;
import kz.zhsr.core.constants.WagonStatus;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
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
 * Момент по плану - ожидаемые данные: расположение вагона считает {@link WagonModel}, состояние следует из расположения.
 * Ответственные - текущие, к которым по порядку времени применены события не позже момента: ожидающие плановые отцепки и
 * передачи вагонов, плановые отправления и прибытия маршрутов рейса.
 */
@Service
public class CompositionMomentService {

    // порядок событий одного времени: сначала прибытие, потом отцепка, передача и отправление
    private static final int ARRIVAL = 0;
    private static final int DETACH = 1;
    private static final int TRANSFER = 2;
    private static final int DEPARTURE = 3;

    private final Db db;
    private final CurrentUserService currentUserService;
    private final CompositionService compositionService;
    private final TripRouteJournal journal;
    private final WagonJournal wagonJournal;
    private final RefResolver refResolver;
    private final TripRouteJournalStore journalStore;
    private final WagonPlans wagonPlans;

    public CompositionMomentService(Db db, CurrentUserService currentUserService,
                                    CompositionService compositionService,
                                    TripRouteJournal journal, WagonJournal wagonJournal, RefResolver refResolver,
                                    TripRouteJournalStore journalStore, WagonPlans wagonPlans) {
        this.wagonPlans = wagonPlans;
        this.journalStore = journalStore;
        this.db = db;
        this.currentUserService = currentUserService;
        this.compositionService = compositionService;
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
        List<Event> events = new ArrayList<>();
        for (DbRec t : trips) {
            addTripEvents(events, res, wagons, t, at);
        }

        for (DbRec c : journalStore.wagonChanges(Map.of("wagon", wagons, "kind", TripRouteWagonKind.PLAN,
                "plan_status", TripRouteWagonPlanStatus.WAITING))) {
            OffsetDateTime dt = c.getDateTimeTZ("dt");
            if (dt.isAfter(at)) {
                continue;
            }
            CompositionMomentWagon w = res.get(c.getLong("wagon"));
            if (c.getLong("trip_route") == null) {
                continue;
            }
            if (c.getLong("change_type") == TripRouteWagonChangeType.DETACH) {
                events.add(new Event(dt, DETACH, () -> setUsrs(w, List.of())));
            }
        }

        addTransferEvents(events, res, wagons, at);

        events.sort(Comparator.<Event, OffsetDateTime>comparing(Event::dt).thenComparingInt(Event::order));
        for (Event e : events) {
            e.change().apply();
        }
        placeByPlan(res, wagons, at);
        return res;
    }

    /** Расположение вагонов по планам на момент at ({@link WagonModel#placeAt}) и состояние, которое из него следует. */
    private void placeByPlan(Map<Long, CompositionMomentWagon> res, List<Long> wagons, OffsetDateTime at)
            throws Exception {
        WagonModel m = wagonPlans.load(wagons, List.of(), at);
        for (WagonModel.Wagon wagon : m.wagons.values()) {
            CompositionMomentWagon w = res.get(wagon.id);
            WagonModel.Spot spot = m.placeAt(wagon, at, true);
            if (spot.type() != null && spot.type() == LocationType.TRIP && spot.place() != null
                    && m.routes.get(spot.place()) != null && at.isBefore(m.routes.get(spot.place()).beg)) {
                // прицепленный планом вагон до отправления стоит на станции, как и прицепленный фактом
                spot = m.spot(wagon, at, null);
            }
            boolean inTrip = spot.type() != null && spot.type() == LocationType.TRIP;
            place(w, spot.type(), spot.place(), spot.station(), inTrip ? spot.place() : null);
            boolean moved = spot.move() != null && spot.move().cause() != WagonLocationCause.TRANSFER;
            long status = inTrip ? WagonStatus.IN_TRIP : WagonStatus.IN_IDLE;
            if ((inTrip || moved) && !Objects.equals(w.getWagonStatusType(), status)) {
                w.setWagonStatusType(status);
                w.setDbegStatus(spot.since());
            }
        }
    }

    /** Ожидающие планы передачи вагонов не позже момента at: выбранные в плане ответственные. */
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
            if (!usrs.isEmpty()) {
                events.add(new Event(dt, TRANSFER, () -> setUsrs(w, usrs)));
            }
        }
    }

    /** Отправление (у маршрута рейса в статусе «план») и прибытие маршрута рейса не позже момента at. */
    private void addTripEvents(List<Event> events, Map<Long, CompositionMomentWagon> res, List<Long> wagons, DbRec t,
                               OffsetDateTime at) throws Exception {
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

    private static void setUsrs(CompositionMomentWagon w, List<Long> usrs) {
        w.setResponsibleUsrs(new ArrayList<>(usrs.stream().map(UserRef::new).toList()));
    }

}
