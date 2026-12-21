package kz.zhsr.app.dto.timeline;

import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;

/** Маршрут рейса таймлайна для подсказки: план и факт отправления и прибытия. */
@Getter
@Setter
public class TimelineTrip {
    /** маршрут рейса - trip_route.id */
    private long id;
    /** состояние маршрута рейса - константы TripStatus */
    private long tripStatusType;
    /** плановое отправление */
    private OffsetDateTime plannedDt;
    /** фактическое отправление; null - не отправлен */
    private OffsetDateTime departedDt;
    /** плановое прибытие: плановое отправление и время в пути по маршруту */
    private OffsetDateTime plannedArrival;
    /** фактическое прибытие; null - не прибыл */
    private OffsetDateTime arrivedDt;
}
