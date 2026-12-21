package kz.zhsr.app.dto.analytics;

import kz.zhsr.app.dto.ref.UserRef;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Маршрут рейса на карте. Записи маршрута рейса - его прицепки и отцепки.
 */
@Getter
@Setter
public class GeoTrip {
    /** маршрут рейса (trip_route.id) */
    private long id;
    /** рейс (trip.id) */
    private long trip;
    private long route;
    /** состояние маршрута рейса - константы TripStatus */
    private long tripStatusType;
    private OffsetDateTime plannedDt;
    /** null - маршрут рейса не отправлен */
    private OffsetDateTime departedDt;
    /** null - маршрут рейса не прибыл */
    private OffsetDateTime arrivedDt;
    /** плановое прибытие */
    private OffsetDateTime arrival;
    /** записи маршрута рейса: факты и ожидающие планы прицепок и отцепок, по времени */
    private List<GeoChange> changes = new ArrayList<>();
    /** проводники рейса маршрута рейса */
    private List<UserRef> conductors = new ArrayList<>();
    /**
     * ход состава по порядку: минуты от начала периода, километр линии маршрута, отклонение от расписания в минутах
     * (больше нуля - отставание); пусто - координат нет
     */
    private List<double[]> track = List.of();
}
