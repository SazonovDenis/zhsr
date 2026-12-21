package kz.zhsr.app.service;

/**
 * SQL отметок готовности маршрута рейса ({@link TripReadyService}).
 */
final class TripReadySql {

    private TripReadySql() {
    }

    /**
     * Текущие отметки готовности маршрутов рейса: маршрут рейса, роль, кто, готов, когда. Параметры: tripRoutes.
     */
    static String current() {
        return """
                select trip_route_ready.trip_route, trip_route_ready.role_type, trip_route_ready.usr,
                       trip_route_ready.ready, trip_route_ready.dbeg
                from trip_route_ready
                where trip_route_ready.trip_route = any(:tripRoutes) and trip_route_ready.dend is null
                order by trip_route_ready.dbeg
                """;
    }

    /**
     * Рейсы из списка, в которых сотрудник - действующий ЛНП. Поле trip. Параметры: trips, usr, duty.
     */
    static String chiefTrips() {
        return """
                select trip_crew.trip
                from trip_crew
                where trip_crew.trip = any(:trips) and trip_crew.usr = :usr and trip_crew.crew_duty_type = :duty
                  and trip_crew.dend is null
                """;
    }

    /**
     * Маршруты рейса в статусе «план» рейсов из списка: рейс, маршрут рейса, порядок, маршрут. Параметры: trips,
     * planned.
     */
    static String plannedRoutes() {
        return """
                select trip_route.id, trip_route.trip, trip_route.seq, trip_route.route
                from trip_route
                where trip_route.trip = any(:trips) and trip_route.trip_status_type = :planned
                order by trip_route.trip, trip_route.seq
                """;
    }
}
