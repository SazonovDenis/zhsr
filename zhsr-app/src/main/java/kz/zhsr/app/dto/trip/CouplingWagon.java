package kz.zhsr.app.dto.trip;

import kz.zhsr.app.dto.composition.WagonBusy;
import lombok.Getter;
import lombok.Setter;

/**
 * Вагон для прицепки или отцепки в рейсе.
 */
@Getter
@Setter
public class CouplingWagon {
    /** вагон (wagon.id) */
    private long wagon;
    private String number;
    /** отцепка: позиция вагона в поезде; прицепка - null */
    private Integer seq;
    /** отцепка: номер вагона в поезде; прицепка - null */
    private Integer num;
    private long wagonType;
    private Long locationType;
    private Long place;
    /** станция расположения вагона: сама станция, станция депо или парка отстоя; у отцепки - null */
    private Long station;
    private long wagonStatusType;
    /** занятость вагона в другом поезде; null - вагон свободен */
    private WagonBusy busy;
    /** можно отцепить или прицепить; иначе показан, но отметить нельзя */
    private boolean available;
}
