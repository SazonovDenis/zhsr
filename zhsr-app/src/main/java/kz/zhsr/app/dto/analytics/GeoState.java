package kz.zhsr.app.dto.analytics;

import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * Участие вагона в составе маршрута рейса (trip_route_wagon).
 */
@Getter
@Setter
public class GeoState {
    private long tripRoute;
    private long wagon;
    /** слой - константы TripRouteWagonKind */
    private int kind;
    private OffsetDateTime dbeg;
    /** null - запись открыта */
    private OffsetDateTime dend;
}
