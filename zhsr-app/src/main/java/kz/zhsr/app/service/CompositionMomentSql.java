package kz.zhsr.app.service;

/**
 * SQL данных вагонов состава на момент ({@link CompositionMomentService}).
 */
final class CompositionMomentSql {

    private CompositionMomentSql() {
    }

    /** Расположение вагонов на момент по журналу. Параметры wagons, at. */
    static String locations() {
        return """
                select wagon_location.wagon, wagon_location.location_type, wagon_location.trip_route,
                       coalesce(wagon_location.station, wagon_location.depot, wagon_location.yard,
                                wagon_location.trip_route) as place,
                       wagon_location.station as station
                from wagon_location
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
     * Маршруты рейса в статусах «план» и «выполняется», в составе которых или на самих вагонах которых есть вагоны
     * wagons: маршрут, плановые отправление и прибытие. Параметры wagons, planned, inProgress.
     */
    static String tripRoutes() {
        return """
                select trip_route.id, trip_route.route, trip_route.trip_status_type, trip_route.planned_dt,
                       trip_route.planned_dt + make_interval(mins => %s) as arrival
                from trip_route
                join route on route.id = trip_route.route
                where trip_route.trip_status_type in (:planned, :inProgress)
                  and (exists (select 1 from trip_route_wagon
                               where trip_route_wagon.trip_route = trip_route.id
                                 and trip_route_wagon.wagon = any(:wagons))
                       or exists (select 1 from wagon_info
                                  where wagon_info.trip_route = trip_route.id and wagon_info.wagon = any(:wagons)))
                """.formatted(RouteSql.DURATION);
    }

    /**
     * Вагоны из wagons в составе маршрута рейса tripRoute слоя kind на момент at. Параметры tripRoute, kind, at,
     * wagons.
     */
    static String composition() {
        return """
                select trip_route_wagon.wagon
                from trip_route_wagon
                where trip_route_wagon.trip_route = :tripRoute and trip_route_wagon.kind = :kind
                  and trip_route_wagon.wagon = any(:wagons)
                  and trip_route_wagon.dbeg <= :at and (trip_route_wagon.dend is null or trip_route_wagon.dend > :at)
                """;
    }

    /** Проводники бригады рейса trip, у которых на момент at категория с пометкой senior. Параметры trip, senior, at. */
    static String crewWithCategory() {
        return """
                select distinct trip_crew.usr
                from trip_crew
                join usr_category on usr_category.usr = trip_crew.usr
                join category_type on category_type.id = usr_category.category_type
                where trip_crew.trip = :trip and""" + TagSql.has("category_type.code", "senior") + """
                  and tstzrange(usr_category.dbeg, usr_category.dend) @> :at
                """;
    }

}
