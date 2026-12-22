package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.repository.Db;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Запись рассчитанного в памяти состояния (участие вагонов в маршруте рейса и в поезде): в таблице меняется только
 * разница между прежними и новыми записями.
 */
final class StateRows {

    /** Запись, у которой изменился конец. */
    private record Moved(long id, OffsetDateTime dend) {
    }

    private StateRows() {
    }

    /**
     * Заменить записи таблицы old на rows. Одинаковые записи - с равными полями keys и dbeg. Порядок - удаление,
     * сокращение, продление, вставка: записи вагона не пересекаются и в промежутке.
     *
     * @param old  прежние записи таблицы: id, dbeg, dend, keys
     * @param rows новые записи: все поля, кроме id
     */
    static void write(Db db, String table, List<DbRec> old, List<Map<String, Object>> rows, List<String> keys)
            throws Exception {
        Map<String, DbRec> left = new HashMap<>();
        old.forEach(r -> left.put(key(r, r.getDateTimeTZ("dbeg"), keys), r));
        List<Moved> shorter = new ArrayList<>();
        List<Moved> longer = new ArrayList<>();
        List<Map<String, Object>> added = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            DbRec same = left.remove(key(row, (OffsetDateTime) row.get("dbeg"), keys));
            if (same == null) {
                added.add(row);
                continue;
            }
            OffsetDateTime was = WagonModel.time(same, "dend");
            OffsetDateTime dend = (OffsetDateTime) row.get("dend");
            if (was == null ? dend == null : dend != null && dend.isEqual(was)) {
                continue;
            }
            boolean cut = dend != null && (was == null || dend.isBefore(was));
            (cut ? shorter : longer).add(new Moved(same.getLong("id"), dend));
        }
        for (DbRec r : left.values()) {
            db.deleteRec(table, r.getLong("id"));
        }
        for (List<Moved> list : List.of(shorter, longer)) {
            for (Moved m : list) {
                Map<String, Object> values = new HashMap<>();
                values.put("id", m.id());
                values.put("dend", m.dend());
                db.updateRec(table, values);
            }
        }
        for (Map<String, Object> row : added) {
            db.insertRec(table, row);
        }
    }

    private static String key(Map<String, Object> row, OffsetDateTime dbeg, List<String> keys) {
        StringBuilder res = new StringBuilder(dbeg.toInstant().toString());
        for (String k : keys) {
            res.append('|').append(row.get(k));
        }
        return res.toString();
    }
}
