package kz.zhsr.core;

import kz.zhsr.core.constants.TripRouteWagonKind;
import kz.zhsr.core.constants.TripStatus;

import java.util.HashMap;
import java.util.Map;

/**
 * Вагоны маршрута рейса в запросах видимости и списков: запись участия в составе маршрута рейса (trip_route_wagon),
 * слой - по статусу маршрута рейса: до отправления - ожидаемый состав, после - факт; запись не закончилась до
 * отправления (фактического или планового).
 */
public final class TripWagonSql {

    private TripWagonSql() {
    }

    /**
     * Условие на trip_route_wagon маршрута рейса (таблицы trip_route_wagon и trip_route должны быть в запросе,
     * trip_route.id = trip_route_wagon.trip_route).
     */
    public static final String WHERE = """
            trip_route_wagon.kind = (case when trip_route.trip_status_type = :tripPlanned then :wagonPlan else :wagonFact end)
              and (trip_route_wagon.dend is null
                   or trip_route_wagon.dend >= coalesce(trip_route.departed_dt, trip_route.planned_dt))""";

    /** Параметры условия {@link #WHERE}: запрос с ним задаёт их вместе со своими. */
    public static final Map<String, Object> PARAMS = Map.of("tripPlanned", TripStatus.PLANNED,
            "wagonPlan", TripRouteWagonKind.PLAN, "wagonFact", TripRouteWagonKind.FACT);

    /** Вагоны всех маршрутов рейса :param (и {@link #PARAMS}) - подзапрос для условия «wagon in». */
    public static String wagonsOf(String param) {
        return wagonsWhere("trip_route.trip = :" + param);
    }

    /** Вагоны всех маршрутов рейсов :param (список id; и {@link #PARAMS}) - подзапрос для условия «wagon in». */
    public static String wagonsOfAny(String param) {
        return wagonsWhere("trip_route.trip = any(:" + param + ")");
    }

    /** Вагоны маршрута рейса :param (и {@link #PARAMS}) - подзапрос для условия «wagon in». */
    public static String wagonsOfRoute(String param) {
        return wagonsWhere("trip_route.id = :" + param);
    }

    /**
     * Маршрут рейса вагона: маршруты рейса, в составе которых вагон (trip_route_wagon по правилу {@link #WHERE});
     * выполняющийся раньше планового, плановые - по времени отправления. Поля id (маршрут рейса) и trip. Параметры -
     * {@link #wagonTripParams}.
     */
    public static String wagonTrip() {
        return """
                select trip_route.id, trip_route.trip
                from wagon
                join trip_route_wagon on trip_route_wagon.wagon = wagon.id
                join trip_route on trip_route.id = trip_route_wagon.trip_route
                where wagon.number = :number
                  and trip_route.trip_status_type in (:tripInProgress, :tripPlanned)
                  and %s
                order by (trip_route.trip_status_type = :tripInProgress) desc, trip_route.planned_dt
                limit 1""".formatted(WHERE);
    }

    /** Параметры {@link #wagonTrip}: номер вагона и {@link #PARAMS}. */
    public static Map<String, Object> wagonTripParams(String number) {
        Map<String, Object> params = new HashMap<>(PARAMS);
        params.put("number", number);
        params.put("tripInProgress", TripStatus.IN_PROGRESS);
        return params;
    }

    private static String wagonsWhere(String condition) {
        return """
                (select trip_route_wagon.wagon from trip_route_wagon
                 join trip_route on trip_route.id = trip_route_wagon.trip_route
                 where %s
                   and %s)""".formatted(condition, WHERE);
    }

}
