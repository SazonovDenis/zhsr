package kz.zhsr.app.service;

/**
 * SQL формирования рейса, бригады, отправления и прибытия ({@link TripService}) и прицепки в рейсе
 * ({@link CouplingService}).
 */
final class TripSql {

    // плановое прибытие: плановое отправление плюс время в пути маршрута (по станциям маршрута, мин)
    private static final String ARRIVAL = "trip.planned_dt + make_interval(mins => " + RouteSql.DURATION + ") as arrival";

    // старший проводник: текущая категория сотрудника usr
    private static final String SENIOR = "exists (select 1 from usr_category"
            + " join category_type on category_type.id = usr_category.category_type"
            + " where usr_category.usr = usr.id and usr_category.dend is null and "
            + TagSql.has("category_type.code", "senior") + ") as senior";

    private TripSql() {
    }

    /**
     * Первое изменение после отметки отправления или прибытия: записи журналов вагонов, которые были в поезде в момент
     * отметки (расположение, состояние, факт ответственных), операции с составом поезда - позже отметки; номер вагона и
     * время. Записи, которые открыла сама отметка, начинаются временем отметки и не попадают. Параметры: train,
     * since - время отметки, fact - слой «факт» журнала ответственных, trainFact - слой «факт» участия в поезде и
     * журнала поезда.
     */
    static String changesAfter() {
        String inTrain = """
                train_wagon.train = :train and train_wagon.kind = :trainFact and train_wagon.dbeg <= :since
                  and (train_wagon.dend is null or train_wagon.dend > :since)""";
        return """
                select wagon.number, wagon_location.dbeg
                from train_wagon
                join wagon_location on wagon_location.wagon = train_wagon.wagon
                join wagon on wagon.id = train_wagon.wagon
                where %1$s and wagon_location.dbeg > :since
                union all
                select wagon.number, wagon_status.dbeg
                from train_wagon
                join wagon_status on wagon_status.wagon = train_wagon.wagon
                join wagon on wagon.id = train_wagon.wagon
                where %1$s and wagon_status.dbeg > :since
                union all
                select wagon.number, train_wagon_change.dt
                from train_wagon_change
                join train_wagon_change_item on train_wagon_change_item.train_wagon_change = train_wagon_change.id
                join wagon on wagon.id = train_wagon_change_item.wagon
                where train_wagon_change.train = :train and train_wagon_change.kind = :trainFact
                  and train_wagon_change.dt > :since
                union all
                select wagon.number, wagon_responsible.dbeg
                from train_wagon
                join wagon_responsible on wagon_responsible.wagon = train_wagon.wagon
                join wagon on wagon.id = train_wagon.wagon
                where %1$s and wagon_responsible.kind = :fact and wagon_responsible.dbeg > :since
                order by dbeg
                limit 1
                """.formatted(inTrain);
    }

    /**
     * Рейс с маршрутом и поездом. Параметр: id.
     */
    static String trip() {
        return """
                select trip.id, trip.route, trip.train, route.train_number, route.name, trip.trip_status_type,
                       route.transport_type, %1$s as duration, trip.planned_dt, trip.departed_dt,
                       trip.arrived_dt, trip.departure_marked_dt, trip.arrival_marked_dt,
                       coalesce(trip.departed_dt, trip.planned_dt) as departure,
                       %2$s
                from trip
                join route on route.id = trip.route
                where trip.id = :id
                """.formatted(RouteSql.DURATION, ARRIVAL);
    }

    /**
     * Действующие строки бригады рейса: в рейсе в статусе «план» и «выполняется» - незакрытые, в закончившемся - и
     * закрытые прибытием. Параметры: trip, senior - категория «старший проводник», arrived - время прибытия рейса
     * (null - рейс не прибыл).
     */
    static String crew() {
        return """
                select trip_crew.id, trip_crew.usr, trip_crew.crew_duty_type,
                       %s
                from trip_crew
                join usr on usr.id = trip_crew.usr
                where trip_crew.trip = :trip
                  and (trip_crew.dend is null or trip_crew.dend = :arrived)
                order by usr.full_name, usr.login
                """.formatted(SENIOR);
    }

    /**
     * Должности рейса с отметкой «не требуется»: действующие строки бригады без сотрудника. Поле crew_duty_type.
     * Параметры: trip, arrived - как у {@link #crew}.
     */
    static String notRequired() {
        return """
                select trip_crew.crew_duty_type
                from trip_crew
                where trip_crew.trip = :trip and trip_crew.usr is null
                  and (trip_crew.dend is null or trip_crew.dend = :arrived)
                order by trip_crew.crew_duty_type
                """;
    }

    /**
     * Чек-листы проверки бригады по рейсу с шаблоном с пометкой MEDICAL или BRIEFING: сотрудник (null - проверка
     * рейса целиком), пометки шаблона (code, может быть несколько через запятую), по времени начала. Параметры: trip,
     * medical, briefing.
     */
    static String crewCheckLists() {
        return """
                select check_list.id, check_list.usr, check_list_template.code
                from check_list
                join check_list_template on check_list_template.id = check_list.check_list_template
                where check_list.trip = :trip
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
     * Рейсы, где сотрудник - действующий начальник поезда или ПЭМ: строка не закрыта, а в прибывшем рейсе закрыта
     * прибытием (закрытая сменой - нет). Поле trip. Параметры: usr, duty.
     */
    static String lnpTrips() {
        return """
                select trip_crew.trip
                from trip_crew
                join trip on trip.id = trip_crew.trip
                where trip_crew.usr = :usr and trip_crew.crew_duty_type = :duty
                  and (trip_crew.dend is null or trip_crew.dend = trip.arrived_dt)
                """;
    }

    /**
     * Сотрудник - действующий в рейсе с должностью (см. {@link #lnpTrips}). Параметры: trip, usr, duty.
     */
    static String duty() {
        return """
                select trip_crew.id
                from trip_crew
                join trip on trip.id = trip_crew.trip
                where trip_crew.trip = :trip and trip_crew.usr = :usr and trip_crew.crew_duty_type = :duty
                  and (trip_crew.dend is null or trip_crew.dend = trip.arrived_dt)
                limit 1
                """;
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
     * Другие рейсы, в бригадах которых состоят сотрудники. Параметры: usrs, trip - кроме этого рейса, states. arrival -
     * до какого времени рейс занимает сотрудника: фактическое прибытие, а если его нет - плановое; сменённого в
     * рейсе - до смены.
     */
    static String otherTrips() {
        return """
                select distinct trip_crew.usr, trip_crew.trip, route.train_number, route.name, trip.planned_dt,
                       least(coalesce(trip.arrived_dt, trip.planned_dt + make_interval(mins => %s)),
                             coalesce(trip_crew.dend, 'infinity'::timestamptz)) as arrival
                from trip_crew
                join trip on trip.id = trip_crew.trip
                join route on route.id = trip.route
                where trip_crew.usr = any(:usrs) and trip_crew.trip <> :trip
                  and trip.trip_status_type = any(:states)
                """.formatted(RouteSql.DURATION);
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

    /**
     * Время в пути маршрута, мин. Параметр: route.
     */
    static String routeDuration() {
        return "select %s as duration from route where route.id = :route".formatted(RouteSql.DURATION);
    }

    /**
     * Рейсы поезда с началом и концом: фактическим или плановым. Параметры: train, states.
     */
    static String trainTrips() {
        return """
                select trip.id, route.train_number, route.name,
                       coalesce(trip.departed_dt, trip.planned_dt) as beg,
                       coalesce(trip.arrived_dt, trip.planned_dt + make_interval(mins => %s)) as fin
                from trip
                join route on route.id = trip.route
                where trip.train = :train and trip.trip_status_type = any(:states)
                """.formatted(RouteSql.DURATION);
    }

}
