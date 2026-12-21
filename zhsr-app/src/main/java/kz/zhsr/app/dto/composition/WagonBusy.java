package kz.zhsr.app.dto.composition;

import kz.zhsr.app.dto.ref.TripRouteRef;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * Занятость вагона в маршруте рейса: по факту или в ожидаемом составе - вычисляемое.
 */
@Getter
@Setter
public class WagonBusy {
    private String number;
    /** маршрут рейса */
    private TripRouteRef tripRoute;
    /** с какого времени вагон в составе маршрута рейса */
    private OffsetDateTime dbeg;
    /** до какого времени; null - без конца */
    private OffsetDateTime dend;
}
