package kz.zhsr.app.dto.analytics;

import kz.zhsr.app.dto.ref.TripRouteRef;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * Расположение вагона за период (wagon_location).
 */
@Getter
@Setter
public class GeoLocation {
    private long wagon;
    private OffsetDateTime dbeg;
    /** null - вагон там и сейчас */
    private OffsetDateTime dend;
    /** станция расположения; у вагона в депо, парке отстоя и рейсе - null */
    private Long station;
    /** депо, в котором вагон; null - вагон не в депо */
    private Long depot;
    /** парк отстоя, в котором вагон; null - вагон не в парке отстоя */
    private Long yard;
    /** долгота точки депо или парка отстоя: своя, а нет - участка; null - точки нет или вагон не в депо и парке */
    private Double x;
    /** широта точки депо или парка отстоя: своя, а нет - участка; null - точки нет или вагон не в депо и парке */
    private Double y;
    /** маршрут рейса, в котором вагон; null - вагон не в рейсе */
    private TripRouteRef tripRoute;
}
