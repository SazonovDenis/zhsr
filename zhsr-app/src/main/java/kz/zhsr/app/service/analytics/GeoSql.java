package kz.zhsr.app.service.analytics;

import kz.zhsr.app.service.RouteSql;

/**
 * SQL {@link GeoService}. Параметры запросов - в описании каждого метода.
 */
final class GeoSql {

    private GeoSql() {
    }

    /**
     * Поля маршрута рейса карты: id, trip, route, trip_status_type, planned_dt, departed_dt, arrived_dt, arrival.
     */
    private static final String TRIP_FIELDS = """
            select trip_route.id, trip_route.trip, trip_route.route, trip_route.trip_status_type,
                   trip_route.planned_dt, trip_route.departed_dt, trip_route.arrived_dt,
                   trip_route.planned_dt + make_interval(mins => %s) as arrival
            from trip_route
            join route on route.id = trip_route.route
            """.formatted(RouteSql.DURATION);

    /**
     * Маршруты рейса, которые шли в период, и неотправленные с плановым отправлением в периоде - по отправлению.
     * Параметры: from, to - период; planned - состояние «план».
     */
    static String periodTrips() {
        return TRIP_FIELDS + """
                where trip_route.departed_dt < :to and (trip_route.arrived_dt is null or trip_route.arrived_dt > :from)
                   or trip_route.departed_dt is null and trip_route.trip_status_type = :planned
                      and trip_route.planned_dt >= :from and trip_route.planned_dt < :to
                order by coalesce(trip_route.departed_dt, trip_route.planned_dt), trip_route.seq""";
    }

    /** Неотменённые маршруты рейса trip по порядку. Параметры: trip, cancelled - состояние «отменён». */
    static String tripRoutes() {
        return TRIP_FIELDS + """
                where trip_route.trip = :trip and trip_route.trip_status_type <> :cancelled
                order by trip_route.seq""";
    }

    /**
     * Положения составов маршрутов рейса от отправления до прибытия: trip_route, dt, x, y - по маршруту рейса и
     * времени. Параметры: tripRoutes - отправленные маршруты рейса, to - конец периода.
     */
    static String tripPoints() {
        return """
                select trip_route_geo_location.trip_route, trip_route_geo_location.dt, trip_route_geo_location.x,
                       trip_route_geo_location.y
                from trip_route
                join trip_route_geo_location on trip_route_geo_location.trip_route = trip_route.id
                     and trip_route_geo_location.dt >= trip_route.departed_dt
                     and trip_route_geo_location.dt <= least(trip_route.arrived_dt, :to)
                where trip_route.id = any(:tripRoutes)
                order by trip_route_geo_location.trip_route, trip_route_geo_location.dt""";
    }

    /** Маршруты по id. Параметр routes. */
    static String routesById() {
        return """
                select id, route_number, name
                from route
                where id = any(:routes)
                order by route_number""";
    }

    /** Маршруты, действующие в периоде, и маршруты рейсов. Параметры: from, to - даты, routes - маршруты рейсов. */
    static String routes() {
        return """
                select id, route_number, name
                from route
                where (dbeg <= :to and (dend is null or dend >= :from)) or id = any(:routes)
                order by route_number""";
    }
}
