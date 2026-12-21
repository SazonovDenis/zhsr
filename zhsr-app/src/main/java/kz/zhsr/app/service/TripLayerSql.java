package kz.zhsr.app.service;

import kz.zhsr.app.constants.WagonResponsibleKind;
import kz.zhsr.app.constants.WagonResponsiblePlanStatus;
import kz.zhsr.app.constants.WagonResponsibleTripPoint;
import kz.zhsr.core.constants.TripStatus;

import java.util.HashMap;
import java.util.Map;

/**
 * Ответственные на маршрут рейса в журнале ответственных: кто за какие вагоны отвечает на маршруте рейса. Маршрут
 * рейса в статусе «план» - план ответственных на маршрут рейса (ожидает, стадия - отправление); «выполняется» -
 * текущий факт; «выполнен» - факт на момент прибытия (запись началась до прибытия и не закончилась раньше него).
 * Условие и параметры - для запросов рейса, бригады и текущего пользователя.
 */
public final class TripLayerSql {

    private TripLayerSql() {
    }

    /**
     * Условие на запись wagon_responsible маршрута рейса (таблица trip_route должна быть в запросе). Параметры -
     * {@link #params}.
     */
    public static final String WHERE = """
            ((trip_route.trip_status_type = :layerPlanned and wagon_responsible.kind = :layerPlan
              and wagon_responsible.plan_status = :layerWaiting and wagon_responsible.trip_route = trip_route.id
              and wagon_responsible.trip_point = :layerDeparture)
             or (trip_route.trip_status_type = :layerInProgress and wagon_responsible.kind = :layerFact
                 and wagon_responsible.dend is null)
             or (trip_route.trip_status_type = :layerDone and wagon_responsible.kind = :layerFact
                 and wagon_responsible.dbeg < trip_route.arrived_dt
                 and (wagon_responsible.dend is null or wagon_responsible.dend >= trip_route.arrived_dt)))""";

    /**
     * Вагоны и ответственные на маршрут рейса tripRoute. Поля: wagon, number, usr - по номеру вагона. Параметры:
     * tripRoute, wagons - вагоны, которые едут в составе маршрута рейса, и {@link #params}.
     */
    static String crewWagons() {
        return """
                select wagon_responsible.wagon, wagon.number, wagon_responsible_usr.usr
                from wagon_responsible
                join wagon_responsible_usr on wagon_responsible_usr.wagon_responsible = wagon_responsible.id
                join wagon on wagon.id = wagon_responsible.wagon
                join usr on usr.id = wagon_responsible_usr.usr
                join trip_route on trip_route.id = :tripRoute
                where wagon_responsible.wagon = any(:wagons) and %s
                order by wagon.number, usr.full_name, usr.login
                """.formatted(WHERE);
    }

    /**
     * Ответственные на маршрут рейса tripRoute по всем вагонам. Поля: wagon, usr - по номеру вагона. Параметры:
     * tripRoute и {@link #params}.
     */
    public static String tripWagons() {
        return """
                select wagon_responsible.wagon, wagon_responsible_usr.usr
                from wagon_responsible
                join wagon_responsible_usr on wagon_responsible_usr.wagon_responsible = wagon_responsible.id
                join wagon on wagon.id = wagon_responsible.wagon
                join usr on usr.id = wagon_responsible_usr.usr
                join trip_route on trip_route.id = :tripRoute
                where %s
                order by wagon.number, usr.full_name, usr.login
                """.formatted(WHERE);
    }

    /** Константы условия {@link #WHERE}. */
    public static Map<String, Object> params() {
        Map<String, Object> res = new HashMap<>();
        res.put("layerPlanned", TripStatus.PLANNED);
        res.put("layerInProgress", TripStatus.IN_PROGRESS);
        res.put("layerDone", TripStatus.DONE);
        res.put("layerPlan", WagonResponsibleKind.PLAN);
        res.put("layerFact", WagonResponsibleKind.FACT);
        res.put("layerWaiting", WagonResponsiblePlanStatus.WAITING);
        res.put("layerDeparture", WagonResponsibleTripPoint.DEPARTURE);
        return res;
    }

}
