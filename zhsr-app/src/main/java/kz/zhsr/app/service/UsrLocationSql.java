package kz.zhsr.app.service;

/**
 * SQL журнала расположения сотрудников ({@link UsrLocationJournal}).
 */
final class UsrLocationSql {

    private UsrLocationSql() {
    }

    /** Закрыть текущие записи сотрудников временем time. Параметры: usrs, time. */
    static String closeCurrent() {
        return """
                update usr_location set dend = :time
                where usr = any(:usrs) and dend is null and dbeg < :time
                """;
    }

    /**
     * Депо и парк отстоя принадлежности сотрудников, которые в том же узле (участке), что и станция. Поля: usr, depot,
     * yard. Параметры: usrs, station.
     */
    static String arrivalHomes() {
        return """
                select usr_relation.usr, usr_relation.depot, usr_relation.yard
                from usr_relation
                left join depot on depot.id = usr_relation.depot
                left join yard on yard.id = usr_relation.yard
                where usr_relation.dend is null and usr_relation.usr = any(:usrs)
                  and coalesce(depot.section, yard.section) = (select station.section from station where station.id = :station)
                """;
    }

    /** Перенести начало записей сотрудников с from на to. Параметры: usrs, from, to. */
    static String retimeBegin() {
        return """
                update usr_location set dbeg = :to
                where usr = any(:usrs) and dbeg = :from
                """;
    }

    /** Перенести конец записей сотрудников с from на to. Параметры: usrs, from, to. */
    static String retimeEnd() {
        return """
                update usr_location set dend = :to
                where usr = any(:usrs) and dend = :from
                """;
    }

    /** Удалить записи сотрудников, открытые временем time. Параметры: usrs, time. */
    static String deleteOpened() {
        return """
                delete from usr_location
                where usr = any(:usrs) and dbeg = :time
                """;
    }

    /** Снова открыть записи сотрудников, закрытые временем time. Параметры: usrs, time. */
    static String reopenClosed() {
        return """
                update usr_location set dend = null
                where usr = any(:usrs) and dend = :time
                """;
    }

}
