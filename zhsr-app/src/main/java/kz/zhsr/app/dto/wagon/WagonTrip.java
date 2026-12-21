package kz.zhsr.app.dto.wagon;

import kz.zhsr.app.dto.ref.TripRouteRef;
import lombok.Getter;
import lombok.Setter;

/**
 * Маршрут рейса вагона: маршрут рейса в статусе «план» или «выполняется», в составе которого вагон.
 */
@Getter
@Setter
public class WagonTrip {
    private TripRouteRef tripRoute;
    /** состояние маршрута рейса (trip_status_type) */
    private long tripStatusType;
}
