package kz.zhsr.core;

import kz.zhsr.core.constants.TrainWagonKind;
import kz.zhsr.core.constants.TripStatus;

import java.util.HashMap;
import java.util.Map;

/**
 * Вагоны поезда рейса в запросах видимости и списков: запись участия в поезде (train_wagon) поезда рейса, слой - по
 * статусу рейса (техника «журнал и состояние», п. 11): до отправления - ожидаемый состав, после - факт; запись не
 * закончилась до отправления (фактического или планового).
 */
public final class TripWagonSql {

    private TripWagonSql() {
    }

    /** Условие на train_wagon рейса trip (таблицы train_wagon и trip должны быть в запросе, trip.train = train_wagon.train). */
    public static final String WHERE = """
            train_wagon.kind = (case when trip.trip_status_type = :tripPlanned then :wagonPlan else :wagonFact end)
              and (train_wagon.dend is null or train_wagon.dend >= coalesce(trip.departed_dt, trip.planned_dt))""";

    /** Параметры условия {@link #WHERE}: запрос с ним задаёт их вместе со своими. */
    public static final Map<String, Object> PARAMS = Map.of("tripPlanned", TripStatus.PLANNED,
            "wagonPlan", TrainWagonKind.PLAN, "wagonFact", TrainWagonKind.FACT);

    /** Вагоны поезда рейса :param (и {@link #PARAMS}) - подзапрос «(select train_wagon.wagon ...)» для условия «wagon in». */
    public static String wagonsOf(String param) {
        return wagonsWhere("trip.id = :" + param);
    }

    /** Вагоны поездов рейсов :param (список id; и {@link #PARAMS}) - подзапрос для условия «wagon in». */
    public static String wagonsOfAny(String param) {
        return wagonsWhere("trip.id = any(:" + param + ")");
    }

    /**
     * Рейс вагона: рейсы поезда, в составе которого вагон (train_wagon по правилу {@link #WHERE}); идущий рейс раньше
     * планового, плановые - по времени отправления. Поле id. Параметры - {@link #wagonTripParams}.
     */
    public static String wagonTrip() {
        return """
                select trip.id
                from wagon
                join train_wagon on train_wagon.wagon = wagon.id
                join trip on trip.train = train_wagon.train
                where wagon.number = :number
                  and trip.trip_status_type in (:tripInProgress, :tripPlanned)
                  and %s
                order by (trip.trip_status_type = :tripInProgress) desc, trip.planned_dt
                limit 1""".formatted(WHERE);
    }

    /** Параметры {@link #wagonTrip}: номер вагона и {@link #PARAMS}. */
    public static Map<String, Object> wagonTripParams(String number) {
        Map<String, Object> params = new HashMap<>(PARAMS);
        params.put("number", number);
        params.put("tripInProgress", TripStatus.IN_PROGRESS);
        return params;
    }

    private static String wagonsWhere(String tripCondition) {
        return """
                (select train_wagon.wagon from train_wagon
                 join trip on trip.train = train_wagon.train
                 where %s
                   and %s)""".formatted(tripCondition, WHERE);
    }

}
