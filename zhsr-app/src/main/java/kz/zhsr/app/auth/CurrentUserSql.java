package kz.zhsr.app.auth;

import kz.zhsr.app.service.RouteSql;
import kz.zhsr.app.service.TripLayerSql;

/**
 * SQL {@link CurrentUserService}: запросы с соединениями и условиями, которые не покрываются методами Db.
 * Параметры запросов - в описании каждого метода.
 */
final class CurrentUserSql {

    private CurrentUserSql() {
    }

    /**
     * Роли сотрудника (id, service) по названию роли. Параметр: usr.
     */
    static String roles() {
        return """
                select role_type.id, role_type.service
                from usr_role
                join role_type on role_type.id = usr_role.role_type
                where usr_role.usr = :usr
                order by role_type.text
                """;
    }

    /**
     * Текущая принадлежность сотрудника (depot, section) - незакрытая запись usr_relation: запись одна или её нет;
     * depot - депо, если принадлежность депо, иначе пусто; section - явный участок или участок станции, депо или парка
     * отстоя. Параметр: usr.
     */
    static String currentRelation() {
        return """
                select usr_relation.depot,
                       coalesce(usr_relation.section, depot.section, yard.section, station.section) as section
                from usr_relation
                left join depot on depot.id = usr_relation.depot
                left join yard on yard.id = usr_relation.yard
                left join station on station.id = usr_relation.station
                where usr_relation.usr = :usr and usr_relation.dend is null
                """;
    }

    /**
     * Рейс сотрудника из рейсов его бригады в статусе status, первый по order (выражение сортировки из кода, не от
     * пользователя). Поля - {@link #crewTrips}. Параметры: usr, status.
     */
    static String trip(String order) {
        return crewTrips("true", order) + "limit 1\n";
    }

    /**
     * Все рейсы в статусе status, где сотрудник в должности duty, по order. Поля - {@link #crewTrips}. Параметры: usr,
     * status, duty.
     */
    static String dutyTrips(String order) {
        return crewTrips("trip_crew.crew_duty_type = :duty", order);
    }

    /** Прибытие рейса: последнее прибытие его маршрутов рейса; null - ни один не прибыл. */
    static final String TRIP_ARRIVED = "(select max(trip_route.arrived_dt) from trip_route where trip_route.trip = trip.id)";

    /**
     * Рейсы бригады сотрудника в статусе status с условием condition. Поля: id, trip_status_type, planned_dt,
     * arrived_dt (прибытие рейса), crew_duty_type. Параметры: usr, status и параметры condition. Строки бригады -
     * действующие: сотрудник, которого сменили в рейсе, рейса не имеет.
     */
    private static String crewTrips(String condition, String order) {
        return """
                select trip.id, trip.trip_status_type, trip.planned_dt, %3$s as arrived_dt, trip_crew.crew_duty_type
                from trip_crew
                join trip on trip.id = trip_crew.trip
                where trip_crew.usr = :usr and trip.trip_status_type = :status and %1$s
                  and (trip_crew.dend is null or trip_crew.dend = %3$s)
                order by %2$s, trip_crew.crew_duty_type desc
                """.formatted(condition, order, TRIP_ARRIVED);
    }

    /**
     * Неотменённые маршруты рейса по порядку. Поля: id, trip_status_type, planned_dt, departed_dt, arrived_dt,
     * departure_marked_dt, arrival_marked_dt, route_number, name (маршрута), arrival (плановое прибытие: плановое
     * отправление плюс время в пути маршрута по его станциям). Параметры: trip, cancelled.
     */
    static String tripRoutes() {
        return """
                select trip_route.id, trip_route.trip_status_type, trip_route.planned_dt, trip_route.departed_dt,
                       trip_route.arrived_dt, trip_route.departure_marked_dt, trip_route.arrival_marked_dt,
                       route.route_number, route.name,
                       trip_route.planned_dt + make_interval(mins => %s) as arrival
                from trip_route
                join route on route.id = trip_route.route
                where trip_route.trip = :trip and trip_route.trip_status_type <> :cancelled
                order by trip_route.seq
                """.formatted(RouteSql.DURATION);
    }

    /**
     * Вагоны, за которые сотрудник отвечает на маршруты рейса trip: журнал ответственных (условие
     * {@link TripLayerSql#WHERE}), по номеру; вагон может повториться. Параметры: usr, trip и {@link TripLayerSql#params}.
     */
    static String tripWagons() {
        return """
                select wagon.id as wagon, wagon.number
                from wagon_responsible
                join wagon_responsible_usr on wagon_responsible_usr.wagon_responsible = wagon_responsible.id
                join wagon on wagon.id = wagon_responsible.wagon
                join trip_route on trip_route.trip = :trip
                where wagon_responsible_usr.usr = :usr and %s
                order by wagon.number
                """.formatted(TripLayerSql.WHERE);
    }

}
