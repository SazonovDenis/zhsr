package kz.zhsr.app.service;

/**
 * SQL таймлайна вагонов ({@link WagonTimelineService}).
 */
final class WagonTimelineSql {

    private WagonTimelineSql() {
    }

    /** Записи журнала расположения, которые идут после since или не закончены, по времени. Параметры wagons, since. */
    static String locations() {
        return """
                select wagon_location.wagon, wagon_location.dbeg, wagon_location.dend, wagon_location.location_type,
                       wagon_location.trip_route,
                       coalesce(wagon_location.station, wagon_location.depot, wagon_location.yard,
                                wagon_location.trip_route) as place
                from wagon_location
                where wagon_location.wagon = any(:wagons)
                  and (wagon_location.dend is null or wagon_location.dend > :since)
                order by wagon_location.wagon, wagon_location.dbeg
                """;
    }

    /**
     * Стоянка вагонов на станции перед отправлением маршрута рейса: запись расположения «станция», которая началась не
     * позже beg и не кончилась раньше него. Параметры wagons, station, beg.
     */
    static String stationBefore() {
        return """
                select wagon_location.wagon, wagon_location.dbeg
                from wagon_location
                where wagon_location.wagon = any(:wagons) and wagon_location.location_type = :station
                  and wagon_location.dbeg <= :beg and (wagon_location.dend is null or wagon_location.dend >= :beg)
                """;
    }

    /** Текущая запись журнала расположения вагонов. Параметр wagons. */
    static String currentLocations() {
        return """
                select wagon_location.wagon, wagon_location.dbeg, wagon_location.dend, wagon_location.location_type,
                       wagon_location.trip_route,
                       coalesce(wagon_location.station, wagon_location.depot, wagon_location.yard,
                                wagon_location.trip_route) as place
                from wagon_location
                where wagon_location.wagon = any(:wagons) and wagon_location.dend is null
                """;
    }

    /** Предыдущая запись журнала расположения каждого вагона: последняя из закрытых. Параметр wagons. */
    static String previousLocations() {
        return """
                select distinct on (wagon_location.wagon) wagon_location.wagon, wagon_location.dbeg,
                       wagon_location.dend, wagon_location.location_type, wagon_location.trip_route,
                       coalesce(wagon_location.station, wagon_location.depot, wagon_location.yard,
                                wagon_location.trip_route) as place
                from wagon_location
                where wagon_location.wagon = any(:wagons) and wagon_location.dend is not null
                order by wagon_location.wagon, wagon_location.dend desc
                """;
    }

    /**
     * Маршруты рейса с началом и концом (фактическим или плановым), станциями отправления и прибытия - в любом
     * статусе. Параметр tripRoutes.
     */
    /** План и факт отправления и прибытия маршрутов рейса. Параметр tripRoutes. */
    static String tripTimes() {
        return """
                select trip_route.id, trip_route.trip_status_type, trip_route.planned_dt, trip_route.departed_dt,
                       trip_route.planned_dt + make_interval(mins => %s) as planned_arrival, trip_route.arrived_dt
                from trip_route
                join route on route.id = trip_route.route
                where trip_route.id = any(:tripRoutes)
                """.formatted(RouteSql.DURATION);
    }

    static String tripRoutes() {
        return """
                select trip_route.id, trip_route.trip, trip_route.route, trip_route.trip_status_type,
                       coalesce(trip_route.departed_dt, trip_route.planned_dt) as beg,
                       coalesce(trip_route.arrived_dt, trip_route.planned_dt + make_interval(mins => %s)) as fin,
                       (select route_station.station from route_station
                        where route_station.route = route.id and route_station.have_stop
                        order by route_station.seq
                        limit 1) as departure_station,
                       (select route_station.station from route_station
                        where route_station.route = route.id and route_station.have_stop
                        order by route_station.seq desc
                        limit 1) as arrival_station
                from trip_route
                join route on route.id = trip_route.route
                where trip_route.id = any(:tripRoutes)
                """.formatted(RouteSql.DURATION);
    }

    /**
     * Вагоны, которые были, есть или будут в составе маршрута рейса (по обоим слоям), по позиции в составе и номеру
     * вагона. Параметр tripRoute.
     */
    static String tripRouteWagons() {
        return """
                select trip_route_wagon.wagon
                from trip_route_wagon
                join wagon on wagon.id = trip_route_wagon.wagon
                where trip_route_wagon.trip_route = :tripRoute
                group by trip_route_wagon.wagon, wagon.number
                order by min(trip_route_wagon.seq), wagon.number
                """;
    }

    /** Вагоны поезда сейчас (слой «факт»), по номеру вагона. Параметры train, kind. */
    static String currentTrainWagons() {
        return """
                select train_wagon.wagon
                from train_wagon
                join wagon on wagon.id = train_wagon.wagon
                where train_wagon.train = :train and train_wagon.kind = :kind and train_wagon.dend is null
                order by wagon.number
                """;
    }
}
