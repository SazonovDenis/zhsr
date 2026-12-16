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
                       wagon_location.trip,
                       coalesce(wagon_location.station, wagon_location.depot, wagon_location.yard,
                                wagon_location.trip) as place
                from wagon_location
                where wagon_location.wagon = any(:wagons)
                  and (wagon_location.dend is null or wagon_location.dend > :since)
                order by wagon_location.wagon, wagon_location.dbeg
                """;
    }

    /**
     * Стоянка вагонов на станции перед началом рейса: запись расположения «станция», которая началась не позже beg и
     * не кончилась раньше него. Параметры wagons, station, beg.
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
                       wagon_location.trip,
                       coalesce(wagon_location.station, wagon_location.depot, wagon_location.yard,
                                wagon_location.trip) as place
                from wagon_location
                where wagon_location.wagon = any(:wagons) and wagon_location.dend is null
                """;
    }

    /** Предыдущая запись журнала расположения каждого вагона: последняя из закрытых. Параметр wagons. */
    static String previousLocations() {
        return """
                select distinct on (wagon_location.wagon) wagon_location.wagon, wagon_location.dbeg,
                       wagon_location.dend, wagon_location.location_type, wagon_location.trip,
                       coalesce(wagon_location.station, wagon_location.depot, wagon_location.yard,
                                wagon_location.trip) as place
                from wagon_location
                where wagon_location.wagon = any(:wagons) and wagon_location.dend is not null
                order by wagon_location.wagon, wagon_location.dend desc
                """;
    }

    /**
     * Рейсы с поездом, началом и концом (фактическим или плановым), станциями отправления и прибытия - в любом статусе.
     * Параметр trips.
     */
    static String trips() {
        return """
                select trip.id, trip.train, trip.route, trip.trip_status_type,
                       coalesce(trip.departed_dt, trip.planned_dt) as beg,
                       coalesce(trip.arrived_dt, trip.planned_dt + make_interval(mins => %s)) as fin,
                       (select route_station.station from route_station
                        where route_station.route = route.id and route_station.have_stop
                        order by route_station.seq
                        limit 1) as departure_station,
                       (select route_station.station from route_station
                        where route_station.route = route.id and route_station.have_stop
                        order by route_station.seq desc
                        limit 1) as arrival_station
                from trip
                join route on route.id = trip.route
                where trip.id = any(:trips)
                """.formatted(RouteSql.DURATION);
    }

    /** Неотменённые рейсы поезда с началом и концом (фактическим или плановым). Параметры train, cancelled. */
    static String trainTrips() {
        return """
                select trip.id,
                       coalesce(trip.departed_dt, trip.planned_dt) as beg,
                       coalesce(trip.arrived_dt, trip.planned_dt + make_interval(mins => %s)) as fin
                from trip
                join route on route.id = trip.route
                where trip.train = :train and trip.trip_status_type <> :cancelled
                """.formatted(RouteSql.DURATION);
    }

    /**
     * Вагоны поезда, которые были, есть или будут в нём между beg и fin (по обоим слоям), по номеру в поезде и номеру
     * вагона. Параметры train, beg (у рейса - конец предыдущего рейса поезда: берутся и вагоны, ушедшие до отправления),
     * fin.
     */
    static String trainWagons() {
        return """
                select train_wagon.wagon
                from train_wagon
                join wagon on wagon.id = train_wagon.wagon
                where train_wagon.train = :train and train_wagon.dbeg < :fin
                  and (train_wagon.dend is null or train_wagon.dend > :beg)
                group by train_wagon.wagon, wagon.number
                order by min(train_wagon.num), wagon.number
                """;
    }

    /** Вагоны поезда сейчас (слой «факт»), по номеру в поезде. Параметры train, kind. */
    static String currentTrainWagons() {
        return """
                select train_wagon.wagon
                from train_wagon
                where train_wagon.train = :train and train_wagon.kind = :kind and train_wagon.dend is null
                order by train_wagon.num
                """;
    }

}
