package kz.zhsr.app.constants;

/**
 * Уровень пункта готовности. Вычисляется, в БД не хранится.
 */
public final class ReadinessLevel {

    /** Проблемы нет. */
    public static final int OK = 1;

    /** Есть проблема, которая не мешает отправлению. */
    public static final int PROBLEM = 2;

    /** Проблема, из-за которой рейс не может отправиться. */
    public static final int CRITICAL = 3;

    private ReadinessLevel() {
    }

}
