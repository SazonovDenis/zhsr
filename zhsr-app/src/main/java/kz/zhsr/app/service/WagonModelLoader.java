package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kiscore.utils.UtDb;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.auth.CurrentUser;
import kz.zhsr.app.constants.TransferKind;
import kz.zhsr.app.constants.TransferPlanStatus;
import kz.zhsr.app.constants.TripRouteWagonChangeType;
import kz.zhsr.app.constants.TripRouteWagonPlanStatus;
import kz.zhsr.app.constants.WagonLocationCause;
import kz.zhsr.core.constants.CrewDuty;
import kz.zhsr.core.constants.RoleType;
import kz.zhsr.core.constants.TransferStatus;
import kz.zhsr.core.constants.TripRouteWagonKind;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Загрузка {@link WagonModel}: один запрос на вид данных, сколько бы ни было вагонов; данные соединяются в памяти.
 */
@Component
class WagonModelLoader {

    private static final List<Integer> CHANGE_TYPES = List.of(TripRouteWagonChangeType.ATTACH,
            TripRouteWagonChangeType.DETACH);

    private final Db db;

    WagonModelLoader(Db db) {
        this.db = db;
    }

    /**
     * @param wagons      вагоны
     * @param extraRoutes маршруты рейса, которые нужны, даже если вагонов в них нет
     * @param since       с какого времени нужен журнал расположения; null - только текущее расположение
     * @param me          сотрудник, права которого нужны; null - не нужны
     */
    WagonModel load(Collection<Long> wagons, Collection<Long> extraRoutes, OffsetDateTime since, CurrentUser me)
            throws Exception {
        WagonModel m = new WagonModel();
        m.me = me;
        List<Long> ids = List.copyOf(new HashSet<>(wagons));
        if (!ids.isEmpty()) {
            loadWagons(m, ids, since);
            loadChanges(m, ids);
            loadTransfers(m, ids);
            m.wagons.values().forEach(WagonModel.Wagon::changed);
        }
        loadRoutes(m, extraRoutes);
        loadPoints(m.stations, "station");
        loadPoints(m.depots, "depot");
        loadPoints(m.yards, "yard");
        if (me != null) {
            loadRights(m, me);
        }
        return m;
    }

    private void loadWagons(WagonModel m, List<Long> ids, OffsetDateTime since) throws Exception {
        List<DbRec> recs = db.loadSql(WagonModelSql.wagons(), Map.of("wagons", ids));
        for (DbRec r : recs) {
            m.wagons.put(r.getLong("id"), new WagonModel.Wagon(r));
        }
        if (since != null) {
            for (DbRec r : db.loadSql(WagonModelSql.locations(), Map.of("wagons", ids, "since", since))) {
                m.wagon(r.getLong("wagon")).locations.add(new WagonModel.Location(r.getDateTimeTZ("dbeg"),
                        r.getDateTimeTZ("dend"), r.getLong("location_type"), r.getLong("place")));
            }
        }
        for (DbRec r : recs) {
            if (r.get("dbeg_location") != null) {
                m.wagon(r.getLong("id")).locations.add(new WagonModel.Location(r.getDateTimeTZ("dbeg_location"), null,
                        r.getLong("location_type"), r.getLong("place")));
            }
        }
    }

    private void loadChanges(WagonModel m, List<Long> ids) throws Exception {
        for (DbRec r : db.loadSql(WagonModelSql.changes(), Map.of("wagons", ids, "fact", TripRouteWagonKind.FACT,
                "waiting", TripRouteWagonPlanStatus.WAITING, "types", CHANGE_TYPES))) {
            add(m.wagon(r.getLong("wagon")), changeEvent(r));
        }
    }

    private void loadTransfers(WagonModel m, List<Long> ids) throws Exception {
        for (DbRec r : db.loadSql(WagonModelSql.transfers(), Map.of("wagons", ids, "fact", TransferKind.FACT,
                "waiting", TransferPlanStatus.WAITING,
                "statuses", List.of(TransferStatus.PENDING, TransferStatus.DONE)))) {
            WagonModel.Wagon w = m.wagon(r.getLong("wagon"));
            add(w, transferEvent(r));
            if (r.get("transfer_status_type") != null
                    && r.getLong("transfer_status_type") == TransferStatus.PENDING) {
                w.pendingAct = r.get("number") == null ? "" : r.getString("number");
                w.pendingWithProperty = (Boolean) r.get("with_property");
            }
        }
    }

    private static void add(WagonModel.Wagon w, WagonModel.Event e) {
        // вагон без wagon_info в расчёт не входит
        if (w != null) {
            (e.fact() ? w.facts : w.plans).add(e);
        }
    }

    /** Прицепка или отцепка по записи журнала состава с полями её вагона и place_station. */
    static WagonModel.Event changeEvent(DbRec r) {
        long id = r.getLong("id");
        return new WagonModel.Event(id, id, r.getInt("change_type") == TripRouteWagonChangeType.ATTACH
                ? WagonLocationCause.ATTACH : WagonLocationCause.DETACH,
                r.getInt("kind") == TripRouteWagonKind.FACT, r.getDateTimeTZ("dt"), r.getLong("trip_route"),
                r.getLong("route_station"), r.getLong("place_station"), null, null,
                r.getLong("trip_route_wagon_change_plan"), r.get("wagon_location") != null);
    }

    /** Передача по записи transfer_wagon. */
    static WagonModel.Event transferEvent(DbRec r) {
        long id = r.getLong("id");
        boolean fact = r.getLong("kind") == TransferKind.FACT;
        OffsetDateTime dt = fact && r.get("received_dt") != null ? r.getDateTimeTZ("received_dt")
                : r.getDateTimeTZ("dt");
        return new WagonModel.Event(id, id, WagonLocationCause.TRANSFER, fact, dt, null, null, null,
                TransferService.from(r), TransferService.to(r), r.getLong("transfer_wagon_plan"),
                fact && r.getLong("transfer_status_type") == TransferStatus.DONE);
    }

    private void loadRoutes(WagonModel m, Collection<Long> extraRoutes) throws Exception {
        List<Long> ids = Stream.concat(m.wagons.values().stream()
                        .flatMap(w -> Stream.concat(w.facts.stream(), w.plans.stream()))
                        .map(WagonModel.Event::tripRoute), extraRoutes.stream())
                .filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return;
        }
        for (DbRec r : db.loadSql(WagonModelSql.routes(), Map.of("ids", ids, "fact", TripRouteWagonKind.FACT))) {
            m.routes.put(r.getLong("id"), new WagonModel.Route(r));
        }
        // расписание нужно только действующим маршрутам рейса и маршрутам рейса операций
        List<WagonModel.Route> scheduled = m.routes.values().stream()
                .filter(r -> r.active() || extraRoutes.contains(r.id)).toList();
        List<Long> routes = scheduled.stream().map(r -> r.rec.getLong("route")).distinct().toList();
        if (routes.isEmpty()) {
            return;
        }
        Map<Long, List<DbRec>> stations = UtDb.collectGroupBy_records(
                db.loadList("route_station", Map.of("route", routes)), "route");
        for (WagonModel.Route r : scheduled) {
            addStops(r, stations.getOrDefault(r.rec.getLong("route"), List.of()));
        }
    }

    private static void addStops(WagonModel.Route route, List<DbRec> recs) {
        List<DbRec> all = recs.stream().sorted(Comparator.comparingInt(r -> r.getInt("seq"))).toList();
        List<Integer> minutes = RouteService.stationMinutes(all);
        for (int i = 0; i < all.size(); i++) {
            DbRec rs = all.get(i);
            OffsetDateTime dt = route.planned.plusMinutes(minutes.get(i));
            boolean stands = i > 0 && rs.get("arrival_min") != null && rs.get("departure_min") != null;
            OffsetDateTime from = stands
                    ? dt.minusMinutes(Math.floorMod(rs.getInt("departure_min") - rs.getInt("arrival_min"), 1440)) : dt;
            route.stops.add(new WagonModel.Stop(rs.getLong("id"), rs.getLong("station"), i,
                    rs.getBoolean("have_stop"), from, dt));
        }
    }

    private void loadPoints(Map<Long, WagonModel.Point> res, String table) throws Exception {
        for (DbRec r : db.loadList(table, Map.of())) {
            res.put(r.getLong("id"), new WagonModel.Point(r.getString("name"), r.getLong("section")));
        }
    }

    /** Права сотрудника на состав маршрутов рейса. */
    private void loadRights(WagonModel m, CurrentUser me) throws Exception {
        boolean planner = me.hasRole(RoleType.WAGON_PLANNER) || me.hasRole(RoleType.ADMIN);
        Set<Long> own = new HashSet<>();
        List<WagonModel.Route> routes = m.routes.values().stream().filter(r -> !r.stops.isEmpty()).toList();
        if (!planner && !routes.isEmpty()) {
            db.loadSql(WagonModelSql.dutyTrips(), Map.of("trips", routes.stream().map(r -> r.trip).distinct().toList(),
                    "usr", me.id(), "duty", CrewDuty.LNP)).forEach(r -> own.add(r.getLong("trip")));
        }
        for (WagonModel.Route r : routes) {
            boolean chief = own.contains(r.trip);
            boolean master = me.hasRole(RoleType.MASTER) && me.section() != null && r.stops.stream()
                    .anyMatch(s -> s.haveStop() && m.stations.get(s.station()) != null
                            && me.section().equals(m.stations.get(s.station()).section()));
            r.rights = RouteRights.of(planner, chief, master, r.inProgress());
        }
    }
}
