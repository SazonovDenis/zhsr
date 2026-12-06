package kz.zhsr.app.service;

/**
 * SQL пометок (тегов) справочника: в колонке несколько пометок через запятую, например
 * {@code transfer-act:check-list,trip-check:equipment} (см. {@link kz.zhsr.app.constants.CheckTemplateCode}).
 */
public final class TagSql {

    private TagSql() {
    }

    /**
     * Условие: среди пометок колонки column есть пометка из параметра param. Пробелы не учитываются; пустая колонка -
     * условие ложно (не null).
     *
     * @param column колонка с пометками, например check_list_template.code
     * @param param  имя параметра запроса с пометкой, без двоеточия
     */
    public static String has(String column, String param) {
        // пробелы по краям: условие ставится вплотную к тексту запроса, в том числе после текстового блока, у которого
        // пробел в конце строки отбрасывается
        return " :" + param + " = any(string_to_array(replace(coalesce(" + column + ", ''), ' ', ''), ',')) ";
    }
}
