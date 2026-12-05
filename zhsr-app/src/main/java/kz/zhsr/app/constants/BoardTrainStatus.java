package kz.zhsr.app.constants;

/**
 * Состояние поезда для цвета на табло и карте.
 */
public final class BoardTrainStatus {

    /** Ещё не отправился (или рейс отменён). */
    public static final int WAITING = 1;

    /** Посадка: до отправления с начальной станции меньше {@code BoardState.BOARDING_MIN} минут. */
    public static final int BOARDING = 2;

    /** Движется с опозданием не меньше {@code LATE_MIN} минут. */
    public static final int LATE = 3;

    /** Движется по графику. */
    public static final int ON_TIME = 4;

    /** С какого опоздания поезд считается опаздывающим, минут. */
    public static final int LATE_MIN = 5;

    private BoardTrainStatus() {
    }

}
