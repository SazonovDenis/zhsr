package kz.zhsr.app.dto.trip;

import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Маршрут рейса в строке рейса: маршрут, время и остановки.
 */
@Getter
@Setter
public class TripRouteItem {
    /** маршрут рейса (trip_route.id) */
    private long id;
    /** рейс (trip.id) */
    private long trip;
    /** порядок в рейсе */
    private int seq;
    /** маршрут (route) */
    private long route;
    /** номер маршрута */
    private String routeNumber;
    /** название маршрута */
    private String name;
    /** вид перевозки маршрута (transport_type) */
    private long transportType;
    /** состояние маршрута рейса (trip_status_type) */
    private long tripStatusType;
    /** время в пути, мин: по станциям маршрута */
    private int duration;
    /** плановое отправление */
    private OffsetDateTime plannedDt;
    /** фактическое отправление; null - не отправлен */
    private OffsetDateTime departedDt;
    /** фактическое прибытие; null - не прибыл */
    private OffsetDateTime arrivedDt;
    /** когда отмечено отправление: 10 минут после этого отметку можно исправить или отменить; null - не отмечено */
    private OffsetDateTime departureMarkedDt;
    /** когда отмечено прибытие: 10 минут после этого отметку можно исправить или отменить; null - не отмечено */
    private OffsetDateTime arrivalMarkedDt;
    /** длина маршрута, км: километраж последней станции маршрута - вычисляемое */
    private int km;
    /** остановки маршрута по порядку - id станций (station); станции следования не входят - вычисляемое */
    private List<Long> stops = List.of();
    /** готовность к отправлению - у маршрута рейса в статусе «План»; у остальных null - вычисляемое */
    private TripReadiness readiness;
}
