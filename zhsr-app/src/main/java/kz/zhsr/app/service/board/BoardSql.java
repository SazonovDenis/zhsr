package kz.zhsr.app.service.board;

import kz.zhsr.app.service.TripWagonSql;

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
     * Пассажирские рейсы, которые останавливаются на станции и могут быть на табло: плановое отправление в периоде и
     * все рейсы в пути. Параметры: station, passenger, from, to, inProgress.
     */
    static String stationTrips() {
        return """
                select trip.id, trip.route, trip.train, trip.trip_status_type, trip.planned_dt, trip.departed_dt,
                       trip.arrived_dt
                from trip
                join route on route.id = trip.route
                where route.transport_type = :passenger
                  and (trip.planned_dt >= :from and trip.planned_dt < :to or trip.trip_status_type = :inProgress)
                  and exists (select 1
                              from route_station
                              where route_station.route = trip.route and route_station.station = :station
                                and route_station.have_stop)
                order by trip.planned_dt, trip.id""";
    }

    /** Пассажирские рейсы в пути, у которых есть поезд. Параметры: passenger, inProgress. */
    static String activeTrips() {
        return """
                select trip.id, trip.route, trip.train, trip.trip_status_type, trip.planned_dt, trip.departed_dt,
                       trip.arrived_dt
                from trip
                join route on route.id = trip.route
                where route.transport_type = :passenger and trip.trip_status_type = :inProgress
                  and trip.departed_dt is not null and trip.arrived_dt is null and trip.train is not null
                order by trip.planned_dt, trip.id""";
    }

    /**
     * Положения поездов рейсов от отправления до прибытия (до to, если рейс не прибыл): id рейса, dt, x, y по рейсу и
     * времени. Параметры: trips, to.
     */
    static String tripPoints() {
        return """
                select trip.id, train_geo_location.dt, train_geo_location.x, train_geo_location.y
                from trip
                join train_geo_location on train_geo_location.train = trip.train
                     and train_geo_location.dt >= trip.departed_dt
                     and train_geo_location.dt <= coalesce(trip.arrived_dt, :to)
                where trip.id = any(:trips)
                order by trip.id, train_geo_location.dt""";
    }

    /**
     * Рейс вагона: рейсы поезда, в составе которого вагон (train_wagon по правилу {@link TripWagonSql#WHERE}); идущий
     * рейс раньше планового, плановые - по времени отправления. Параметры number, tripInProgress, tripPlanned и
     * {@link TripWagonSql#PARAMS}.
     */
    static String wagonTrip() {
        return """
                select trip.id
                from wagon
                join train_wagon on train_wagon.wagon = wagon.id
                join trip on trip.train = train_wagon.train
                where wagon.number = :number
                  and trip.trip_status_type in (:tripInProgress, :tripPlanned)
                  and %s
                order by (trip.trip_status_type = :tripInProgress) desc, trip.planned_dt
                limit 1""".formatted(TripWagonSql.WHERE);
    }
}
