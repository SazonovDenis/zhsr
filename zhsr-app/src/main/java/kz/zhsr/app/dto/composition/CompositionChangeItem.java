package kz.zhsr.app.dto.composition;

import kz.zhsr.app.dto.ref.WagonRef;
import lombok.Getter;
import lombok.Setter;

/**
 * Вагон операции порядка и нумерации (trip_route_wagon_change_item).
 */
@Getter
@Setter
public class CompositionChangeItem {
    private WagonRef wagon;
    /** позиция в составе маршрута рейса, с 1 */
    private int seq;
    /** номер вагона в составе */
    private int num;
    /** у факта и ожидающего плана: номер вагона до операции; null - вагона в составе не было - вычисляемое */
    private Integer prevNum;
    /** у ожидающего плана: номер, который вагон получит, если num занят; иначе null - вычисляемое */
    private Integer expectedNum;
}
