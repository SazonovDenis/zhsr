package kz.zhsr.app.service.ref;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.ref.RefLoader;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.dto.ref.TripRouteRef;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Маршрут рейса: рейс, порядок, номер и название маршрута, плановое отправление, номера маршрутов рейса.
 */
@Component
class TripRouteRefLoader extends RefLoader<TripRouteRef> {

    private final Db db;

    TripRouteRefLoader(Db db) {
        this.db = db;
    }

    @Override
    public Class<TripRouteRef> refClass() {
        return TripRouteRef.class;
    }

    @Override
    protected List<DbRec> loadBlock(List<Long> ids) throws Exception {
        return db.loadSql(tripRoutes(), Map.of("ids", ids));
    }

    @Override
    protected void fill(TripRouteRef ref, DbRec rec) {
        ref.setTrip(rec.getLong("trip"));
        ref.setSeq(rec.getInt("seq"));
        ref.setRouteNumber(rec.getString("route_number"));
        ref.setName(rec.getString("name"));
        ref.setPlannedDt(rec.getDateTimeTZ("planned_dt"));
        ref.setRouteNumbers(rec.getString("route_numbers"));
    }

    private static String tripRoutes() {
        return """
                select trip_route.id, trip_route.trip, trip_route.seq, route.route_number, route.name,
                       trip_route.planned_dt, %s as route_numbers
                from trip_route
                join route on route.id = trip_route.route
                join trip on trip.id = trip_route.trip
                where trip_route.id = any(:ids)
                """.formatted(TripRefSql.ROUTE_NUMBERS);
    }

}
