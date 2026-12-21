package kz.zhsr.app.service;

import java.util.List;

/**
 * SQL рейса и маршрутов рейса, бригады, отправления и прибытия ({@link TripService}) и прицепки в рейсе
 * ({@link CouplingService}).
 */
final class TripSql {

    // плановое прибытие маршрута рейса: плановое отправление плюс время в пути маршрута (по станциям маршрута, мин)
    private static final String ARRIVAL = CompositionSql.ARRIVAL + " as arrival";

    // конец дежурства бригады рейса trip_crew.trip: самое позднее фактическое прибытие маршрутов рейса
    private static final String CREW_END = "(select max(trip_route.arrived_dt) from trip_route"
            + " where trip_route.trip = trip_crew.trip)";

    // старший проводник: текущая категория сотрудника usr
    private static final String SENIOR = "exists (select 1 from usr_category"
            + " join category_type on category_type.id = usr_category.category_type"
            + " where usr_category.usr = usr.id and usr_category.dend is null and "
            + TagSql.has("category_type.code", "senior") + ") as senior";

    private TripSql() {
    }

    /**
     * Первое изменение после отметки отправления или прибытия маршрута рейса: записи журналов вагонов, которые были в
     * составе маршрута рейса в момент отметки (расположение, состояние, факт ответственных), операции с составом
     * маршрута рейса - позже отметки; номер вагона и время. Записи, которые открыла сама отметка, начинаются временем
     * отметки и не попадают. Прицепка вагона после прибытия к другому маршруту рейса меняет расположение вагона и тоже
     * попадает. Параметры: tripRoute, since - время отметки, fact - слой «факт» журнала ответственных, routeFact -
     * слой «факт» участия в составе и журнала состава.
     */
    static String changesAfter() {
        String inRoute = """
                trip_route_wagon.trip_route = :tripRoute and trip_route_wagon.kind = :routeFact
                  and trip_route_wagon.dbeg <= :since
                  and (trip_route_wagon.dend is null or trip_route_wagon.dend >= :since)""";
        return """
                select wagon.number, wagon_location.dbeg
                from trip_route_wagon
                join wagon_location on wagon_location.wagon = trip_route_wagon.wagon
                join wagon on wagon.id = trip_route_wagon.wagon
                where %1$s and wagon_location.dbeg > :since
                union all
                select wagon.number, wagon_status.dbeg
                from trip_route_wagon
                join wagon_status on wagon_status.wagon = trip_route_wagon.wagon
                join wagon on wagon.id = trip_route_wagon.wagon
                where %1$s and wagon_status.dbeg > :since
                union all
                select wagon.number, trip_route_wagon_change.dt
                from trip_route_wagon_change
                join trip_route_wagon_change_item
                  on trip_route_wagon_change_item.trip_route_wagon_change = trip_route_wagon_change.id
                join wagon on wagon.id = trip_route_wagon_change_item.wagon
                where trip_route_wagon_change.trip_route = :tripRoute and trip_route_wagon_change.kind = :routeFact
                  and trip_route_wagon_change.dt > :since
                union all
                select wagon.number, trip_route_wagon_change.dt
                from trip_route_wagon
                join trip_route_wagon_change_item on trip_route_wagon_change_item.wagon = trip_route_wagon.wagon
                join trip_route_wagon_change
                  on trip_route_wagon_change.id = trip_route_wagon_change_item.trip_route_wagon_change
                join wagon on wagon.id = trip_route_wagon.wagon
                where %1$s and trip_route_wagon_change.kind = :routeFact and trip_route_wagon_change.dt > :since
                union all
                select wagon.number, wagon_responsible.dbeg
                from trip_route_wagon
                join wagon_responsible on wagon_responsible.wagon = trip_route_wagon.wagon
                join wagon on wagon.id = trip_route_wagon.wagon
                where %1$s and wagon_responsible.kind = :fact and wagon_responsible.dbeg > :since
                order by dbeg
                limit 1
                """.formatted(inRoute);
    }

    /**
     * Маршрут рейса с маршрутом. Поля: id, trip, seq, route, route_number, name, trip_status_type, transport_type,
     * duration, planned_dt, departed_dt, arrived_dt, departure_marked_dt, arrival_marked_dt, departure, arrival.
     * Параметр: id.
     */
    static String tripRoute() {
        return ROUTE_SELECT + " where trip_route.id = :id";
    }

    /** Маршруты рейса trip по порядку, поля - как у {@link #tripRoute}. Параметр: trip. */
    static String tripRoutes() {
        return ROUTE_SELECT + " where trip_route.trip = :trip order by trip_route.seq";
    }

    /**
     * Маршруты рейсов trips по порядку для строки рейса ({@link kz.zhsr.app.dto.trip.TripRouteItem}). Параметр: trips.
     */
    static String tripRoutesOf() {
        return """
                select trip_route.id, trip_route.trip, trip_route.seq, trip_route.route, route.route_number,
                       route.name, route.transport_type, trip_route.trip_status_type, %s as duration, trip_route.planned_dt,
                       trip_route.departed_dt, trip_route.arrived_dt, trip_route.departure_marked_dt,
                       trip_route.arrival_marked_dt
                from trip_route
                join route on route.id = trip_route.route
                where trip_route.trip = any(:trips)
                order by trip_route.seq
                """.formatted(RouteSql.DURATION);
    }

    private static final String ROUTE_SELECT = """
            select trip_route.id, trip_route.trip, trip_route.seq, trip_route.route, route.route_number, route.name,
                   trip_route.trip_status_type, route.transport_type, %1$s as duration, trip_route.planned_dt,
                   trip_route.departed_dt, trip_route.arrived_dt, trip_route.departure_marked_dt,
                   trip_route.arrival_marked_dt,
                   coalesce(trip_route.departed_dt, trip_route.planned_dt) as departure,
                   %2$s
            from trip_route
            join route on route.id = trip_route.route""".formatted(RouteSql.DURATION, ARRIVAL);

    /**
     * Есть ли у маршрута рейса данные, из-за которых его не удаляют, а отменяют: операции с составом, участие вагонов,
     * ответственные, готовность, проверки, заявки, расположение вагонов и сотрудников, пробег, подписки. Параметр:
     * tripRoute.
     */
    static String routeData() {
        return "select (" + String.join(" or ", List.of("trip_route_wagon_change", "trip_route_wagon",
                        "wagon_responsible", "trip_route_ready", "check_list", "repair_request", "wagon_location",
                        "usr_location", "wagon_run", "trip_route_geo_location", "tg_trip_route_subscription").stream()
                .map(table -> "exists (select 1 from " + table + " where " + table + ".trip_route = :tripRoute)")
                .toList()) + ") as used";
    }

    /**
     * Сотрудники из usrs, которые сейчас в расположении «рейс» на одном из маршрутов рейса trip. Поле usr. Параметры:
     * usrs, trip.
     */
    static String travelling() {
        return """
                select usr_location.usr
                from usr_location
                join trip_route on trip_route.id = usr_location.trip_route
                where usr_location.usr = any(:usrs) and usr_location.dend is null and trip_route.trip = :trip
                """;
    }

    /** Сотрудники, которые сейчас в расположении «рейс» на маршруте рейса tripRoute. Поле usr. Параметр: tripRoute. */
    static String onRoute() {
        return """
                select usr_location.usr
                from usr_location
                where usr_location.trip_route = :tripRoute and usr_location.dend is null
                """;
    }

    /**
     * Станции маршрутов со станцией и её участком: route, id (route_station), seq, station, section, arrival_min,
     * departure_min, have_stop - по маршруту и порядку; станции следования - для перехода времени через полночь.
     * Параметр: routes.
     */
    static String stops() {
        return """
                select route_station.route, route_station.id, route_station.seq, route_station.station,
                       station.section, route_station.arrival_min, route_station.departure_min, route_station.have_stop
                from route_station
                join station on station.id = route_station.station
                where route_station.route = any(:routes)
                order by route_station.route, route_station.seq
                """;
    }

    /**
     * Действующие строки бригады рейса: в рейсе в статусе «план» и «выполняется» - незакрытые, в закончившемся - и
     * закрытые прибытием последнего маршрута рейса. Параметры: trip, senior - категория «старший проводник».
     */
    static String crew() {
        return """
                select trip_crew.id, trip_crew.usr, trip_crew.crew_duty_type,
                       %s
                from trip_crew
                join usr on usr.id = trip_crew.usr
                where trip_crew.trip = :trip
                  and (trip_crew.dend is null or trip_crew.dend = %s)
                order by usr.full_name, usr.login
                """.formatted(SENIOR, CREW_END);
    }

    /**
     * Должности рейса с отметкой «не требуется»: действующие строки бригады без сотрудника. Поле crew_duty_type.
     * Параметр: trip.
     */
    static String notRequired() {
        return """
                select trip_crew.crew_duty_type
                from trip_crew
                where trip_crew.trip = :trip and trip_crew.usr is null
                  and (trip_crew.dend is null or trip_crew.dend = %s)
                order by trip_crew.crew_duty_type
                """.formatted(CREW_END);
    }

    /**
     * Чек-листы проверки бригады по маршрутам рейса с шаблоном с пометкой MEDICAL или BRIEFING: маршрут рейса,
     * сотрудник (null - проверка рейса целиком), пометки шаблона (code, может быть несколько через запятую), по времени
     * начала. Параметры: trip, medical, briefing.
     */
    static String crewCheckLists() {
        return """
                select check_list.id, check_list.trip_route, check_list.usr, check_list_template.code
                from check_list
                join check_list_template on check_list_template.id = check_list.check_list_template
                join trip_route on trip_route.id = check_list.trip_route
                where trip_route.trip = :trip
                  and (""" + TagSql.has("check_list_template.code", "medical") + " or "
               + TagSql.has("check_list_template.code", "briefing") + """
                  )
                order by check_list.created_dt, check_list.id
                """;
    }

    /**
     * Проводники узла станции отправления и уже назначенные в рейс. Параметры: trip, staff - сотрудники узла
     * ({@link SectionService#staff}), duty - должность «проводник», role - роль «проводник», senior, ourOrganization -
     * наша организация: в рейс назначают только её сотрудников.
     */
    static String conductorCandidates() {
        return """
                select usr.id,
                       %s
                from usr
                where usr.id in (select trip_crew.usr from trip_crew
                                 where trip_crew.trip = :trip and trip_crew.crew_duty_type = :duty)
                   or (not usr.disabled and usr.organization = :ourOrganization
                       and exists (select 1 from usr_role
                                   where usr_role.usr = usr.id and usr_role.role_type = :role)
                       and usr.id = any(:staff))
                order by usr.full_name, usr.login
                """.formatted(SENIOR);
    }

    /**
     * Рейсы, где сотрудник записан с должностью, в том числе сменённый (закрытая строка). Поле trip. Параметры: usr,
     * duty.
     */
    static String wasDutyTrips() {
        return """
                select distinct trip_crew.trip
                from trip_crew
                where trip_crew.usr = :usr and trip_crew.crew_duty_type = :duty
                """;
    }

    /**
     * Рейсы, где сотрудник - действующий ЛНП или ПЭМ: строка не закрыта, а в прибывшем рейсе закрыта прибытием
     * последнего маршрута рейса (закрытая сменой - нет). Поле trip. Параметры: usr, duty.
     */
    static String lnpTrips() {
        return """
                select trip_crew.trip
                from trip_crew
                where trip_crew.usr = :usr and trip_crew.crew_duty_type = :duty
                  and (trip_crew.dend is null or trip_crew.dend = %s)
                """.formatted(CREW_END);
    }

    /**
     * Сотрудник - действующий в рейсе с должностью (см. {@link #lnpTrips}). Параметры: trip, usr, duty.
     */
    static String duty() {
        return """
                select trip_crew.id
                from trip_crew
                where trip_crew.trip = :trip and trip_crew.usr = :usr and trip_crew.crew_duty_type = :duty
                  and (trip_crew.dend is null or trip_crew.dend = %s)
                limit 1
                """.formatted(CREW_END);
    }

    /**
     * Сотрудник записан в рейсе с должностью, в том числе сменённый (закрытая строка). Параметры: trip, usr, duty.
     */
    static String wasDuty() {
        return """
                select trip_crew.id
                from trip_crew
                where trip_crew.trip = :trip and trip_crew.usr = :usr and trip_crew.crew_duty_type = :duty
                limit 1
                """;
    }

    /**
     * Строки бригады рейса с должностью начальника поезда и ПЭМ, в том числе закрытые сменой. Поля: id, usr,
     * crew_duty_type, dbeg, dend. Параметры: trip, duties.
     */
    static String dutyRows() {
        return """
                select trip_crew.id, trip_crew.usr, trip_crew.crew_duty_type, trip_crew.dbeg, trip_crew.dend
                from trip_crew
                where trip_crew.trip = :trip and trip_crew.crew_duty_type = any(:duties)
                order by trip_crew.dbeg nulls first, trip_crew.id
                """;
    }

    /**
     * Сотрудники для диалога смены начальника поезда или ПЭМ: все включённые и вся бригада рейса; роль на должность не
     * проверяется. Поле id. Параметры: current - сотрудники бригады, ourOrganization - наша организация: в рейс
     * назначают только её сотрудников.
     */
    static String dutyCandidates() {
        return """
                select usr.id
                from usr
                where usr.id = any(:current) or (not usr.disabled and usr.organization = :ourOrganization)
                order by usr.full_name, usr.login
                """;
    }

    /**
     * Первая строка бригады, открытая после времени since (смена после отправления). Поле dbeg. Параметры: trip, since.
     */
    static String crewChangeAfter() {
        return """
                select trip_crew.dbeg
                from trip_crew
                where trip_crew.trip = :trip and trip_crew.dbeg > :since
                order by trip_crew.dbeg
                limit 1
                """;
    }

    /**
     * Включённые сотрудники нашей организации с ролью. Параметры: role, ourOrganization.
     */
    static String staffCandidates() {
        return """
                select usr.id
                from usr
                join usr_role on usr_role.usr = usr.id
                where usr_role.role_type = :role and not usr.disabled and usr.organization = :ourOrganization
                order by usr.full_name, usr.login
                """;
    }

    /**
     * Другие рейсы, в бригадах которых состоят сотрудники. Поля: usr, trip, planned_dt - плановое отправление рейса,
     * arrival - до какого времени рейс занимает сотрудника: фактическое прибытие последнего маршрута рейса, а если его
     * нет - самое позднее плановое прибытие неотменённых маршрутов рейса; сменённого в рейсе - до смены. Параметры:
     * usrs, trip - кроме этого рейса, states, cancelled.
     */
    static String otherTrips() {
        return """
                select distinct trip_crew.usr, trip_crew.trip, trip.planned_dt,
                       least(coalesce(%s, %s),
                             coalesce(trip_crew.dend, 'infinity'::timestamptz)) as arrival
                from trip_crew
                join trip on trip.id = trip_crew.trip
                where trip_crew.usr = any(:usrs) and trip_crew.trip <> :trip
                  and trip.trip_status_type = any(:states)
                """.formatted(TRIP_ARRIVED, TRIP_ARRIVAL);
    }

    // фактическое прибытие рейса trip: прибытие последнего маршрута рейса, если все неотменённые прибыли
    private static final String TRIP_ARRIVED = """
            (select max(trip_route.arrived_dt) from trip_route
             where trip_route.trip = trip.id and trip.trip_status_type = :done)""";

    // плановое прибытие рейса trip: самое позднее плановое прибытие неотменённых маршрутов рейса
    private static final String TRIP_ARRIVAL = """
            (select max(%s) from trip_route join route on route.id = trip_route.route
             where trip_route.trip = trip.id and trip_route.trip_status_type <> :cancelled)"""
            .formatted(CompositionSql.ARRIVAL);

    /**
     * Рейс со временем: id, trip_status_type, planned_dt, arrival - плановое прибытие рейса (самое позднее плановое
     * прибытие неотменённых маршрутов рейса), arrived_dt - фактическое прибытие рейса (null - рейс не выполнен).
     * Параметры: id, done, cancelled.
     */
    static String trip() {
        return """
                select trip.id, trip.trip_status_type, trip.planned_dt, %s as arrival, %s as arrived_dt
                from trip
                where trip.id = :id
                """.formatted(TRIP_ARRIVAL, TRIP_ARRIVED);
    }

    /**
     * Вагоны участка: на его станциях, в его депо и парках отстоя - для прицепки. Поле station - станция, если вагон
     * стоит на станции. Параметры: stations - станции участка, section - участок.
     */
    static String attachCandidates() {
        return """
                select wagon_info.wagon, wagon.number, wagon.wagon_type, wagon_info.location_type,
                       coalesce(wagon_info.station, wagon_info.depot, wagon_info.yard) as place,
                       wagon_info.station as station,
                       wagon_info.wagon_status_type
                from wagon
                join wagon_info on wagon_info.wagon = wagon.id
                left join depot on depot.id = wagon_info.depot
                left join yard on yard.id = wagon_info.yard
                where (wagon_info.station = any(:stations) or depot.section = :section or yard.section = :section)
                  and (wagon.dend is null or wagon.dend >= current_date)
                order by wagon.number
                """;
    }

}
