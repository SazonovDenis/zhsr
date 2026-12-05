package kz.zhsr.app.constants;

/**
 * Вид табло станции: отправление или прибытие.
 */
public final class BoardKind {

    /** Табло отправления: время отправления поезда со станции. */
    public static final int DEPARTURE = 1;

    /** Табло прибытия: время прибытия поезда на станцию. */
    public static final int ARRIVAL = 2;

    private BoardKind() {
    }

}
