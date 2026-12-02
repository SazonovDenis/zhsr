package kz.zhsr.app.service;

import kz.kis.kisdbtools.repository.Db;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Журнал расположения сотрудников (usr_location): станция или рейс. Запись действует с dbeg по dend (не включая); dend
 * пуст - текущая запись. Изменение - закрыть текущую запись и открыть новую. Пополняется отметками отправления и
 * прибытия рейса: бригада рейса едет в рейсе, после прибытия - на станции прибытия.
 */
@Component
public class UsrLocationJournal {

    private final Db db;

    public UsrLocationJournal(Db db) {
        this.db = db;
    }

    /**
     * Перевести сотрудников в новое расположение временем time.
     *
     * @param locationType LocationType.STATION или LocationType.TRIP
     * @param station      станция, если locationType - станция; иначе null
     * @param trip         рейс, если locationType - рейс; иначе null
     */
    public void move(List<Long> usrs, OffsetDateTime time, long locationType, Long station, Long trip)
            throws Exception {
        if (usrs.isEmpty()) {
            return;
        }
        db.execSql(UsrLocationSql.closeCurrent(), Map.of("usrs", usrs, "time", time));
        for (Long usr : usrs) {
            Map<String, Object> rec = new HashMap<>();
            rec.put("usr", usr);
            rec.put("dbeg", time);
            rec.put("location_type", locationType);
            rec.put("station", station);
            rec.put("trip", trip);
            db.insertRec("usr_location", rec);
        }
    }

    /** Исправить время перевода сотрудников: записи, начатые и закрытые временем from, переносятся на to. */
    public void retime(List<Long> usrs, OffsetDateTime from, OffsetDateTime to) throws Exception {
        if (usrs.isEmpty()) {
            return;
        }
        Map<String, Object> params = Map.of("usrs", usrs, "from", from, "to", to);
        db.execSql(UsrLocationSql.retimeBegin(), params);
        db.execSql(UsrLocationSql.retimeEnd(), params);
    }

    /** Отменить перевод сотрудников временем time: открытые им записи удаляются, прежние снова текущие. */
    public void undo(List<Long> usrs, OffsetDateTime time) throws Exception {
        if (usrs.isEmpty()) {
            return;
        }
        Map<String, Object> params = Map.of("usrs", usrs, "time", time);
        db.execSql(UsrLocationSql.deleteOpened(), params);
        db.execSql(UsrLocationSql.reopenClosed(), params);
    }

}
