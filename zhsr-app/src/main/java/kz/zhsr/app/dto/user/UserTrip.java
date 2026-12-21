package kz.zhsr.app.dto.user;

import kz.zhsr.app.auth.CurrentUser;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Текущий рейс сотрудника для фронта (UserTrip в api/session.ts): tripRoute - текущий маршрут рейса, routeNumbers -
 * номера маршрутов рейса, name - название текущего маршрута, tripStatusType - рейса, crewDutyType - строки бригады
 * (trip_crew); departure, arrival и wagons (номера вагонов) - как у {@link CurrentUser.Trip}; plannedDt, departedDt,
 * arrivedDt - текущего маршрута рейса: плановое отправление, фактические отправление и прибытие; departureMarkedDt,
 * arrivalMarkedDt - когда эти отметки внесли.
 */
public record UserTrip(long id, long tripRoute, String routeNumbers, String name, long tripStatusType, OffsetDateTime departure,
                       OffsetDateTime arrival, long crewDutyType, List<String> wagons, OffsetDateTime plannedDt,
                       OffsetDateTime departedDt, OffsetDateTime arrivedDt, OffsetDateTime departureMarkedDt,
                       OffsetDateTime arrivalMarkedDt) {
}
