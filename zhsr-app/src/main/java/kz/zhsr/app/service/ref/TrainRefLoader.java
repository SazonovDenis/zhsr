package kz.zhsr.app.service.ref;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kiscore.utils.UtDb;
import kz.kis.kisdbtools.ref.RefLoader;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.dto.ref.TrainRef;
import kz.zhsr.core.constants.TripRouteWagonKind;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Поезд: вагоны сейчас по факту - число, первый и последний по порядку последнего маршрута рейса.
 */
@Component
class TrainRefLoader extends RefLoader<TrainRef> {

    private final Db db;

    TrainRefLoader(Db db) {
        this.db = db;
    }

    @Override
    public Class<TrainRef> refClass() {
        return TrainRef.class;
    }

    @Override
    protected List<DbRec> loadBlock(List<Long> ids) throws Exception {
        Map<Long, List<DbRec>> wagons = UtDb.collectGroupBy_records(
                db.loadSql(TrainRefSql.wagons(), Map.of("trains", ids, "fact", TripRouteWagonKind.FACT)), "train");
        List<DbRec> res = new ArrayList<>();
        for (DbRec train : db.loadList("train", Map.of("id", ids))) {
            List<DbRec> list = wagons.getOrDefault(train.getLong("id"), List.of());
            train.put("cnt", list.size());
            train.put("first_number", list.isEmpty() ? null : list.get(0).getString("number"));
            train.put("last_number", list.isEmpty() ? null : list.get(list.size() - 1).getString("number"));
            res.add(train);
        }
        return res;
    }

    @Override
    protected void fill(TrainRef ref, DbRec rec) {
        ref.setCount(rec.getInt("cnt"));
        ref.setFirstNumber(rec.getString("first_number"));
        ref.setLastNumber(rec.getString("last_number"));
    }

}
