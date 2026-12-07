package kz.zhsr.app.service;

/**
 * SQL отметок готовности рейса ({@link TripReadyService}).
 */
final class TripReadySql {

    private TripReadySql() {
    }

    /**
     * Текущие отметки готовности рейсов: рейс, роль, кто, готов, когда. Параметры: trips.
     */
    static String current() {
        return """
                select trip_ready.trip, trip_ready.role_type, trip_ready.usr, trip_ready.ready, trip_ready.dbeg
                from trip_ready
                where trip_ready.trip = any(:trips) and trip_ready.dend is null
                order by trip_ready.dbeg
                """;
    }

    /**
     * Закрыть текущую отметку роли в рейсе. Параметры: trip, role, time.
     */
    static String closeCurrent() {
        return """
                update trip_ready set dend = :time
                where trip = :trip and role_type = :role and dend is null
                """;
    }

    /**
     * Рейсы из списка, в которых сотрудник - действующий начальник поезда. Параметры: trips, usr, duty.
     */
    static String chiefTrips() {
        return """
                select trip_crew.trip
                from trip_crew
                where trip_crew.trip = any(:trips) and trip_crew.usr = :usr and trip_crew.crew_duty_type = :duty
                  and trip_crew.dend is null
                """;
    }
}
