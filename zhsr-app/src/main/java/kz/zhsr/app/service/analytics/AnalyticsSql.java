package kz.zhsr.app.service.analytics;

import kz.zhsr.app.service.TagSql;

/**
 * SQL {@link AnalyticsService}. Параметры запросов - в описании каждого метода.
 */
final class AnalyticsSql {

    private AnalyticsSql() {
    }

    /**
     * Участие в отправленных маршрутах рейса: строка на маршрут рейса - usr, crew_duty_type, departed_dt и часы
     * маршрута по обязанности (route.lnp_hours для ЛНП, route.conductor_hours для проводника); бригада рейса едет всеми
     * его маршрутами. Параметры: from - начало периода по departed_dt, lnp, conductor - обязанности CrewDuty.
     */
    static String crewHours() {
        return """
                select trip_crew.usr, trip_crew.crew_duty_type, trip_route.departed_dt,
                       case when trip_crew.crew_duty_type = :lnp then route.lnp_hours
                            else route.conductor_hours end as hours
                from trip_crew
                join trip_route on trip_route.trip = trip_crew.trip
                join route on route.id = trip_route.route
                where trip_route.departed_dt >= :from and trip_crew.usr is not null
                  and trip_crew.crew_duty_type in (:lnp, :conductor)""";
    }

    /** Текущие депо сотрудников: usr, depot (usr_relation с dend is null и депо). Без параметров. */
    static String currentDepots() {
        return "select usr, depot from usr_relation where dend is null and depot is not null";
    }

    /**
     * Вагоны в эксплуатации на момент at: wagon, depot (депо приписки, wagon_relation), last_check_dt, last_equip_dt, last_trip_dt. Рейс вагона - отправленный маршрут
     * рейса, в составе которого вагон числился по факту между отправлением и прибытием (прибытия нет - по момент at). Нулевые
     * описи передачи без имущества (transfer_check_list) в last_equip_dt не учитываются.
     * Параметры: fact - слой «факт» участия, equip - пометка шаблонов описей (check_list_template.code), at - момент;
     * позднее него ничего не учитывается, day - дата момента at.
     */
    static String lastChecks() {
        return """
                select wagon_info.wagon, wagon_relation.depot,
                       (select max(check_list.completed_dt) from check_list
                        join check_list_template on check_list_template.id = check_list.check_list_template
                        where check_list.wagon = wagon.id and check_list.completed_dt <= :at
                          and not """ + TagSql.has("check_list_template.code", "equip") + """
                       ) as last_check_dt,
                       (select max(check_list.completed_dt) from check_list
                        join check_list_template on check_list_template.id = check_list.check_list_template
                        where check_list.wagon = wagon.id and check_list.completed_dt <= :at
                          and """ + TagSql.has("check_list_template.code", "equip") + """
                          and not exists (select 1 from transfer_check_list
                                          where transfer_check_list.check_list = check_list.id)) as last_equip_dt,
                       (select max(trip_route.departed_dt) from trip_route_wagon
                        join trip_route on trip_route.id = trip_route_wagon.trip_route
                        where trip_route_wagon.wagon = wagon.id and trip_route_wagon.kind = :fact
                          and trip_route.departed_dt <= :at
                          and trip_route_wagon.dbeg <= :at
                          and (trip_route.arrived_dt is null or trip_route_wagon.dbeg <= trip_route.arrived_dt)
                          and (trip_route_wagon.dend is null or trip_route_wagon.dend > trip_route.departed_dt))
                           as last_trip_dt
                from wagon_info
                join wagon on wagon.id = wagon_info.wagon
                left join wagon_relation on wagon_relation.wagon = wagon.id and wagon_relation.dend is null
                where (wagon.dbeg is null or wagon.dbeg <= :day)
                  and (wagon.dend is null or wagon.dend >= :day)
                order by wagon.number""";
    }

    /**
     * Заявки: created_dt, done_dt - начало последнего выполнения; null - заявка сейчас не выполнена и не закрыта.
     * Параметры: from - начало периода по created_dt, done и closed - статусы RequestStatus, service - служба (только
     * при byService).
     */
    static String requests(boolean byService) {
        return """
                select repair_request.created_dt,
                       case when repair_request_info.request_status_type in (:done, :closed)
                            then (select max(repair_request_status.dbeg) from repair_request_status
                                  where repair_request_status.repair_request = repair_request.id
                                    and repair_request_status.request_status_type = :done)
                       end as done_dt
                from repair_request
                join repair_request_info on repair_request_info.repair_request = repair_request.id
                where repair_request.created_dt >= :from"""
                + (byService ? " and repair_request_info.service = :service" : "");
    }

    /**
     * Взятия в работу и выполнения заявок по порядку: repair_request, dbeg, request_status_type, executor_usr -
     * исполнитель заявки в момент dbeg; null - исполнителя не было. Параметры: from - начало периода по
     * repair_request.created_dt, service - служба, inProgress и done - статусы RequestStatus.
     */
    static String execution() {
        return """
                select repair_request_status.repair_request, repair_request_status.dbeg,
                       repair_request_status.request_status_type, repair_request_executor.executor_usr
                from repair_request_status
                join repair_request on repair_request.id = repair_request_status.repair_request
                join repair_request_info on repair_request_info.repair_request = repair_request.id
                left join repair_request_executor on repair_request_executor.repair_request = repair_request.id
                     and repair_request_executor.dbeg <= repair_request_status.dbeg
                     and (repair_request_executor.dend is null
                          or repair_request_executor.dend > repair_request_status.dbeg)
                where repair_request.created_dt >= :from
                  and repair_request_info.service = :service
                  and repair_request_status.request_status_type in (:inProgress, :done)
                order by repair_request_status.repair_request, repair_request_status.dbeg, repair_request_status.id""";
    }

    /**
     * Взятия в работу и выполнения заявок всех служб по порядку: repair_request, service, fault_type, dbeg,
     * request_status_type, executor_usr - исполнитель заявки в момент dbeg; null - исполнителя не было. Параметры: from
     * и to - период [from, to) по repair_request.created_dt, inProgress, done и closed - статусы RequestStatus. Берутся
     * только заявки, которые сейчас в статусе done или closed.
     */
    static String workTime() {
        return """
                select repair_request_status.repair_request, repair_request_info.service, repair_request.fault_type,
                       repair_request_status.dbeg, repair_request_status.request_status_type,
                       repair_request_executor.executor_usr
                from repair_request_status
                join repair_request on repair_request.id = repair_request_status.repair_request
                join repair_request_info on repair_request_info.repair_request = repair_request.id
                left join repair_request_executor on repair_request_executor.repair_request = repair_request.id
                     and repair_request_executor.dbeg <= repair_request_status.dbeg
                     and (repair_request_executor.dend is null
                          or repair_request_executor.dend > repair_request_status.dbeg)
                where repair_request.created_dt >= :from
                  and repair_request.created_dt < :to
                  and repair_request_info.request_status_type in (:done, :closed)
                  and repair_request_status.request_status_type in (:inProgress, :done)
                order by repair_request_status.repair_request, repair_request_status.dbeg, repair_request_status.id""";
    }

    /** Отправленные рейсы: departed_dt. Параметр from - начало периода. */
    static String departures() {
        return "select departed_dt from trip where departed_dt >= :from";
    }
}
