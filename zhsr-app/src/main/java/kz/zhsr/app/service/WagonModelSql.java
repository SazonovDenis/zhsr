package kz.zhsr.app.service;

/**
 * SQL загрузки вагонов и маршрутов рейса для расчёта в памяти ({@link WagonModelLoader}): по одному запросу на вид
 * данных, на все вагоны сразу.
 */
final class WagonModelSql {

    private WagonModelSql() {
    }

    /** Вагоны с текущими состоянием и расположением. Параметр wagons. */
    static String wagons() {
        return """
                select wagon.id, wagon.number, wagon.dend, wagon.model_type, wagon_info.wagon_status_type,
                       wagon_info.location_type, wagon_info.dbeg_location,
                       coalesce(wagon_info.station, wagon_info.depot, wagon_info.yard, wagon_info.trip_route) as place
                from wagon
                join wagon_info on wagon_info.wagon = wagon.id
                where wagon.id = any(:wagons)
                """;
    }

    /**
     * Выполненные и ожидающие прицепки и отцепки вагонов. station - станция остановки, у отцепки от поезда вне рейса -
     * её станция. Параметры wagons, fact, waiting, types.
     */
    static String changes() {
        return """
                select trip_route_wagon_change.id, trip_route_wagon_change_item.wagon,
                       trip_route_wagon_change_item.change_type, trip_route_wagon_change.kind,
                       trip_route_wagon_change.dt, trip_route_wagon_change.trip_route,
                       trip_route_wagon_change.route_station, trip_route_wagon_change.trip_route_wagon_change_plan,
                       coalesce(route_station.station, trip_route_wagon_change.station) as place_station,
                       trip_route_wagon_change_effect.wagon_location
                from trip_route_wagon_change_item
                join trip_route_wagon_change
                    on trip_route_wagon_change.id = trip_route_wagon_change_item.trip_route_wagon_change
                left join route_station on route_station.id = trip_route_wagon_change.route_station
                left join trip_route_wagon_change_effect
                    on trip_route_wagon_change_effect.trip_route_wagon_change_item = trip_route_wagon_change_item.id
                where trip_route_wagon_change_item.wagon = any(:wagons)
                  and trip_route_wagon_change_item.change_type = any(:types)
                  and (trip_route_wagon_change.kind = :fact or trip_route_wagon_change.plan_status = :waiting)
                """;
    }

    /**
     * Ожидающие планы передачи и передачи фактом, принятые и ожидающие приёма. Параметры wagons, fact, waiting,
     * statuses.
     */
    static String transfers() {
        return """
                select transfer_wagon.id, transfer_wagon.wagon, transfer_wagon.kind, transfer_wagon.dt,
                       transfer_wagon.received_dt, transfer_wagon.transfer_status_type,
                       transfer_wagon.from_station, transfer_wagon.from_depot, transfer_wagon.from_yard,
                       transfer_wagon.to_station, transfer_wagon.to_depot, transfer_wagon.to_yard,
                       transfer_wagon.transfer_wagon_plan, transfer_wagon.with_property, transfer_act.number
                from transfer_wagon
                left join transfer_act on transfer_act.id = transfer_wagon.transfer_act
                where transfer_wagon.wagon = any(:wagons)
                  and (transfer_wagon.plan_status = :waiting
                       or transfer_wagon.kind = :fact and transfer_wagon.transfer_status_type = any(:statuses))
                """;
    }

    /** Прежние расположения вагонов, которые закончились не раньше since. Параметры wagons, since. */
    static String locations() {
        return """
                select wagon_location.wagon, wagon_location.dbeg, wagon_location.dend, wagon_location.location_type,
                       coalesce(wagon_location.station, wagon_location.depot, wagon_location.yard,
                                wagon_location.trip_route) as place
                from wagon_location
                where wagon_location.wagon = any(:wagons) and wagon_location.dend >= :since
                order by wagon_location.dbeg
                """;
    }

    /**
     * Маршруты рейса: отметки, начало и конец (фактические, а до отметки плановые), станции отправления и прибытия,
     * последний факт журнала состава. Параметры ids, fact.
     */
    static String routes() {
        return """
                select trip_route.id, trip_route.trip, trip_route.route, trip_route.trip_status_type,
                       trip_route.planned_dt, trip_route.departed_dt, trip_route.arrived_dt,
                       coalesce(trip_route.departed_dt, trip_route.planned_dt) as beg,
                       coalesce(trip_route.arrived_dt, %s) as fin,
                       (select route_station.station from route_station
                        where route_station.route = trip_route.route and route_station.have_stop
                        order by route_station.seq
                        limit 1) as departure_station,
                       (select route_station.station from route_station
                        where route_station.route = trip_route.route and route_station.have_stop
                        order by route_station.seq desc
                        limit 1) as arrival_station,
                       (select max(trip_route_wagon_change.dt) from trip_route_wagon_change
                        where trip_route_wagon_change.trip_route = trip_route.id
                          and trip_route_wagon_change.kind = :fact) as last_fact
                from trip_route
                join route on route.id = trip_route.route
                where trip_route.id = any(:ids)
                """.formatted(CompositionSql.ARRIVAL);
    }

    /**
     * Рейсы, в бригаде которых сотрудник в должности duty: действующая строка бригады или закрытая прибытием последнего
     * маршрута рейса. Параметры trips, usr, duty.
     */
    static String dutyTrips() {
        return """
                select distinct trip_crew.trip
                from trip_crew
                where trip_crew.trip = any(:trips) and trip_crew.usr = :usr and trip_crew.crew_duty_type = :duty
                  and (trip_crew.dend is null or trip_crew.dend = (select max(trip_route.arrived_dt) from trip_route
                                                                   where trip_route.trip = trip_crew.trip))
                """;
    }

    /**
     * Вагоны, расположение которых меняют планы: с ожидающими планами прицепки, отцепки или передачи, с передачей,
     * которая ожидает приёма, либо в составе действующего маршрута рейса. Остальные вагоны стоят там, где сейчас.
     * Параметры ids, waiting, transferWaiting, transferPending, fact, states.
     */
    static String planned() {
        return """
                select wagon.id
                from wagon
                where wagon.id = any(:ids)
                  and (exists (select 1 from trip_route_wagon_change_item
                               join trip_route_wagon_change
                                   on trip_route_wagon_change.id = trip_route_wagon_change_item.trip_route_wagon_change
                               where trip_route_wagon_change_item.wagon = wagon.id
                                 and trip_route_wagon_change.plan_status = :waiting)
                       or exists (select 1 from transfer_wagon
                                  where transfer_wagon.wagon = wagon.id
                                    and (transfer_wagon.plan_status = :transferWaiting
                                         or transfer_wagon.transfer_status_type = :transferPending))
                       or exists (select 1 from trip_route_wagon
                                  join trip_route on trip_route.id = trip_route_wagon.trip_route
                                  where trip_route_wagon.wagon = wagon.id and trip_route_wagon.kind = :fact
                                    and trip_route_wagon.dend is null
                                    and trip_route.trip_status_type = any(:states)))
                """;
    }
}
