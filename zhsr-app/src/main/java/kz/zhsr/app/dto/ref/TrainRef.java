package kz.zhsr.app.dto.ref;

import kz.kis.kisdbtools.ref.Ref;
import lombok.Getter;
import lombok.Setter;

/**
 * Поезд в данных: у поезда нет обозначения, его называют вагонами - первым и последним вагоном и их числом сейчас по
 * факту, по порядку последнего маршрута рейса.
 */
@Getter
@Setter
public class TrainRef extends Ref {
    /** число вагонов поезда сейчас по факту; 0 - поезд закрыт */
    private int count;
    /** номер первого вагона; null - вагонов нет */
    private String firstNumber;
    /** номер последнего вагона; null - вагонов нет */
    private String lastNumber;

    public TrainRef() {
    }

    public TrainRef(long id) {
        super(id);
    }
}
