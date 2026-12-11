package kz.zhsr.app.constants;

/**
 * Слой справочника категорий: значения category_type.kind и usr_category.kind. У сотрудника в каждый момент не больше
 * одной категории каждого слоя.
 */
public final class CategoryKind {

    /**
     * Категория проводника.
     */
    public static final int CONDUCTOR = 1;

    /**
     * Категория ЛНП.
     */
    public static final int LNP = 2;

    private CategoryKind() {
    }

}
