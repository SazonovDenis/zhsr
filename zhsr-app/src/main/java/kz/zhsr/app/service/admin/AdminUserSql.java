package kz.zhsr.app.service.admin;

/**
 * SQL редактора сотрудников ({@link AdminUserService}). Строка: id, login, full_name, phone, disabled, change_password,
 * depot, branch и section - текущие (незакрытые) записи usr_relation.
 */
final class AdminUserSql {

    private AdminUserSql() {
    }

    /**
     * Один сотрудник. Параметр: id.
     */
    static String row() {
        return """
                select usr.id, usr.login, usr.full_name, usr.phone, usr.organization, usr.disabled, usr.change_password,
                       usr_relation.depot, usr_relation.branch, usr_relation.section,
                       usr_relation.station, usr_relation.yard
                from usr
                left join usr_relation on usr_relation.usr = usr.id and usr_relation.dend is null
                where usr.id = :id
                """;
    }

}
