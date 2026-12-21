package kz.zhsr.app.dto.wagon;

import kz.zhsr.app.dto.ref.TripRouteRef;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * Шаг цепочки событий, которая приведёт вагон в расположение передачи: текущее расположение или запланированное
 * событие. Всё поле вычисляемое.
 */
@Getter
@Setter
public class TransferChainStep {
    /** что происходит: WagonLocationCause - текущее расположение, прибытие рейса, отцепка, передача, прицепка */
    private int cause;
    /** время события; null - у текущего расположения */
    private OffsetDateTime dt;
    /** маршрут рейса прицепки, отцепки или прибытия; у текущего расположения «в рейсе» - этот маршрут рейса */
    private TripRouteRef tripRoute;
    /** станция прицепки; у других шагов null */
    private Long station;
    /** где вагон после шага: вид расположения (LocationType) и id по виду; null - неизвестно */
    private Long locationType;
    private Long place;
}
