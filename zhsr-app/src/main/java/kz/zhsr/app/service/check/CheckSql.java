package kz.zhsr.app.service.check;

import kz.zhsr.app.dto.check.CheckListFilter;
import kz.zhsr.app.dto.common.ListSort;
import kz.zhsr.app.service.SqlQuery;
import kz.zhsr.app.service.SqlWhere;
import kz.zhsr.app.service.TagSql;

import java.util.Map;

/**
 * SQL чек-листов ({@link CheckService}): запросы с соединениями, подсчётом и порядком, которые не покрываются методами
 * Db. Логики здесь нет.
 */
final class CheckSql {

    private CheckSql() {
    }

    /**
     * Строка проверки: поля чек-листа, число нарушений и созданных заявок. Вагон соединён для поиска по номеру.
     */
    private static final String SELECT = """
            select check_list.id, check_list.check_list_template, check_list.wagon, check_list.trip,
                   check_list.usr, check_list.created_by_usr, check_list.created_dt, check_list.completed_dt,
                   check_list.repair_request,
                   (select count(*) from check_list_value
                    where check_list_value.check_list = check_list.id and check_list_value.violation) as violation_count,
                   (select count(*) from check_list_value
                    where check_list_value.check_list = check_list.id
                      and check_list_value.repair_request is not null)
                   + (case when check_list.repair_request is null then 0 else 1 end) as request_count,
                   (select transfer_act_wagon.transfer_act from transfer_act_check_list
                    join transfer_act_wagon on transfer_act_wagon.id = transfer_act_check_list.transfer_act_wagon
                    where transfer_act_check_list.check_list = check_list.id) as transfer_act
            from check_list
            left join wagon on wagon.id = check_list.wagon
            """;

    /**
     * Поле строки -> выражение сортировки.
     */
    private static final Map<String, String> SORT = Map.of(
            "createdDt", "check_list.created_dt",
            "wagon", "wagon.number",
            "createdByUsr", "(select usr.full_name from usr where usr.id = check_list.created_by_usr)"
    );

    /**
     * Проверки по фильтру (Ф-ЧЕК-04); по умолчанию сначала новые.
     */
    static SqlQuery list(CheckListFilter filter, ListSort sort) {
        SqlWhere where = new SqlWhere();
        if (filter.template() != null) {
            where.add("check_list.check_list_template = :template", "template", filter.template());
        }
        if (filter.code() != null && !filter.code().isBlank()) {
            where.add("check_list.check_list_template in (select check_list_template.id from check_list_template"
                      + " where " + TagSql.has("check_list_template.code", "code") + ")", "code", filter.code().trim());
        }
        if (filter.wagon() != null) {
            where.add("check_list.wagon = :wagon", "wagon", filter.wagon());
        }
        if (filter.trip() != null) {
            where.add("check_list.trip = :trip", "trip", filter.trip());
        }
        if (filter.usr() != null) {
            where.add("check_list.usr = :usr", "usr", filter.usr());
        }
        if (filter.wagons() != null && !filter.wagons().isEmpty()) {
            where.add("check_list.wagon = any(:wagons)", "wagons", filter.wagons());
        }
        if (filter.query() != null && !filter.query().isBlank()) {
            where.add("strpos(wagon.number, :query) > 0", "query", filter.query().trim());
        }
        if (filter.from() != null) {
            where.add("check_list.created_dt >= :from", "from", filter.from());
        }
        if (filter.to() != null) {
            where.add("check_list.created_dt < :toNext", "toNext", filter.to().plusDays(1));
        }
        return where.query(SELECT, sort.orderBy(SORT, "check_list.created_dt desc, check_list.id desc"));
    }

    /**
     * Проверяемые сотрудники: у кого есть чек-листы, по ФИО. Колонка id.
     */
    static String usrs() {
        return """
                select usr.id
                from usr
                where usr.id in (select check_list.usr from check_list where check_list.usr is not null)
                order by usr.full_name, usr.login
                """;
    }

    /**
     * Рейсы, у которых есть чек-листы, и рейс trip (выбранный в фильтре; 0 - нет), сначала поздние по плановому
     * отправлению. Параметр trip. Колонка id.
     */
    static String trips() {
        return """
                select trip.id
                from trip
                where trip.id in (select check_list.trip from check_list where check_list.trip is not null)
                   or trip.id = :trip
                order by trip.planned_dt desc
                """;
    }

    /**
     * Одна проверка. Параметр: id.
     */
    static String one() {
        return SELECT + "where check_list.id = :id";
    }

    /**
     * Последний чек-лист вагона по шаблону, кроме чек-листа exclude. Параметры: wagon, template, exclude (0 - не
     * исключать). Колонка id; строк нет - чек-листов не было.
     */
    static String last() {
        return """
                select check_list.id
                from check_list
                where check_list.wagon = :wagon and check_list.check_list_template = :template
                  and check_list.id <> :exclude
                order by check_list.completed_dt desc, check_list.id desc
                limit 1
                """;
    }

    /**
     * Последний по времени начала чек-лист вагона с шаблонами с пометкой. Параметры: wagon, code. Колонка id.
     */
    static String lastOfWagon() {
        return """
                select check_list.id
                from check_list
                join check_list_template on check_list_template.id = check_list.check_list_template
                where check_list.wagon = :wagon and """ + TagSql.has("check_list_template.code", "code") + """
                order by check_list.created_dt desc, check_list.id desc
                limit 1
                """;
    }

    /**
     * Последний чек-лист каждого вагона по каждому шаблону с пометкой и число чисел ниже нижней границы (недостача);
     * отбор последнего и недостачи - как в готовности рейса (TripReadinessLoader). Параметры: wagons, code, at - только
     * чек-листы, завершённые не позже этого момента (null - все).
     */
    static String shortages() {
        return """
                select check_list.id, check_list.check_list_template, check_list.wagon, check_list.created_dt,
                       (select count(*) from check_list_value
                        where check_list_value.check_list = check_list.id
                          and check_list_value.value_number is not null and check_list_value.num_min is not null
                          and check_list_value.value_number < check_list_value.num_min) as shortage_count
                from check_list
                join check_list_template on check_list_template.id = check_list.check_list_template
                where check_list.wagon = any(:wagons) and """ + TagSql.has("check_list_template.code", "code") + """
                  and check_list.id = (select last.id from check_list as last
                                       where last.wagon = check_list.wagon
                                         and last.check_list_template = check_list.check_list_template
                                         and (cast(:at as timestamptz) is null
                                              or last.completed_dt <= cast(:at as timestamptz))
                                       order by last.completed_dt desc, last.id desc
                                       limit 1)
                order by check_list.wagon, check_list_template.sort_order, check_list_template.text_ru
                """;
    }

    /**
     * Включённые шаблоны с пометкой. Параметр: code. Колонка id.
     */
    static String enabledTemplatesWithTag() {
        return "select check_list_template.id from check_list_template where not check_list_template.disabled and "
               + TagSql.has("check_list_template.code", "code") + " order by check_list_template.sort_order";
    }

    /**
     * Удалить фото заявок, которые ссылаются на файл. Параметр: key (storage_key).
     */
    static String deleteRequestPhotos() {
        return "delete from repair_request_photo where storage_key = :key";
    }

}
