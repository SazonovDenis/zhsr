package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kiscore.utils.UtDb;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.core.constants.LocationType;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Журнал расположения сотрудников (usr_location): станция, депо, парк отстоя или рейс. Запись действует с dbeg по dend (не включая); dend
 * пуст - текущая запись. Изменение - закрыть текущую запись и открыть новую. Пополняется отметками отправления и
 * прибытия рейса: бригада рейса едет в рейсе, после прибытия - на станции прибытия или, если принадлежность сотрудника
 * - депо или парк отстоя того же узла, что и станция прибытия, - в этом депо или парке.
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
     * @param tripRoute    маршрут рейса, если locationType - рейс; иначе null
     */
    public void move(List<Long> usrs, OffsetDateTime time, long locationType, Long station, Long tripRoute)
            throws Exception {
        if (usrs.isEmpty()) {
            return;
        }
        db.execSql(UsrLocationSql.closeCurrent(), Map.of("usrs", usrs, "time", time));
        for (Long usr : usrs) {
            insert(usr, time, locationType, station, null, null, tripRoute);
        }
    }

    /**
     * Перевести сотрудников в расположение после прибытия маршрута рейса на станцию station временем time: у сотрудника с
     * принадлежностью депо или парк отстоя, которые в том же узле (участке), что и станция, - это депо или парк; у
     * остальных (принадлежность станция, участок, филиал, депо и парк другого узла) - станция.
     */
    public void arrive(List<Long> usrs, OffsetDateTime time, long station) throws Exception {
        if (usrs.isEmpty()) {
            return;
        }
        db.execSql(UsrLocationSql.closeCurrent(), Map.of("usrs", usrs, "time", time));
        Map<Long, DbRec> homes = UtDb.collectGroupBy_record(
                db.loadSql(UsrLocationSql.arrivalHomes(), Map.of("usrs", usrs, "station", station)), "usr");
        for (Long usr : usrs) {
            DbRec home = homes.get(usr);
            if (home != null && home.getLong("depot") != null) {
                insert(usr, time, LocationType.DEPOT, null, home.getLong("depot"), null, null);
            } else if (home != null && home.getLong("yard") != null) {
                insert(usr, time, LocationType.YARD, null, null, home.getLong("yard"), null);
            } else {
                insert(usr, time, LocationType.STATION, station, null, null, null);
            }
        }
    }

    private void insert(long usr, OffsetDateTime time, long locationType, Long station, Long depot, Long yard,
                        Long tripRoute) throws Exception {
        Map<String, Object> rec = new HashMap<>();
        rec.put("usr", usr);
        rec.put("dbeg", time);
        rec.put("location_type", locationType);
        rec.put("station", station);
        rec.put("depot", depot);
        rec.put("yard", yard);
        rec.put("trip_route", tripRoute);
        db.insertRec("usr_location", rec);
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
