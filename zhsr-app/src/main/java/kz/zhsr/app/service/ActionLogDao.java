package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.repository.Db;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Таблицы истории действий log_*: запись и чтение. Что считать одним действием и как складывать изменения одной записи,
 * решает {@link ActionLog}; другие классы к таблицам log_* не обращаются.
 * <p>
 * Параметр table - рабочая таблица, записи которой изменены; строки её истории - в таблице log_{table}.
 */
@Component
class ActionLogDao {

    private final Db db;

    ActionLogDao(Db db) {
        this.db = db;
    }

    /** Записать действие; возвращает log_action.id. */
    long insertAction(long usr, OffsetDateTime dt, int actionType, String comment) throws Exception {
        Map<String, Object> values = new HashMap<>();
        values.put("usr", usr);
        values.put("dt", dt);
        values.put("action_type", actionType);
        values.put("comment", comment);
        return db.insertRec("log_action", values);
    }

    void updateComment(long action, String comment) throws Exception {
        db.updateRec("log_action", Map.of("id", action, "comment", comment));
    }

    /** Записать, что действие action изменило запись rec таблицы table; возвращает id строки истории. */
    long insertItem(String table, long action, long rec, int changeType) throws Exception {
        return db.insertRec("log_" + table, Map.of("log_action", action, table, rec, "change_type", changeType));
    }

    void updateItem(String table, long item, int changeType) throws Exception {
        db.updateRec("log_" + table, Map.of("id", item, "change_type", changeType));
    }

    /** Кто и когда последним сделал с записями recs изменение вида changeType: запись - автор. */
    Map<Long, ActionLog.Author> authors(String table, Collection<Long> recs, int changeType) throws Exception {
        Map<Long, ActionLog.Author> res = new HashMap<>();
        if (recs.isEmpty()) {
            return res;
        }
        for (DbRec r : db.loadSql(LogSql.authors(table), Map.of("ids", List.copyOf(recs), "changeType", changeType))) {
            res.put(r.getLong(table),
                    new ActionLog.Author(r.getLong("log_action"), r.getLong("usr"), r.getDateTimeTZ("dt")));
        }
        return res;
    }

    /** Записи таблицы table, с которыми действие action сделало изменение вида changeType. */
    List<Long> records(String table, long action, int changeType) throws Exception {
        return db.loadList("log_" + table, Map.of("log_action", action, "change_type", changeType)).stream()
                .map(r -> r.getLong(table)).toList();
    }
}
