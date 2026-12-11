package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.repository.Db;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Текущие категории сотрудников (usr_category). Слой записи (CategoryKind) - category_type.kind её категории; у
 * сотрудника не больше одной текущей категории каждого слоя, это проверяет БД.
 */
public final class UsrCategories {

    private UsrCategories() {
    }

    /**
     * Текущие (незакрытые) категории сотрудников: слой -> сотрудник -> id категории.
     */
    public static Map<Integer, Map<Long, Long>> current(Db db, List<Long> usrs) throws Exception {
        Map<String, Object> open = new HashMap<>();
        open.put("usr", usrs);
        open.put("dend", null);
        List<DbRec> recs = db.loadList("usr_category", open);
        Map<Long, Integer> kinds = kinds(db, recs);
        Map<Integer, Map<Long, Long>> res = new HashMap<>();
        for (DbRec r : recs) {
            res.computeIfAbsent(kinds.get(r.getLong("category_type")), k -> new HashMap<>())
                    .put(r.getLong("usr"), r.getLong("category_type"));
        }
        return res;
    }

    /**
     * Текущая запись usr_category сотрудника в слое kind; null - категории слоя нет.
     */
    public static DbRec currentRec(Db db, long usr, int kind) throws Exception {
        Map<String, Object> open = new HashMap<>();
        open.put("usr", usr);
        open.put("dend", null);
        List<DbRec> recs = db.loadList("usr_category", open);
        Map<Long, Integer> kinds = kinds(db, recs);
        for (DbRec r : recs) {
            if (kinds.get(r.getLong("category_type")) == kind) {
                return r;
            }
        }
        return null;
    }

    private static Map<Long, Integer> kinds(Db db, List<DbRec> recs) throws Exception {
        List<Long> ids = recs.stream().map(r -> r.getLong("category_type")).distinct().toList();
        Map<Long, Integer> res = new HashMap<>();
        if (!ids.isEmpty()) {
            for (DbRec r : db.loadList("category_type", Map.of("id", ids))) {
                res.put(r.getLong("id"), r.getInt("kind"));
            }
        }
        return res;
    }

}
