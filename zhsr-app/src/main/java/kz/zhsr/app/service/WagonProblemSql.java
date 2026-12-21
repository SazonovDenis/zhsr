package kz.zhsr.app.service;

/**
 * SQL расчёта неготовности вагонов ({@link WagonProblems}).
 */
final class WagonProblemSql {

    private WagonProblemSql() {
    }

    /**
     * Маршруты рейса ids в статусах states с началом, концом (фактическим или плановым), станциями отправления и
     * прибытия, по плановому отправлению. Параметры ids, states.
     */
    static String routes() {
        return """
                select trip_route.id, trip_route.trip, trip_route.route, trip_route.trip_status_type,
                       coalesce(trip_route.departed_dt, trip_route.planned_dt) as beg,
                       coalesce(trip_route.arrived_dt, trip_route.planned_dt + make_interval(mins => %s)) as fin,
                       (select route_station.station from route_station
                        where route_station.route = trip_route.route and route_station.have_stop
                        order by route_station.seq
                        limit 1) as departure_station,
                       (select route_station.station from route_station
                        where route_station.route = trip_route.route and route_station.have_stop
                        order by route_station.seq desc
                        limit 1) as arrival_station
                from trip_route
                join route on route.id = trip_route.route
                where trip_route.id = any(:ids) and trip_route.trip_status_type = any(:states)
                order by trip_route.planned_dt, route.route_number
                """.formatted(RouteSql.DURATION);
    }

    /** Время последней прицепки фактом каждого вагона к каждому маршруту рейса. Параметры wagons, fact, attach. */
    static String lastAttaches() {
        return """
                select trip_route_wagon_change_item.wagon, trip_route_wagon_change.trip_route,
                       max(trip_route_wagon_change.dt) as dt
                from trip_route_wagon_change
                join trip_route_wagon_change_item
                  on trip_route_wagon_change_item.trip_route_wagon_change = trip_route_wagon_change.id
                where trip_route_wagon_change_item.wagon = any(:wagons) and trip_route_wagon_change.kind = :fact
                  and trip_route_wagon_change_item.change_type = :attach
                  and trip_route_wagon_change.trip_route is not null
                group by trip_route_wagon_change_item.wagon, trip_route_wagon_change.trip_route
                """;
    }

}
