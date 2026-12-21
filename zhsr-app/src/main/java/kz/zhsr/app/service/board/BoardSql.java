package kz.zhsr.app.service.board;

/**
 * SQL {@link BoardService}. Параметры запросов - в описании каждого метода.
 */
final class BoardSql {

    private BoardSql() {
    }

    /**
     * Станции с остановкой пассажирского поезда и их точки на карте: id, code, name, x, y (у станции без точки x и y
     * пусты). Параметр passenger.
     */
    static String stations() {
        return """
                select station.id, station.code, station.name, station_point.x, station_point.y
                from station
                left join station_point on station_point.station = station.id
                where exists (select 1
                              from route_station
                              join route on route.id = route_station.route
                              where route_station.station = station.id and route_station.have_stop
                                and route.transport_type = :passenger)
                order by station.name, station.id""";
    }

    /**
     * Пассажирские маршруты рейса, которые останавливаются на станции и могут быть на табло: плановое отправление в
     * периоде и все маршруты рейса в пути. Параметры: station, passenger, from, to, inProgress.
     */
    static String stationTrips() {
        return """
                select trip_route.id, trip_route.route, trip_route.trip_status_type, trip_route.planned_dt,
                       trip_route.departed_dt, trip_route.arrived_dt
                from trip_route
                join route on route.id = trip_route.route
                where route.transport_type = :passenger
                  and (trip_route.planned_dt >= :from and trip_route.planned_dt < :to
                       or trip_route.trip_status_type = :inProgress)
                  and exists (select 1
                              from route_station
                              where route_station.route = trip_route.route and route_station.station = :station
                                and route_station.have_stop)
                order by trip_route.planned_dt, route.route_number""";
    }

    /** Пассажирские маршруты рейса в пути. Параметры: passenger, inProgress. */
    static String activeTrips() {
        return """
                select trip_route.id, trip_route.route, trip_route.trip_status_type, trip_route.planned_dt,
                       trip_route.departed_dt, trip_route.arrived_dt
                from trip_route
                join route on route.id = trip_route.route
                where route.transport_type = :passenger and trip_route.trip_status_type = :inProgress
                  and trip_route.departed_dt is not null and trip_route.arrived_dt is null
                order by trip_route.planned_dt, route.route_number""";
    }

    /**
     * Положения составов маршрутов рейса от отправления до прибытия (до to, если не прибыл): id маршрута рейса, dt, x,
     * y по маршруту рейса и времени. Параметры: trips - маршруты рейса, to.
     */
    static String tripPoints() {
        return """
                select trip_route.id, trip_route_geo_location.dt, trip_route_geo_location.x, trip_route_geo_location.y
                from trip_route
                join trip_route_geo_location on trip_route_geo_location.trip_route = trip_route.id
                     and trip_route_geo_location.dt >= trip_route.departed_dt
                     and trip_route_geo_location.dt <= coalesce(trip_route.arrived_dt, :to)
                where trip_route.id = any(:trips)
                order by trip_route.id, trip_route_geo_location.dt""";
    }
}
