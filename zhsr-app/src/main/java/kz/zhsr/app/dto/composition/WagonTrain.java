package kz.zhsr.app.dto.composition;

import kz.zhsr.app.dto.ref.TrainRef;
import kz.zhsr.app.dto.ref.WagonRef;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

/**
 * Поезд вагона (Ф-ПОЕ-04) - вычисляемое.
 */
@Getter
@Setter
public class WagonTrain {
    /** поезд вагона сейчас по факту; null - вагон не в поезде */
    private TrainRef train;
    /** вагоны поезда по факту по порядку последнего маршрута рейса */
    private List<WagonRef> wagons = List.of();
    /** почему нельзя отцепить вагон от поезда и расформировать поезд; null - можно */
    private String disabledReason;
}
