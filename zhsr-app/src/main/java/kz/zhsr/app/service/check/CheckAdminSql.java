package kz.zhsr.app.service.check;

/**
 * SQL администрирования чек-листов ({@link CheckAdminService}): запросы, которые не покрываются методами Db. Логики
 * здесь нет.
 */
public final class CheckAdminSql {

    private CheckAdminSql() {
    }

    /**
     * По нормативу чек-листа проверены значения. Параметр: id - check_list_item_norm.id. Колонка used.
     */
    static String checkNormUsed() {
        return """
                select exists(select 1 from check_list_value where check_list_value.check_list_item_norm = :id) as used
                """;
    }

    /**
     * Удалить допустимые варианты ответа нормативов пунктов шаблона чек-листа. Параметр: template.
     */
    static String deleteTemplateNormValues() {
        return """
                delete from check_list_item_norm_value
                where check_list_item_norm_value.check_list_item_norm in (
                    select check_list_item_norm.id
                    from check_list_item_norm
                    join check_list_template_item on check_list_template_item.id = check_list_item_norm.check_list_template_item
                    where check_list_template_item.check_list_template = :template)
                """;
    }

    /**
     * Удалить нормативы пунктов шаблона чек-листа. Параметр: template.
     */
    static String deleteTemplateNorms() {
        return """
                delete from check_list_item_norm
                where check_list_item_norm.check_list_template_item in (
                    select check_list_template_item.id
                    from check_list_template_item
                    where check_list_template_item.check_list_template = :template)
                """;
    }

    /**
     * Удалить допустимые варианты ответа нормативов пункта чек-листа. Параметр: item.
     */
    static String deleteItemNormValues() {
        return """
                delete from check_list_item_norm_value
                where check_list_item_norm_value.check_list_item_norm in (
                    select check_list_item_norm.id
                    from check_list_item_norm
                    where check_list_item_norm.check_list_template_item = :item)
                """;
    }

}
