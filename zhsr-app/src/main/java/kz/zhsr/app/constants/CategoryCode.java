package kz.zhsr.app.constants;

/**
 * Пометки (теги) категорий (category_type.code): в колонке несколько пометок через запятую, пробелы вокруг запятых не
 * учитываются; пометка не уникальна. Сравнивать пометку только через {@link CheckTemplateCode#has} (в SQL - {@link
 * kz.zhsr.app.service.TagSql#has}), не через равенство.
 */
public final class CategoryCode {

    /**
     * Старший проводник: подходит для назначения на хвостовые вагоны.
     */
    public static final String SENIOR = "category:senior";

    private CategoryCode() {
    }

}
