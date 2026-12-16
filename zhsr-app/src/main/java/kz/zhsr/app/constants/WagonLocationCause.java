package kz.zhsr.app.constants;

/**
 * Почему вагон к нужному времени окажется в расположении из неготовности (WagonProblem.causeType) - вычисляемое.
 */
public final class WagonLocationCause {

    private WagonLocationCause() {
    }

    /** текущее расположение: до нужного времени перемещений не запланировано */
    public static final int CURRENT = 1;
    /** прибытие рейса поезда, в котором едет вагон */
    public static final int ARRIVAL = 2;
    /** запланированная отцепка */
    public static final int DETACH = 3;
    /** запланированная передача вагона */
    public static final int TRANSFER = 4;
    /** запланированная прицепка к поезду */
    public static final int ATTACH = 5;

}
