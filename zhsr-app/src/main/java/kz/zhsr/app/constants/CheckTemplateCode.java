package kz.zhsr.app.constants;

/**
 * Пометки шаблонов чек-листов (check_list_template.code): по ним Система отличает проверки рейса. Не уникальны; шаблон
 * без пометки - обычный чек-лист.
 */
public final class CheckTemplateCode {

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

}
