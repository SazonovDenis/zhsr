package kz.zhsr.app.constants;

/**
 * Пометки (теги) шаблонов чек-листов (check_list_template.code): по ним Система отличает проверки рейса и чек-листы,
 * которые обнуляет передача без имущества. У шаблона может быть несколько пометок через запятую, например
 * {@code transfer-act:check-list,trip-check:equipment}; пробелы вокруг запятых не учитываются. Пометки не уникальны;
 * шаблон без пометки - обычный чек-лист. Сравнивать пометку только через {@link #has} (в SQL - {@link
 * kz.zhsr.app.service.TagSql#has}), не через равенство.
 */
public final class CheckTemplateCode {

    /**
     * Чек-лист, который обнуляет передача вагона без имущества (Ф-АКТ-02): Система составляет по шаблону чек-лист с
     * нулевыми количествами числовых пунктов.
     */
    public static final String TRANSFER_ZERO = "transfer-act:check-list";

    /**
     * Опись экипировки вагона: шаблоны «Экипировка (Приказ №545)», «Опись имущества». Роли - {@link
     * kz.zhsr.app.service.check.CheckRights#EQUIP}; готовность рейса и журнал вагона считают недостачу по ним.
     */
    public static final String EQUIPMENT = "trip-check:equipment";

    /** Медосмотр члена бригады. */
    public static final String MEDICAL = "trip-check:medical";

    /** Инструктаж члена бригады. */
    public static final String BRIEFING = "trip-check:briefing";

    private CheckTemplateCode() {
    }

    /**
     * Есть ли у пометок шаблона пометка tag.
     *
     * @param code пометки шаблона через запятую; null - без пометок
     */
    public static boolean has(String code, String tag) {
        if (code == null) {
            return false;
        }
        for (String part : code.split(",")) {
            if (part.trim().equals(tag)) {
                return true;
            }
        }
        return false;
    }

}
