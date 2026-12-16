package kz.zhsr.app.constants;

/** Состояние плана передачи вагона (transfer_wagon.plan_status); у факта пусто. */
public final class TransferPlanStatus {

    public static final int WAITING = 1;
    public static final int DONE = 2;
    public static final int CANCELLED = 3;

    private TransferPlanStatus() {
    }

}
