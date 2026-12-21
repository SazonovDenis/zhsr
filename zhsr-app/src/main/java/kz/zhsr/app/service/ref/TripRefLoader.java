package kz.zhsr.app.service.ref;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.ref.RefLoader;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.dto.ref.TripRef;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Рейс: номера маршрутов рейса и плановое отправление.
 */
@Component
class TripRefLoader extends RefLoader<TripRef> {

    private final Db db;

    TripRefLoader(Db db) {
        this.db = db;
    }

    @Override
    public Class<TripRef> refClass() {
        return TripRef.class;
    }

    @Override
    protected List<DbRec> loadBlock(List<Long> ids) throws Exception {
        return db.loadSql(trips(), Map.of("ids", ids));
    }

    @Override
    protected void fill(TripRef ref, DbRec rec) {
        ref.setRouteNumbers(rec.getString("route_numbers"));
        ref.setPlannedDt(rec.getDateTimeTZ("planned_dt"));
    }

    private static String trips() {
        return """
                select trip.id, trip.planned_dt, %s as route_numbers
                from trip
                where trip.id = any(:ids)
                """.formatted(TripRefSql.ROUTE_NUMBERS);
    }

}
