package kz.zhsr.app.service;

/**
 * SQL данных вагонов состава на момент ({@link TrainMomentService}).
 */
final class TrainMomentSql {

    private TrainMomentSql() {
    }

    /** Расположение вагонов на момент по журналу. Параметры wagons, at. */
    static String locations() {
        return """
                select wagon_location.wagon, wagon_location.location_type, wagon_location.trip,
                       coalesce(wagon_location.station, wagon_location.depot, wagon_location.yard,
                                wagon_location.trip) as place,
                       coalesce(wagon_location.station, depot.station, yard.station) as station
                from wagon_location
                left join depot on depot.id = wagon_location.depot
                left join yard on yard.id = wagon_location.yard
                where wagon_location.wagon = any(:wagons) and tstzrange(wagon_location.dbeg, wagon_location.dend) @> :at
                """;
    }

    /** Состояние вагонов на момент по журналу и его начало. Параметры wagons, at. */
    static String statuses() {
        return """
                select wagon_status.wagon, wagon_status.wagon_status_type, wagon_status.dbeg
                from wagon_status
                where wagon_status.wagon = any(:wagons) and tstzrange(wagon_status.dbeg, wagon_status.dend) @> :at
                """;
    }

    /** Ответственные вагонов на момент по журналу (слой fact), по ФИО. Параметры wagons, at, fact. */
    static String responsibleUsrs() {
        return """
                select wagon_responsible.wagon, wagon_responsible_usr.usr
                from wagon_responsible
                join wagon_responsible_usr on wagon_responsible_usr.wagon_responsible = wagon_responsible.id
                join usr on usr.id = wagon_responsible_usr.usr
                where wagon_responsible.wagon = any(:wagons) and wagon_responsible.kind = :fact
                  and tstzrange(wagon_responsible.dbeg, wagon_responsible.dend) @> :at
                order by usr.full_name, usr.login
                """;
    }

    /**
     * Рейсы в статусах «план» и «в пути», в поезде или на самих вагонах которых есть вагоны wagons: поезд, маршрут, плановые
     * отправление и прибытие. Параметры wagons, planned, inProgress.
     */
    static String trips() {
        return """
                select trip.id, trip.train, trip.route, trip.trip_status_type, trip.planned_dt,
                       trip.planned_dt + make_interval(mins => %s) as arrival
                from trip
                join route on route.id = trip.route
                where trip.trip_status_type in (:planned, :inProgress) and trip.train is not null
                  and (exists (select 1 from train_wagon
                               where train_wagon.train = trip.train and train_wagon.wagon = any(:wagons)
                                 and (train_wagon.dend is null or train_wagon.dend > trip.planned_dt))
                       or exists (select 1 from wagon_info
                                  where wagon_info.trip = trip.id and wagon_info.wagon = any(:wagons)))
                """.formatted(RouteSql.DURATION);
    }

    /** Вагоны из wagons в составе поезда train слоя kind на момент at. Параметры train, kind, at, wagons. */
    static String composition() {
        return """
                select train_wagon.wagon
                from train_wagon
                where train_wagon.train = :train and train_wagon.kind = :kind and train_wagon.wagon = any(:wagons)
                  and train_wagon.dbeg <= :at and (train_wagon.dend is null or train_wagon.dend > :at)
                """;
    }

    /** Проводники бригады рейса trip с категорией category на момент at. Параметры trip, category, at. */
    static String crewWithCategory() {
        return """
                select distinct trip_crew.usr
                from trip_crew
                join usr_category on usr_category.usr = trip_crew.usr
                where trip_crew.trip = :trip and usr_category.category_type = :category
                  and tstzrange(usr_category.dbeg, usr_category.dend) @> :at
                """;
    }

}
