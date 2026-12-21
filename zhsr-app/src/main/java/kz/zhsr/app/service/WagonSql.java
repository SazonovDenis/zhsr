package kz.zhsr.app.service;

/**
 * SQL журнала вагона ({@link WagonService}), ответственных ({@link ResponsibleService}, {@link WagonJournal}) и пробега ({@link WagonRun}).
 */
final class WagonSql {

    private WagonSql() {
    }

    /** Общий пробег вагона в кэше: пробег на момент ввода плюс участки пробега. Параметр wagon. */
    static String updateRunKm() {
        return """
                update wagon_info
                set run_km = (select wagon.initial_run_km from wagon where wagon.id = :wagon)
                             + (select coalesce(sum(wagon_run.km), 0) from wagon_run
                                where wagon_run.wagon = :wagon)
                where wagon_info.wagon = :wagon
                """;
    }

    /** Акт передачи, который ждёт приёма по вагону. Параметры wagon, pending - статус «ожидает приёма». */
    static String pendingTransfer() {
        return """
                select transfer_wagon.id
                from transfer_wagon
                where transfer_wagon.wagon = :wagon and transfer_wagon.transfer_status_type = :pending
                limit 1
                """;
    }

    /**
     * Станция прибытия рейса: последняя остановка последнего неотменённого маршрута рейса. Параметры trip, cancelled -
     * статус «отменён».
     */
    static String tripArrivalStation() {
        return """
                select route_station.station
                from trip_route
                join route_station on route_station.route = trip_route.route and route_station.have_stop
                where trip_route.trip = :trip and trip_route.trip_status_type <> :cancelled
                order by trip_route.seq desc, route_station.seq desc
                limit 1
                """;
    }

    /**
     * Бригады рейсов, включённые сотрудники: действующие строки бригады (незакрытые или закрытые прибытием рейса).
     * Параметры trips, senior - пометка «старший проводник» (CategoryCode.SENIOR) (senior - старший ли сотрудник сейчас).
     */
    static String crewCandidates() {
        return """
                select trip_crew.usr, trip_crew.trip, trip_crew.crew_duty_type,
                       exists (select 1 from usr_category
                               join category_type on category_type.id = usr_category.category_type
                               where usr_category.usr = usr.id and usr_category.dend is null
                                 and""" + TagSql.has("category_type.code", "senior") + """
                               ) as senior
                from trip_crew
                join trip on trip.id = trip_crew.trip
                join usr on usr.id = trip_crew.usr
                where trip_crew.trip = any(:trips) and not usr.disabled
                  and (trip_crew.dend is null
                       or trip_crew.dend = (select max(trip_route.arrived_dt) from trip_route
                                            where trip_route.trip = trip_crew.trip))
                order by usr.full_name, usr.login, trip.planned_dt
                """;
    }

    /**
     * Рейсы, в маршрутах рейса которых вагоны есть по плану или по факту, в статусе «план» и «выполняется».
     * Параметры wagons, active - статусы.
     */
    static String activeWagonTrips() {
        return """
                select distinct trip_route.trip
                from trip_route_wagon
                join trip_route on trip_route.id = trip_route_wagon.trip_route
                join trip on trip.id = trip_route.trip
                where trip_route_wagon.wagon = any(:wagons) and trip.trip_status_type = any(:active)
                """;
    }

    /**
     * Рейс последнего выполненного маршрута рейса, в составе которого вагоны были по факту. Параметры wagons, fact -
     * слой «факт», done - статус «выполнен».
     */
    static String lastDoneWagonTrip() {
        return """
                select trip_route.trip
                from trip_route_wagon
                join trip_route on trip_route.id = trip_route_wagon.trip_route
                where trip_route_wagon.wagon = any(:wagons) and trip_route_wagon.kind = :fact
                  and trip_route.trip_status_type = :done
                order by trip_route.arrived_dt desc
                limit 1
                """;
    }

    /** Записи журнала расположения вагона по времени. Параметр wagon. */
    static String locations() {
        return """
                select wagon_location.id, wagon_location.dbeg, wagon_location.dend, wagon_location.location_type,
                       coalesce(wagon_location.station, wagon_location.depot, wagon_location.yard,
                                wagon_location.trip_route) as place,
                       wagon_location.trip_route
                from wagon_location
                where wagon_location.wagon = :wagon
                order by wagon_location.dbeg
                """;
    }

    /** Записи журнала состояния вагона по времени. Параметр wagon. */
    static String statuses() {
        return """
                select wagon_status.id, wagon_status.dbeg, wagon_status.dend, wagon_status.wagon_status_type
                from wagon_status
                where wagon_status.wagon = :wagon
                order by wagon_status.dbeg
                """;
    }

    /** Записи факта журнала ответственных за вагон по времени. Параметры wagon, fact - слой «факт». */
    static String responsibles() {
        return """
                select wagon_responsible.id, wagon_responsible.dbeg, wagon_responsible.dend,
                       wagon_responsible.created_by_usr
                from wagon_responsible
                where wagon_responsible.wagon = :wagon and wagon_responsible.kind = :fact
                order by wagon_responsible.dbeg
                """;
    }

    /** Последняя запись факта журнала ответственных вагона. Параметры wagon, fact - слой «факт». */
    static String lastResponsibleFact() {
        return """
                select wagon_responsible.id, wagon_responsible.dbeg, wagon_responsible.dend
                from wagon_responsible
                where wagon_responsible.wagon = :wagon and wagon_responsible.kind = :fact
                order by wagon_responsible.dbeg desc
                limit 1
                """;
    }

    /**
     * Текущие ответственные вагонов: состав открытых записей факта, по ФИО. Параметры wagons, fact - слой «факт».
     */
    static String currentResponsibleUsrs() {
        return """
                select wagon_responsible.wagon, wagon_responsible_usr.usr
                from wagon_responsible
                join wagon_responsible_usr on wagon_responsible_usr.wagon_responsible = wagon_responsible.id
                join usr on usr.id = wagon_responsible_usr.usr
                where wagon_responsible.wagon = any(:wagons) and wagon_responsible.kind = :fact
                  and wagon_responsible.dend is null
                order by usr.full_name, usr.login
                """;
    }

    /** Начало текущих ответственных вагонов: открытая запись факта из кэша wagon_info. Параметр wagons. */
    static String currentResponsibleStarts() {
        return """
                select wagon_info.wagon, wagon_responsible.dbeg
                from wagon_info
                join wagon_responsible on wagon_responsible.id = wagon_info.wagon_responsible
                where wagon_info.wagon = any(:wagons)
                """;
    }

    /** Состав записей журнала ответственных, по ФИО. Параметр records. */
    static String responsibleUsrs() {
        return """
                select wagon_responsible_usr.wagon_responsible, wagon_responsible_usr.usr
                from wagon_responsible_usr
                join usr on usr.id = wagon_responsible_usr.usr
                where wagon_responsible_usr.wagon_responsible = any(:records)
                order by usr.full_name, usr.login
                """;
    }

    /** Факты прицепки и отцепки вагона и записи журналов, которые они открыли. Параметр wagon. */
    static String changes() {
        return """
                select trip_route_wagon_change.id, trip_route_wagon_change_item.change_type,
                       trip_route_wagon_change.trip_route, trip_route_wagon_change.usr, trip_route_wagon_change.comment,
                       trip_route_wagon_change_effect.wagon_location, trip_route_wagon_change_effect.wagon_status,
                       trip_route_wagon_change_effect.wagon_responsible,
                       trip_route_wagon_change_effect.closed_wagon_responsible
                from trip_route_wagon_change
                join trip_route_wagon_change_item
                    on trip_route_wagon_change_item.trip_route_wagon_change = trip_route_wagon_change.id
                join trip_route_wagon_change_effect
                    on trip_route_wagon_change_effect.trip_route_wagon_change_item = trip_route_wagon_change_item.id
                where trip_route_wagon_change_item.wagon = :wagon
                  and trip_route_wagon_change_effect.wagon_location is not null
                """;
    }

    /**
     * Передачи вагона фактом и записи журналов, которые они открыли: расположения - приёмом, ответственного -
     * оформлением. Параметр wagon.
     */
    static String transferActs() {
        return """
                select transfer_wagon.wagon_location, transfer_wagon.wagon_responsible,
                       transfer_wagon.closed_wagon_responsible, transfer_act.id,
                       transfer_act.number, transfer_act.comment, transfer_wagon.transferred_by_usr,
                       transfer_wagon.received_by_usr, transfer_wagon.transfer_status_type,
                       transfer_wagon.from_station, transfer_wagon.from_depot, transfer_wagon.from_yard,
                       transfer_wagon.to_station, transfer_wagon.to_depot, transfer_wagon.to_yard,
                       coalesce(depot.section, yard.section, station.section) as section
                from transfer_wagon
                join transfer_act on transfer_act.id = transfer_wagon.transfer_act
                left join depot on depot.id = transfer_wagon.from_depot
                left join yard on yard.id = transfer_wagon.from_yard
                left join station on station.id = transfer_wagon.from_station
                where transfer_wagon.wagon = :wagon and transfer_wagon.transfer_status_type is not null
                """;
    }

}
