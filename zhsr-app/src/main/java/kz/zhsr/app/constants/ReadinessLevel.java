package kz.zhsr.app.constants;

/**
 * Уровень пункта готовности. Вычисляется, в БД не хранится.
 */
public final class ReadinessLevel {

    /** Проблемы нет. */
    public static final int OK = 1;

    /** Есть проблема, её можно устранить. */
    public static final int PROBLEM = 2;

    /** Неустранимая проблема. */
    public static final int CRITICAL = 3;

    private ReadinessLevel() {
    }

}
