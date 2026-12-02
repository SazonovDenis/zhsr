package kz.zhsr.app.service.equip;

import kz.zhsr.app.dto.common.ListSort;
import kz.zhsr.app.dto.equip.EquipListFilter;
import kz.zhsr.app.service.SqlQuery;
import kz.zhsr.app.service.SqlWhere;

import java.util.Map;

/**
 * SQL описей экипировки ({@link EquipService}): запросы с соединениями, подсчётом и порядком, которые не покрываются
 * методами Db. Логики здесь нет.
 */
final class EquipSql {

    private EquipSql() {
    }

    /**
     * Строка описи: поля описи и число нарушений. Вагон соединён для поиска по номеру.
     */
    private static final String SELECT = """
            select equip_list.id, equip_list.equip_list_template, equip_list.wagon, equip_list.trip,
                   equip_list.created_by_usr, equip_list.created_dt, equip_list.completed_dt, equip_list.repair_request,
                   (select count(*) from equip_list_value
                    where equip_list_value.equip_list = equip_list.id and equip_list_value.violation) as violation_count
            from equip_list
            join wagon on wagon.id = equip_list.wagon
            """;

    /**
     * Поле строки -> выражение сортировки.
     */
    private static final Map<String, String> SORT = Map.of(
            "createdDt", "equip_list.created_dt",
            "wagon", "wagon.number",
            "createdByUsr", "(select usr.full_name from usr where usr.id = equip_list.created_by_usr)"
    );

    /**
     * Описи по фильтру (Ф-ЭКП-03); по умолчанию сначала новые.
     */
    static SqlQuery list(EquipListFilter filter, ListSort sort) {
        SqlWhere where = new SqlWhere();
        if (filter.template() != null) {
            where.add("equip_list.equip_list_template = :template", "template", filter.template());
        }
        if (filter.wagon() != null) {
            where.add("equip_list.wagon = :wagon", "wagon", filter.wagon());
        }
        if (filter.wagons() != null && !filter.wagons().isEmpty()) {
            where.add("equip_list.wagon = any(:wagons)", "wagons", filter.wagons());
        }
        if (filter.query() != null && !filter.query().isBlank()) {
            where.add("strpos(wagon.number, :query) > 0", "query", filter.query().trim());
        }
        if (filter.from() != null) {
            where.add("equip_list.created_dt >= :from", "from", filter.from());
        }
        if (filter.to() != null) {
            where.add("equip_list.created_dt < :toNext", "toNext", filter.to().plusDays(1));
        }
        return where.query(SELECT, sort.orderBy(SORT, "equip_list.created_dt desc, equip_list.id desc"));
    }

    /**
     * Одна опись. Параметр: id.
     */
    static String one() {
        return SELECT + "where equip_list.id = :id";
    }

    /**
     * Последняя опись вагона по шаблону, кроме описи exclude. Параметры: wagon, template, exclude (0 - не исключать).
     * Колонка id; строк нет - описей не было.
     */
    static String last() {
        return """
                select equip_list.id
                from equip_list
                where equip_list.wagon = :wagon and equip_list.equip_list_template = :template
                  and equip_list.id <> :exclude
                order by equip_list.completed_dt desc, equip_list.id desc
                limit 1
                """;
    }

    /**
     * Удалить фото заявок, которые ссылаются на файл. Параметр: key (storage_key).
     */
    static String deleteRequestPhotos() {
        return "delete from repair_request_photo where storage_key = :key";
    }

    /**
     * Последняя опись каждого вагона по каждому шаблону и число позиций в недостаче (фактическое количество меньше
     * требуемого); отбор последней и недостачи - как в готовности рейса (TripReadinessLoader). Параметры wagons и at: только описи, завершённые не позже
     * этого момента (null - все).
     */
    static String shortages() {
        return """
                select equip_list.id, equip_list.equip_list_template, equip_list.wagon, equip_list.created_dt,
                       (select count(*) from equip_list_value
                        where equip_list_value.equip_list = equip_list.id
                          and equip_list_value.quantity_required is not null
                          and equip_list_value.quantity_actual < equip_list_value.quantity_required) as shortage_count
                from equip_list
                join equip_list_template on equip_list_template.id = equip_list.equip_list_template
                where equip_list.wagon = any(:wagons)
                  and equip_list.id = (select last.id from equip_list as last
                                       where last.wagon = equip_list.wagon
                                         and last.equip_list_template = equip_list.equip_list_template
                                         and (cast(:at as timestamptz) is null
                                              or last.completed_dt <= cast(:at as timestamptz))
                                       order by last.completed_dt desc, last.id desc
                                       limit 1)
                order by equip_list.wagon, equip_list_template.sort_order, equip_list_template.text_ru
                """;
    }

    /** Последняя опись вагона: id, по времени составления. Параметр wagon. */
    static String lastOfWagon() {
        return """
                select equip_list.id
                from equip_list
                where equip_list.wagon = :wagon
                order by equip_list.created_dt desc, equip_list.id desc
                limit 1
                """;
    }

}
