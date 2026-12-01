package kz.zhsr.app.dto.train;

import kz.zhsr.app.dto.ref.WagonRef;
import lombok.Getter;
import lombok.Setter;

/**
 * Вагон порядка и нумерации - строка train_wagon_change_item.
 */
@Getter
@Setter
public class TrainWagonChangeItem {
    private WagonRef wagon;
    /** позиция в поезде, с 1 */
    private int seq;
    /** номер вагона в поезде */
    private int num;
    /** у факта и ожидающего плана: номер вагона до операции; null - вагона в составе не было - вычисляемое */
    private Integer prevNum;
    /** у ожидающего плана: номер, который вагон получит, если num занят; иначе null - вычисляемое */
    private Integer expectedNum;
}
