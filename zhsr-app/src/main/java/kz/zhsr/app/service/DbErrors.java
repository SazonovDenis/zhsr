package kz.zhsr.app.service;

import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;

/**
 * Ошибки ограничений БД - в ошибки для пользователя ({@link ApiException}): запись с таким значением уже есть, запись
 * используется, значение не проходит проверку.
 */
public final class DbErrors {

    private DbErrors() {
    }

    /**
     * @param e ошибка записи в БД
     * @return ApiException, если причина - нарушенное ограничение; иначе e как есть
     */
    public static Exception translate(Exception e) {
        PSQLException pg = find(e);
        if (pg == null || pg.getSQLState() == null) {
            return e;
        }
        ServerErrorMessage msg = pg.getServerErrorMessage();
        String constraint = msg == null || msg.getConstraint() == null ? null : msg.getConstraint();
        return switch (pg.getSQLState()) {
            case "23505" -> ApiException.conflict(withName("Запись с таким значением уже есть", constraint));
            // на удаляемую запись ссылаются - заготовленное сообщение по имени ключа (FkMessages); иначе ссылка ведёт
            // на несуществующую запись
            case "23503" -> FkUtils.isReferenced(e)
                    ? ApiException.conflict(FkMessages.of(FkUtils.fkName(e)))
                    : ApiException.conflict(withName("Ссылка ведёт на несуществующую запись", constraint));
            case "23514", "23P01" -> ApiException.badRequest(withName("Значение не проходит проверку", constraint));
            case "23502" -> ApiException.badRequest(withName("Не заполнено обязательное поле",
                    msg == null ? null : msg.getColumn()));
            default -> e;
        };
    }

    /** Сообщение с именем ограничения или колонки в скобках: «… ({name})»; имени нет - без скобок. */
    private static Msg withName(String text, String name) {
        return name == null ? Msg.of(text) : Msg.of(text + " ({name})", "name", name);
    }

    private static PSQLException find(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof PSQLException pg) {
                return pg;
            }
        }
        return null;
    }

}
