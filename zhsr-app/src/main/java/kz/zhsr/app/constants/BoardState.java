package kz.zhsr.app.constants;

/**
 * Состояние поезда в строке табло станции.
 */
public final class BoardState {

    /** Поезд ожидается на начальной станции: посадка ещё не началась. */
    public static final int SCHEDULED = 1;

    /** Посадка: с начальной станции поезд отправляется меньше чем через {@code BOARDING_MIN} минут. */
    public static final int BOARDING = 2;

    /** Поезд стоит на станции (табло прибытия), либо состав подан (табло отправления). */
    public static final int PRESENT = 3;

    /** Событие табло случилось: поезд отправился (табло отправления) или прибыл (табло прибытия). */
    public static final int DONE = 4;

    /** Рейс отменён. */
    public static final int CANCELLED = 5;

    /** Поезд прибывает на транзитную станцию: до неё ещё не дошёл. */
    public static final int ARRIVING = 6;

    /** Поезд оборотного рейса уже отправился с этой станции и вернётся на неё. */
    public static final int RETURNING = 7;

    /** За сколько минут до отправления с начальной станции начинается посадка. */
    public static final int BOARDING_MIN = 30;

    private BoardState() {
    }

}
