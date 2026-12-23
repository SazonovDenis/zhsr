package kz.zhsr.app.constants;

/**
 * Что действие сделало с записью: значения change_type таблиц log_trip_route, log_trip_route_wagon_change,
 * log_wagon_responsible.
 */
public final class LogChangeType {

    /**
     * Создана.
     */
    public static final int CREATED = 1;

    /**
     * Изменена.
     */
    public static final int CHANGED = 2;

    /**
     * Отменена.
     */
    public static final int CANCELLED = 3;

    /**
     * Возвращена: отменённый или отработанный план снова ожидает.
     */
    public static final int RESTORED = 4;

    /**
     * План отработан фактом.
     */
    public static final int DONE = 5;

    /**
     * Отмечено отправление маршрута рейса.
     */
    public static final int DEPARTED = 6;

    /**
     * Отмечено прибытие маршрута рейса.
     */
    public static final int ARRIVED = 7;

    private LogChangeType() {
    }

}
