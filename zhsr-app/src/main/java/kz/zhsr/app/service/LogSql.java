package kz.zhsr.app.service;

/**
 * SQL истории действий (log_*).
 */
final class LogSql {

    private LogSql() {
    }

    /**
     * Кто и когда сделал с записями таблицы table изменение вида changeType, по времени. Поля: запись (по имени таблицы),
     * log_action, usr, dt. Параметры: ids, changeType.
     */
    static String authors(String table) {
        return """
                select log_%1$s.%1$s, log_%1$s.log_action, log_action.usr, log_action.dt
                from log_%1$s
                join log_action on log_action.id = log_%1$s.log_action
                where log_%1$s.%1$s = any(:ids) and log_%1$s.change_type = :changeType
                order by log_action.dt, log_action.id
                """.formatted(table);
    }
}
