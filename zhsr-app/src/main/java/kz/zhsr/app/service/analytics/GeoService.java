package kz.zhsr.app.service.analytics;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kiscore.utils.UtCnv;
import kz.kis.kiscore.utils.UtDb;
import kz.kis.kisdbtools.ref.RefResolver;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.auth.CurrentUser;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.constants.TripRouteWagonPlanStatus;
import kz.zhsr.app.constants.WagonResponsibleKind;
import kz.zhsr.app.constants.WagonResponsiblePlanStatus;
import kz.zhsr.app.constants.WagonResponsibleTripPoint;
import kz.zhsr.app.dto.analytics.GeoChange;
import kz.zhsr.app.dto.analytics.GeoChart;
import kz.zhsr.app.dto.analytics.GeoLocation;
import kz.zhsr.app.dto.analytics.GeoResponsible;
import kz.zhsr.app.dto.analytics.GeoRoute;
import kz.zhsr.app.dto.analytics.GeoState;
import kz.zhsr.app.dto.analytics.GeoTrip;
import kz.zhsr.app.dto.ref.TripRouteRef;
import kz.zhsr.app.dto.ref.UserRef;
import kz.zhsr.app.dto.ref.WagonRef;
import kz.zhsr.app.service.ApiException;
import kz.zhsr.app.service.StageService;
import kz.zhsr.app.service.TripRouteJournalStore;
import kz.zhsr.core.constants.CrewDuty;
import kz.zhsr.core.constants.RoleType;
import kz.zhsr.core.constants.TripRouteWagonKind;
import kz.zhsr.core.constants.TripStatus;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Карты «Текущие рейсы» и рейса: ход маршрутов рейса по координатам состава и данные маршрутов рейса - записи прицепок
 * и отцепок, расположение вагонов и приписка проводников. Где на карте состав, вагоны и проводники на момент, считает
 * фронтенд.
 */
@Service
public class GeoService {

    /** Роли, которым видны только свои рейсы: сотрудник без других ролей. */
    private static final Set<Long> OWN_TRIP_ROLES = Set.of(RoleType.CONDUCTOR, RoleType.PEM, RoleType.LNP);

    /** Наибольшая скорость поезда, км в минуту: дальше по линии следующая точка хода не ищется. */
    private static final double MAX_KM_PER_MINUTE = 3;

    /** Запас поиска следующей точки хода, км. */
    private static final double MATCH_RESERVE_KM = 5;

    private final Db db;
    private final CurrentUserService currentUserService;
    private final StageService stageService;
    private final RefResolver refResolver;
    private final TripRouteJournalStore journalStore;

    public GeoService(Db db, CurrentUserService currentUserService, StageService stageService,
                      RefResolver refResolver, TripRouteJournalStore journalStore) {
        this.journalStore = journalStore;
        this.db = db;
        this.currentUserService = currentUserService;
        this.stageService = stageService;
        this.refResolver = refResolver;
    }

    /**
     * «Текущие рейсы» (GET /analytics/geo) за период [from, to): рейсы, которые шли в период, и неотправленные с плановым
     * отправлением в периоде. Проводник, ПЭМ и ЛНП (без других ролей) видят только рейсы, в бригаде которых они состоят.
     *
     * @param details с данными циклов рейсов; false - только маршруты и ход рейсов
     * @throws ApiException 400 - конец периода не позже начала
     */
    public GeoChart chart(OffsetDateTime from, OffsetDateTime to, boolean details) throws Exception {
        if (!to.isAfter(from)) {
            throw ApiException.badRequest("Конец периода должен быть позже начала");
        }
        List<GeoTrip> trips = visible(db.loadSql(GeoSql.periodTrips(),
                Map.of("from", from, "to", to, "planned", TripStatus.PLANNED), GeoTrip.class));
        List<GeoRoute> routes = db.loadSql(GeoSql.routes(), Map.of("from", from.toLocalDate(), "to", to.toLocalDate(),
                "routes", trips.stream().map(GeoTrip::getRoute).distinct().toList()), GeoRoute.class);
        return build(from, to, routes, trips, details);
    }

    /**
     * Карта рейса маршрута рейса (GET /trip-routes/{id}/geo): неотменённые маршруты рейса с планового отправления рейса
     * по текущее время (не раньше прибытия последнего). Видимость - как у {@link #chart}.
     *
     * @throws ApiException 404 - нет маршрута рейса
     */
    public GeoChart tripRouteChart(long tripRoute) throws Exception {
        DbRec rec = db.loadRec("trip_route", tripRoute);
        if (rec == null) {
            throw ApiException.notFound("Маршрут рейса не найден");
        }
        List<GeoTrip> trips = visible(db.loadSql(GeoSql.tripRoutes(),
                Map.of("trip", rec.getLong("trip"), "cancelled", TripStatus.CANCELLED), GeoTrip.class));
        OffsetDateTime now = OffsetDateTime.now();
        OffsetDateTime from = trips.stream().map(GeoTrip::getPlannedDt).min(Comparator.naturalOrder()).orElse(now);
        OffsetDateTime to = trips.stream().map(GeoTrip::getArrival).max(Comparator.naturalOrder()).orElse(now);
        if (to.isBefore(now)) {
            to = now;
        }
        if (!from.isBefore(to)) {
            from = to.minusMinutes(1);
        }
        List<GeoRoute> routes = trips.isEmpty() ? List.of() : db.loadSql(GeoSql.routesById(),
                Map.of("routes", trips.stream().map(GeoTrip::getRoute).distinct().toList()), GeoRoute.class);
        return build(from, to, routes, trips, true);
    }

    private List<GeoTrip> visible(List<GeoTrip> trips) throws Exception {
        CurrentUser user = currentUserService.get();
        if (!user.roles().stream().allMatch(role -> OWN_TRIP_ROLES.contains(role.id()))) {
            return trips;
        }
        Set<Long> own = new HashSet<>();
        db.loadList("trip_crew", Map.of("usr", user.id())).forEach(r -> own.add(r.getLong("trip")));
        return trips.stream().filter(trip -> own.contains(trip.getTrip())).toList();
    }

    private GeoChart build(OffsetDateTime from, OffsetDateTime to, List<GeoRoute> routes, List<GeoTrip> trips,
                           boolean details) throws Exception {
        setTracks(trips, routes, from, to);
        List<GeoState> states = List.of();
        List<GeoLocation> locations = List.of();
        List<GeoResponsible> responsibles = List.of();
        if (details && !trips.isEmpty()) {
            fillChanges(trips);
            states = db.loadList("trip_route_wagon", Map.of("trip_route",
                    trips.stream().map(GeoTrip::getId).toList()), GeoState.class);
            Set<Long> wagons = new HashSet<>();
            states.forEach(state -> wagons.add(state.getWagon()));
            trips.forEach(trip -> trip.getChanges().forEach(change -> wagons.add(change.getWagon().getId())));
            if (!wagons.isEmpty()) {
                locations = loadLocations(wagons, from);
                responsibles = loadResponsibles(trips, wagons, from);
            }
        }
        refResolver.resolve(trips);
        refResolver.resolve(locations);
        return new GeoChart(from, routes, trips, states, locations, responsibles, stageService.stations());
    }

    /** Записать в маршруты линии и остановки, в отправленные рейсы - ход поезда. */
    private void setTracks(List<GeoTrip> trips, List<GeoRoute> routes, OffsetDateTime from, OffsetDateTime to)
            throws Exception {
        Map<Long, RouteLine> lines = addLines(routes);
        List<Long> departed = trips.stream().filter(trip -> trip.getDepartedDt() != null).map(GeoTrip::getId).toList();
        Map<Long, List<DbRec>> points = departed.isEmpty() ? Map.of() : UtDb.collectGroupBy_records(
                db.loadSql(GeoSql.tripPoints(), Map.of("tripRoutes", departed, "to", to)), "trip_route");
        for (GeoTrip trip : trips) {
            trip.setTrack(track(trip, lines.get(trip.getRoute()), points.getOrDefault(trip.getId(), List.of()), from));
        }
    }

    /**
     * Записать в маршруты рейса их записи (факты и ожидающие планы прицепок и отцепок) и проводников рейса. Ожидающий
     * план действует не раньше последнего факта маршрута рейса.
     */
    private void fillChanges(List<GeoTrip> trips) throws Exception {
        Map<Long, GeoTrip> shown = new HashMap<>();
        trips.forEach(trip -> shown.put(trip.getId(), trip));
        List<DbRec> journal = journalStore.wagonChanges(Map.of("trip_route", List.copyOf(shown.keySet())));
        Map<Long, OffsetDateTime> times = new HashMap<>();
        Map<Long, OffsetDateTime> lastFacts = new HashMap<>();
        for (DbRec r : journal) {
            times.put(r.getLong("id"), r.getDateTimeTZ("dt"));
            if (r.getInt("kind") == TripRouteWagonKind.FACT) {
                lastFacts.merge(r.getLong("trip_route"), r.getDateTimeTZ("dt"), (x, y) -> x.isAfter(y) ? x : y);
            }
        }
        for (DbRec rec : journal) {
            boolean fact = rec.getInt("kind") == TripRouteWagonKind.FACT;
            if (!fact && UtCnv.toLong(rec.get("plan_status")) != TripRouteWagonPlanStatus.WAITING) {
                continue;
            }
            OffsetDateTime dt = rec.getDateTimeTZ("dt");
            OffsetDateTime lastFact = lastFacts.get(rec.getLong("trip_route"));
            OffsetDateTime moment = !fact && lastFact != null && dt.isBefore(lastFact) ? lastFact : dt;
            GeoChange change = toChange(rec, moment);
            Long plan = rec.getLong("trip_route_wagon_change_plan");
            change.setPlanDt(!fact ? dt : plan == null ? null : times.get(plan));
            shown.get(rec.getLong("trip_route")).getChanges().add(change);
        }
        for (GeoTrip trip : trips) {
            trip.getChanges().sort(Comparator.comparing(GeoChange::getMoment).thenComparingLong(GeoChange::getId));
        }
        Map<Long, List<GeoTrip>> byTrip = new HashMap<>();
        trips.forEach(trip -> byTrip.computeIfAbsent(trip.getTrip(), k -> new ArrayList<>()).add(trip));
        for (DbRec rec : db.loadList("trip_crew",
                Map.of("trip", List.copyOf(byTrip.keySet()), "crew_duty_type", CrewDuty.CONDUCTOR))) {
            long usr = rec.getLong("usr");
            for (GeoTrip trip : byTrip.get(rec.getLong("trip"))) {
                if (trip.getConductors().stream().noneMatch(x -> x.getId() == usr)) {
                    trip.getConductors().add(new UserRef(usr));
                }
            }
        }
    }

    private static GeoChange toChange(DbRec rec, OffsetDateTime moment) {
        GeoChange res = new GeoChange();
        res.setId(rec.getLong("id"));
        res.setWagon(new WagonRef(rec.getLong("wagon")));
        res.setKind(rec.getInt("kind"));
        res.setChangeType(rec.getInt("change_type"));
        res.setDt(rec.getDateTimeTZ("dt"));
        res.setMoment(moment);
        res.setStation(rec.getLong("place_station"));
        return res;
    }

    private List<GeoLocation> loadLocations(Set<Long> wagons, OffsetDateTime from) throws Exception {
        Map<Long, double[]> depots = pointsOf("depot");
        Map<Long, double[]> yards = pointsOf("yard");
        List<GeoLocation> res = new ArrayList<>();
        for (DbRec rec : db.loadList("wagon_location", Map.of("wagon", wagons))) {
            if (endsBefore(rec, from)) {
                continue;
            }
            GeoLocation location = new GeoLocation();
            location.setWagon(rec.getLong("wagon"));
            location.setDbeg(rec.getDateTimeTZ("dbeg"));
            location.setDend(rec.getDateTimeTZ("dend"));
            Long depot = rec.getLong("depot");
            Long yard = rec.getLong("yard");
            Long trip = rec.getLong("trip_route");
            location.setDepot(depot);
            location.setYard(yard);
            location.setStation(rec.getLong("station"));
            double[] point = depot != null ? depots.get(depot) : yard != null ? yards.get(yard) : null;
            if (point != null) {
                location.setX(point[0]);
                location.setY(point[1]);
            }
            location.setTripRoute(trip == null ? null : new TripRouteRef(trip));
            res.add(location);
        }
        return res;
    }

    /** Точки записей таблицы table (депо, парки отстоя) по id: долгота и широта, свои, а нет - участка; нет - без точки. */
    private Map<Long, double[]> pointsOf(String table) throws Exception {
        Map<Long, DbRec> sections = UtDb.collectGroupBy_record(db.loadList("section", Map.of()), "id");
        Map<Long, double[]> res = new HashMap<>();
        for (DbRec r : db.loadList(table, Map.of())) {
            DbRec own = r.get("x") != null && r.get("y") != null ? r : sections.get(r.getLong("section"));
            if (own != null && own.get("x") != null && own.get("y") != null) {
                res.put(r.getLong("id"), new double[]{((Number) own.get("x")).doubleValue(), ((Number) own.get("y")).doubleValue()});
            }
        }
        return res;
    }

    private static boolean endsBefore(DbRec rec, OffsetDateTime from) {
        OffsetDateTime dend = rec.getDateTimeTZ("dend");
        return dend != null && !dend.isAfter(from);
    }

    private static String stageKey(DbRec rec) {
        return rec.getLong("wagon") + ":" + rec.getLong("trip_route") + ":" + rec.getLong("trip_point");
    }

    /**
     * Плановое время стадии маршрута рейса факта ответственных; null - факт вне стадии или маршрута рейса нет среди
     * trips.
     */
    private static OffsetDateTime stageTime(DbRec rec, Map<String, OffsetDateTime> done, List<GeoTrip> trips) {
        Long trip = rec.getLong("trip_route");
        Long point = rec.getLong("trip_point");
        if (trip == null || point == null) {
            return null;
        }
        OffsetDateTime plan = done.get(stageKey(rec));
        if (plan != null) {
            return plan;
        }
        return trips.stream().filter(x -> x.getId() == trip).findFirst()
                .map(x -> point == WagonResponsibleTripPoint.DEPARTURE ? x.getPlannedDt() : x.getArrival())
                .orElse(null);
    }

    /** Периоды ответственных вагонов: факты с проводниками рейсов и все ожидающие планы (план сменяет прежних). */
    private List<GeoResponsible> loadResponsibles(List<GeoTrip> trips, Set<Long> wagons, OffsetDateTime from)
            throws Exception {
        Set<Long> conductors = new HashSet<>();
        trips.forEach(trip -> trip.getConductors().forEach(x -> conductors.add(x.getId())));
        if (conductors.isEmpty()) {
            return List.of();
        }
        List<DbRec> all = db.loadList("wagon_responsible", Map.of("wagon", wagons));
        // отработанные планы по вагону, маршруту рейса и стадии
        Map<String, OffsetDateTime> done = new HashMap<>();
        all.stream()
                .filter(rec -> rec.getInt("kind") == WagonResponsibleKind.PLAN
                        && UtCnv.toLong(rec.get("plan_status")) == WagonResponsiblePlanStatus.DONE)
                .forEach(rec -> done.put(stageKey(rec), rec.getDateTimeTZ("dbeg")));
        List<DbRec> recs = all.stream()
                .filter(rec -> rec.getInt("kind") == WagonResponsibleKind.FACT ? !endsBefore(rec, from)
                        : UtCnv.toLong(rec.get("plan_status")) == WagonResponsiblePlanStatus.WAITING)
                .toList();
        if (recs.isEmpty()) {
            return List.of();
        }
        Map<Long, List<DbRec>> usrs = UtDb.collectGroupBy_records(db.loadList("wagon_responsible_usr",
                Map.of("wagon_responsible", UtDb.uniqueValues(recs, "id"))), "wagon_responsible");
        List<GeoResponsible> res = new ArrayList<>();
        for (DbRec rec : recs) {
            GeoResponsible responsible = new GeoResponsible();
            responsible.setWagon(rec.getLong("wagon"));
            responsible.setKind(rec.getInt("kind"));
            responsible.setDbeg(rec.getDateTimeTZ("dbeg"));
            responsible.setDend(rec.getDateTimeTZ("dend"));
            responsible.setPlanDt(responsible.getKind() == WagonResponsibleKind.PLAN ? responsible.getDbeg()
                    : stageTime(rec, done, trips));
            for (DbRec usr : usrs.getOrDefault(rec.getLong("id"), List.of())) {
                if (conductors.contains(usr.getLong("usr"))) {
                    responsible.getUsrs().add(usr.getLong("usr"));
                }
            }
            if (responsible.getKind() == WagonResponsibleKind.PLAN || !responsible.getUsrs().isEmpty()) {
                res.add(responsible);
            }
        }
        return res;
    }

    /** Линии маршрутов по id маршрута; точки линий и остановки записываются в маршруты. У маршрута без станций линии нет. */
    private Map<Long, RouteLine> addLines(List<GeoRoute> routes) throws Exception {
        Set<Long> ids = new HashSet<>();
        routes.forEach(route -> ids.add(route.getId()));
        Map<Long, List<DbRec>> stations = ids.isEmpty() ? Map.of() : UtDb.collectGroupBy_records(
                db.loadList("route_station", Map.of("route", ids)), "route");
        Map<Long, RouteLine> res = new HashMap<>();
        for (GeoRoute route : routes) {
            List<DbRec> routeStations = stations.getOrDefault(route.getId(), List.of()).stream()
                    .sorted(Comparator.comparingInt(station -> station.getInt("seq"))).toList();
            if (routeStations.isEmpty()) {
                continue;
            }
            RouteLine line = new RouteLine(stageService.lines(
                    routeStations.stream().map(station -> station.getLong("station")).toList()), routeStations);
            route.setPoints(line.points().stream()
                    .map(p -> new double[]{p[0], p[1], round(p[2], 100)}).toList());
            route.setStops(line.stops());
            res.put(route.getId(), line);
        }
        return res;
    }

    /**
     * Ход поезда рейса.
     *
     * @param points положения поезда за время рейса по времени
     */
    private static List<double[]> track(GeoTrip trip, RouteLine line, List<DbRec> points, OffsetDateTime from) {
        if (line == null || points.isEmpty()) {
            return List.of();
        }
        List<double[]> res = new ArrayList<>();
        double km = 0;
        OffsetDateTime previous = trip.getDepartedDt();
        for (DbRec point : points) {
            OffsetDateTime dt = point.getDateTimeTZ("dt");
            double reach = minutes(previous, dt) * MAX_KM_PER_MINUTE + MATCH_RESERVE_KM;
            km = line.match(coordinate(point, "x"), coordinate(point, "y"), km, Math.min(line.length(), km + reach));
            res.add(new double[]{round(minutes(from, dt), 10), round(km, 100),
                    round(line.delay(km, minutes(trip.getPlannedDt(), dt)), 10)});
            previous = dt;
        }
        return res;
    }

    private static double coordinate(DbRec rec, String field) {
        return ((Number) rec.get(field)).doubleValue();
    }

    private static double minutes(OffsetDateTime from, OffsetDateTime to) {
        return Duration.between(from, to).toSeconds() / 60.0;
    }

    private static double round(double value, double scale) {
        return Math.round(value * scale) / scale;
    }
}
