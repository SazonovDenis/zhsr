package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kiscore.utils.UtCnv;
import kz.kis.kisdbtools.repository.Db;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * Пробег вагона. Участок пробега (wagon_run) - путь вагона в маршруте рейса от начальной станции маршрута или
 * остановки прицепки до конечной станции или остановки отцепки, км - разность route_station.km. Участок вносят
 * прибытие маршрута рейса и отцепка в пути, удаляет их отмена. Участок ссылается на маршрут рейса и на факт прицепки, с
 * которого участие вагона в маршруте рейса началось. Общий пробег (wagon_info.run_km) - пробег на момент ввода
 * (wagon.initial_run_km) плюс сумма участков; пересчитывается заново, а не прибавлением.
 */
@Service
public class WagonRun {

    private final Db db;
    private final TripRouteJournalStore journalStore;

    public WagonRun(Db db, TripRouteJournalStore journalStore) {
        this.journalStore = journalStore;
        this.db = db;
    }

    /**
     * Внести участок пробега вагона в маршруте рейса и пересчитать общий пробег. Вызывается внутри транзакции.
     *
     * @param attach       факт прицепки участия вагона в маршруте рейса (trip_route_wagon_change.id); прицепка на
     *                     остановке в пути - участок от её остановки, иначе - от начальной станции маршрута
     * @param routeStation остановка отцепки; null - конечная станция маршрута (прибытие)
     */
    public void addSegment(long tripRoute, long attach, Long routeStation) throws Exception {
        DbRec tripRouteRec = db.loadRec("trip_route", tripRoute);
        DbRec ends = db.loadSqlRec(routeEnds(), Map.of("route", tripRouteRec.getLong("route")));
        int from = UtCnv.toInt(ends.get("first_km"));
        DbRec change = journalStore.load(attach);
        Long changeTripRoute = change.getLong("trip_route");
        if (changeTripRoute != null && changeTripRoute == tripRoute && change.get("route_station") != null) {
            from = db.loadRec("route_station", change.getLong("route_station")).getInt("km");
        }
        int to = routeStation == null ? UtCnv.toInt(ends.get("last_km"))
                : db.loadRec("route_station", routeStation).getInt("km");
        long wagon = change.getLong("wagon");
        db.insertRec("wagon_run", Map.of("wagon", wagon, "trip_route", tripRoute, "trip_route_wagon_change", attach,
                "km", Math.max(0, to - from)));
        recalc(wagon);
    }

    /**
     * Удалить участок пробега вагона в маршруте рейса и пересчитать общий пробег. Вызывается внутри транзакции.
     *
     * @param attach факт прицепки участия вагона в маршруте рейса (trip_route_wagon_change.id)
     */
    public void removeSegment(long tripRoute, long attach) throws Exception {
        DbRec run = db.loadRec("wagon_run", Map.of("trip_route", tripRoute, "trip_route_wagon_change", attach));
        if (run != null) {
            db.deleteRec("wagon_run", run.getLong("id"));
            recalc(run.getLong("wagon"));
        }
    }

    /**
     * Пересчитать общий пробег вагона. Вызывается внутри транзакции.
     */
    public void recalc(long wagon) throws Exception {
        db.execSql(WagonSql.updateRunKm(), Map.of("wagon", wagon));
    }

    /** Крайние км маршрута. Параметр route. */
    private static String routeEnds() {
        return """
                select min(route_station.km) as first_km, max(route_station.km) as last_km
                from route_station
                where route_station.route = :route
                """;
    }

}
