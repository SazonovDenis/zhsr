package kz.zhsr.app.constants;

/**
 * Что операция с составом делает с вагоном: значения train_wagon_change_item.change_type.
 */
public final class TrainWagonChangeType {

    /**
     * Прицепка: вагон входит в поезд - на станции или в пути.
     */
    public static final int ATTACH = 1;

    /**
     * Отцепка: вагон выходит из поезда - на станции или в пути.
     */
    public static final int DETACH = 2;

    /**
     * Порядок и нумерация: вагону задаются позиция и номер в поезде.
     */
    public static final int SEQ_NUM = 3;

    private TrainWagonChangeType() {
    }

}
