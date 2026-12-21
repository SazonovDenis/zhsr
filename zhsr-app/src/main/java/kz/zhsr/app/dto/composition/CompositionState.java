package kz.zhsr.app.dto.composition;

import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * Участие вагона в маршруте рейса (trip_route_wagon): позиция и номер в составе на период.
 */
@Getter
@Setter
public class CompositionState {
    private long id;
    /** маршрут рейса (trip_route.id) */
    private long tripRoute;
    /** вагон (wagon.id) */
    private long wagon;
    /** слой: константы TripRouteWagonKind */
    private int kind;
    /** позиция в составе, с 1 */
    private int seq;
    /** номер вагона в составе */
    private int num;
    private OffsetDateTime dbeg;
    /** null - запись открыта */
    private OffsetDateTime dend;
}
