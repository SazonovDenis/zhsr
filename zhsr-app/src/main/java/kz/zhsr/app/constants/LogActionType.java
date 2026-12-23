package kz.zhsr.app.constants;

/**
 * Что сделал сотрудник: значения log_action.action_type.
 */
public final class LogActionType {

    /**
     * Действие без своего вида.
     */
    public static final int OTHER = 1;

    /**
     * Создан рейс.
     */
    public static final int TRIP_CREATE = 2;

    /**
     * Исправлен рейс.
     */
    public static final int TRIP_UPDATE = 3;

    /**
     * Удалён рейс.
     */
    public static final int TRIP_DELETE = 4;

    /**
     * Отменён рейс целиком.
     */
    public static final int TRIP_CANCEL = 5;

    /**
     * Отменён маршрут рейса.
     */
    public static final int TRIP_ROUTE_CANCEL = 6;

    /**
     * Отмечено отправление маршрута рейса.
     */
    public static final int DEPART = 7;

    /**
     * Отмечено прибытие маршрута рейса.
     */
    public static final int ARRIVE = 8;

    /**
     * Исправлено время отправления или прибытия.
     */
    public static final int MARK_EDIT = 9;

    /**
     * Отменена отметка отправления или прибытия.
     */
    public static final int MARK_CANCEL = 10;

    /**
     * Сменены ответственные за вагоны.
     */
    public static final int RESPONSIBLES = 11;

    /**
     * Изменена бригада рейса.
     */
    public static final int CREW = 12;

    /**
     * Прицеплены вагоны или запланирована прицепка.
     */
    public static final int ATTACH = 13;

    /**
     * Отцеплены вагоны или запланирована отцепка.
     */
    public static final int DETACH = 14;

    /**
     * Изменены порядок и нумерация вагонов.
     */
    public static final int SEQ_NUM = 15;

    /**
     * Отмечено выполнение плана.
     */
    public static final int PLAN_MARK = 16;

    /**
     * Исправлена запись журнала состава.
     */
    public static final int CHANGE_EDIT = 17;

    /**
     * Отменён план.
     */
    public static final int PLAN_CANCEL = 18;

    /**
     * Возвращён отменённый план.
     */
    public static final int PLAN_RESTORE = 19;

    /**
     * Удалён ошибочный факт.
     */
    public static final int FACT_DELETE = 20;

    /**
     * Оформлена передача вагонов.
     */
    public static final int TRANSFER = 21;

    /**
     * Передача вагонов принята, отклонена или приём отменён.
     */
    public static final int TRANSFER_RECEIVE = 22;

    /**
     * Отменена передача вагонов.
     */
    public static final int TRANSFER_CANCEL = 23;

    /**
     * Вагон введён или исправлен вручную.
     */
    public static final int WAGON_EDIT = 24;

    /**
     * Возвращён отменённый рейс.
     */
    public static final int TRIP_RESTORE = 25;

    /**
     * Возвращён отменённый маршрут рейса.
     */
    public static final int TRIP_ROUTE_RESTORE = 26;

    private LogActionType() {
    }

}
