package kz.zhsr.app.service;

/**
 * SQL состава маршрута рейса: журнала состава (trip_route_wagon_change, trip_route_wagon_change_item), участия вагонов
 * в маршруте рейса (trip_route_wagon) и в поезде (train_wagon) - {@link CompositionService}, {@link TripRouteJournal},
 * {@link TrainMembership}.
 */
final class CompositionSql {

    /** Станция расположения вагона по wagon_info: только если вагон стоит на станции; в депо, парке и рейсе - null. */
    static final String WAGON_STATION = "wagon_info.station";

    /** Участок расположения вагона по wagon_info: участок станции, депо или парка отстоя; в рейсе - null. */
    static final String WAGON_SECTION = """
            coalesce((select station.section from station where station.id = wagon_info.station),
                     (select depot.section from depot where depot.id = wagon_info.depot),
                     (select yard.section from yard where yard.id = wagon_info.yard))""";

    /** Плановое прибытие маршрута рейса: плановое отправление плюс время в пути маршрута; таблицы trip_route, route. */
    static final String ARRIVAL = "trip_route.planned_dt + make_interval(mins => " + RouteSql.DURATION + ")";

    private CompositionSql() {
    }

    /**
     * Участие вагонов в составе других маршрутов рейса в слое kind, начавшееся не позже time и не закончившееся до
     * планового отправления маршрута рейса: маршрут рейса в статусе «план» или «выполняется» (после прибытия вагон
     * свободен). Поля wagon, dbeg, dend, trip_route, route, planned_dt, arrived_dt. Параметры wagons, tripRoute (свой маршрут рейса
     * - не входит), kind, time, planned, inProgress.
     */
    static String otherStays() {
        return """
                select trip_route_wagon.wagon, trip_route_wagon.dbeg, trip_route_wagon.dend,
                       trip_route_wagon.trip_route, trip_route.route, trip_route.planned_dt, trip_route.arrived_dt
                from trip_route_wagon
                join trip_route on trip_route.id = trip_route_wagon.trip_route
                where trip_route_wagon.wagon = any(:wagons)
                  and trip_route_wagon.trip_route <> :tripRoute
                  and trip_route_wagon.kind = :kind
                  and trip_route_wagon.dbeg <= :time
                  and (trip_route_wagon.dend is null or trip_route_wagon.dend > trip_route.planned_dt)
                  and trip_route.trip_status_type in (:planned, :inProgress)
                order by trip_route_wagon.dbeg""";
    }

    /**
     * Расположение вагона на время по журналу расположения: location_type, station - станция, если вагон стоял на
     * станции; в депо, парке отстоя и рейсе - null. Записи на это время нет - строки нет. Параметры wagon, time.
     */
    static String wagonStationAt() {
        return """
                select wagon_location.location_type, wagon_location.station
                from wagon_location
                where wagon_location.wagon = :wagon and wagon_location.dbeg <= :time
                  and (wagon_location.dend is null or wagon_location.dend > :time)
                """;
    }

    /**
     * Расположение вагона на время по журналу расположения: вид, станция (только если вагон на станции) и участок
     * станции, депо или парка отстоя. Поля location_type, station, section. Параметры wagon, time.
     */
    static String wagonPlaceAt() {
        return """
                select wagon_location.location_type, wagon_location.station,
                       coalesce((select station.section from station where station.id = wagon_location.station),
                                (select depot.section from depot where depot.id = wagon_location.depot),
                                (select yard.section from yard where yard.id = wagon_location.yard)) as section
                from wagon_location
                where wagon_location.wagon = :wagon and wagon_location.dbeg <= :time
                  and (wagon_location.dend is null or wagon_location.dend > :time)
                """;
    }

    /** Остановка маршрута на станции участка. Параметры route, section. */
    static String routeStopInSection() {
        return """
                select route_station.id
                from route_station
                join station on station.id = route_station.station
                where route_station.route = :route and route_station.have_stop and station.section = :section
                limit 1
                """;
    }

    /**
     * Вагоны с текущими расположением и состоянием: поля CompositionWagon. Параметр wagons.
     */
    static String wagons() {
        return """
                select wagon_info.wagon, wagon.number, wagon.wagon_type, wagon.wagon_class, wagon.model_type, wagon_type.code,
                       wagon_info.location_type, wagon_info.trip_route, wagon_info.wagon_status_type,
                       wagon_info.dbeg_status, wagon_info.wagon_responsible,
                       coalesce(wagon_info.station, wagon_info.depot, wagon_info.yard, wagon_info.trip_route) as place,
                       %s as station, %s as section
                from wagon_info
                join wagon on wagon.id = wagon_info.wagon
                join wagon_type on wagon_type.id = wagon.wagon_type
                where wagon_info.wagon = any(:wagons)
                """.formatted(WAGON_STATION, WAGON_SECTION);
    }

    /** Открытые записи участия маршрута рейса слоя kind, по позиции. Параметры tripRoute, kind. */
    static String openStates() {
        return """
                select trip_route_wagon.id, trip_route_wagon.wagon, trip_route_wagon.seq, trip_route_wagon.num,
                       trip_route_wagon.dbeg
                from trip_route_wagon
                where trip_route_wagon.trip_route = :tripRoute and trip_route_wagon.kind = :kind
                  and trip_route_wagon.dend is null
                order by trip_route_wagon.seq
                """;
    }

    /**
     * Записи участия прибывшего маршрута рейса слоя kind, закрытые прибытием, по позиции. Параметры tripRoute, kind,
     * arrived.
     */
    static String arrivedStates() {
        return """
                select trip_route_wagon.id, trip_route_wagon.wagon, trip_route_wagon.seq, trip_route_wagon.num,
                       trip_route_wagon.dbeg
                from trip_route_wagon
                where trip_route_wagon.trip_route = :tripRoute and trip_route_wagon.kind = :kind
                  and trip_route_wagon.dend = :arrived
                order by trip_route_wagon.seq
                """;
    }

    /** Записи участия маршрута рейса слоя kind на момент time, по позиции. Параметры tripRoute, kind, time. */
    static String statesAt() {
        return """
                select trip_route_wagon.id, trip_route_wagon.wagon, trip_route_wagon.seq, trip_route_wagon.num,
                       trip_route_wagon.dbeg, trip_route_wagon.dend
                from trip_route_wagon
                where trip_route_wagon.trip_route = :tripRoute and trip_route_wagon.kind = :kind
                  and trip_route_wagon.dbeg <= :time
                  and (trip_route_wagon.dend is null or trip_route_wagon.dend > :time)
                order by trip_route_wagon.seq
                """;
    }

    /**
     * Записи участия маршрута рейса слоя kind, которые действуют в промежутке [from, to), по началу и позиции.
     * Параметры tripRoute, kind, from, to.
     */
    static String statesBetween() {
        return """
                select trip_route_wagon.id, trip_route_wagon.wagon, trip_route_wagon.seq, trip_route_wagon.num,
                       trip_route_wagon.dbeg, trip_route_wagon.dend
                from trip_route_wagon
                where trip_route_wagon.trip_route = :tripRoute and trip_route_wagon.kind = :kind
                  and trip_route_wagon.dbeg < :to
                  and (trip_route_wagon.dend is null or trip_route_wagon.dend > :from)
                order by trip_route_wagon.dbeg, trip_route_wagon.seq
                """;
    }

    /**
     * Записи участия маршрута рейса слоя kind, действовавшие непосредственно перед временем time, по позиции.
     * Параметры tripRoute, kind, time.
     */
    static String statesBefore() {
        return """
                select trip_route_wagon.wagon, trip_route_wagon.seq, trip_route_wagon.num
                from trip_route_wagon
                where trip_route_wagon.trip_route = :tripRoute and trip_route_wagon.kind = :kind
                  and trip_route_wagon.dbeg < :time
                  and (trip_route_wagon.dend is null or trip_route_wagon.dend >= :time)
                order by trip_route_wagon.seq
                """;
    }

    /** Удалить записи участия маршрута рейса слоя kind с началом не раньше time. Параметры tripRoute, kind, time. */
    static String deleteStatesFrom() {
        return """
                delete from trip_route_wagon
                where trip_route_wagon.trip_route = :tripRoute and trip_route_wagon.kind = :kind
                  and trip_route_wagon.dbeg >= :time
                """;
    }

    /** Снова открыть записи участия маршрута рейса слоя kind с концом не раньше time. Параметры tripRoute, kind, time. */
    static String reopenStatesFrom() {
        return """
                update trip_route_wagon set dend = null
                where trip_route_wagon.trip_route = :tripRoute and trip_route_wagon.kind = :kind
                  and trip_route_wagon.dend >= :time
                """;
    }

    /** Удалить открытые записи участия маршрута рейса слоя kind с началом не раньше time. Параметры tripRoute, kind, time. */
    static String deleteOpenFrom() {
        return """
                delete from trip_route_wagon
                where trip_route_wagon.trip_route = :tripRoute and trip_route_wagon.kind = :kind
                  and trip_route_wagon.dend is null and trip_route_wagon.dbeg >= :time
                """;
    }

    /** Закрыть открытые записи участия маршрута рейса слоя kind временем time. Параметры tripRoute, kind, time. */
    static String closeOpen() {
        return """
                update trip_route_wagon set dend = :time
                where trip_route_wagon.trip_route = :tripRoute and trip_route_wagon.kind = :kind
                  and trip_route_wagon.dend is null
                """;
    }

    /** Фактическое и плановое прибытие маршрута рейса: arrived_dt, arrival. Параметр tripRoute. */
    static String arrival() {
        return """
                select trip_route.arrived_dt, %s as arrival
                from trip_route
                join route on route.id = trip_route.route
                where trip_route.id = :tripRoute
                """.formatted(ARRIVAL);
    }

    /** Время последней записи Факта журнала маршрута рейса. Параметры tripRoute, fact. */
    static String lastFact() {
        return """
                select max(trip_route_wagon_change.dt) as dt
                from trip_route_wagon_change
                where trip_route_wagon_change.trip_route = :tripRoute and trip_route_wagon_change.kind = :fact
                """;
    }

    /**
     * Время последнего факта прицепки или отцепки вагона во всех маршрутах рейса и вне рейса. Параметры wagon, fact,
     * attach, detach.
     */
    static String lastWagonFact() {
        return """
                select max(trip_route_wagon_change.dt) as dt
                from trip_route_wagon_change
                join trip_route_wagon_change_item
                    on trip_route_wagon_change_item.trip_route_wagon_change = trip_route_wagon_change.id
                where trip_route_wagon_change_item.wagon = :wagon and trip_route_wagon_change.kind = :fact
                  and trip_route_wagon_change_item.change_type in (:attach, :detach)
                """;
    }

    /**
     * Последняя запись Факта прицепки вагона к маршруту рейса не позже time. Параметры tripRoute, wagon, time, fact,
     * attach.
     */
    static String attachOf() {
        return """
                select trip_route_wagon_change.id
                from trip_route_wagon_change
                join trip_route_wagon_change_item
                    on trip_route_wagon_change_item.trip_route_wagon_change = trip_route_wagon_change.id
                where trip_route_wagon_change.trip_route = :tripRoute and trip_route_wagon_change_item.wagon = :wagon
                  and trip_route_wagon_change.kind = :fact and trip_route_wagon_change_item.change_type = :attach
                  and trip_route_wagon_change.dt <= :time
                order by trip_route_wagon_change.dt desc, trip_route_wagon_change.id desc
                limit 1
                """;
    }

    /**
     * Поезд маршрута рейса: поезд первой по времени прицепки маршрута рейса - факта или неотменённого плана. Поле
     * train. Параметры tripRoute, attach, plan, cancelled.
     */
    static String routeTrain() {
        return """
                select trip_route_wagon_change_item.train
                from trip_route_wagon_change
                join trip_route_wagon_change_item
                    on trip_route_wagon_change_item.trip_route_wagon_change = trip_route_wagon_change.id
                where trip_route_wagon_change.trip_route = :tripRoute
                  and trip_route_wagon_change_item.change_type = :attach
                  and not (trip_route_wagon_change.kind = :plan and trip_route_wagon_change.plan_status = :cancelled)
                order by trip_route_wagon_change.dt, trip_route_wagon_change.id
                limit 1
                """;
    }

    /** Новый поезд: у поезда нет полей, кроме id, поэтому insertRec с пустым набором полей неприменим. Поле id. */
    static String trainCreate() {
        return """
                insert into train default values returning id
                """;
    }

    /** Поезд вагона в слое kind на момент time: поле train. Параметры wagon, kind, time. */
    static String trainAt() {
        return """
                select train_wagon.train
                from train_wagon
                where train_wagon.wagon = :wagon and train_wagon.kind = :kind and train_wagon.dbeg <= :time
                  and (train_wagon.dend is null or train_wagon.dend > :time)
                """;
    }

    /**
     * Открытая запись Факта участия вагона в другом маршруте рейса: поле trip_route. Параметры wagon, tripRoute,
     * fact.
     */
    static String inOtherRoute() {
        return """
                select trip_route_wagon.trip_route
                from trip_route_wagon
                where trip_route_wagon.wagon = :wagon and trip_route_wagon.kind = :fact
                  and trip_route_wagon.dend is null and trip_route_wagon.trip_route <> :tripRoute
                limit 1
                """;
    }

    /**
     * Занятость вагонов с времени from по ожидаемому составу маршрутов рейса (слой «план»: в нём и вагоны, которые в
     * маршруте рейса по факту), которая не закончилась к from, одной строкой на вагон и маршрут рейса - с какого и до
     * какого времени. Параметры wagons, from, plan.
     */
    static String busy() {
        return """
                select trip_route_wagon.wagon, wagon.number, trip_route_wagon.trip_route,
                       min(trip_route_wagon.dbeg) as beg,
                       case when bool_or(trip_route_wagon.dend is null) then null
                            else max(trip_route_wagon.dend) end as fin
                from trip_route_wagon
                join wagon on wagon.id = trip_route_wagon.wagon
                where trip_route_wagon.wagon = any(:wagons) and trip_route_wagon.kind = :plan
                  and (trip_route_wagon.dend is null or trip_route_wagon.dend > :from)
                group by trip_route_wagon.wagon, wagon.number, trip_route_wagon.trip_route
                order by beg
                """;
    }

    /**
     * Маршруты рейса для отметок журнала и выбора, по порядку: id, seq, route, trip_status_type, planned_dt,
     * departed_dt, arrived_dt, arrival (плановое прибытие). Параметр trip.
     */
    static String tripRoutes() {
        return """
                select trip_route.id, trip_route.seq, trip_route.route, trip_route.trip_status_type,
                       trip_route.planned_dt, trip_route.departed_dt, trip_route.arrived_dt,
                       %s as arrival
                from trip_route
                join route on route.id = trip_route.route
                where trip_route.trip = :trip
                order by trip_route.seq
                """.formatted(ARRIVAL);
    }

    /**
     * Маршрут рейса с рейсом и плановым прибытием: поля trip_route, arrival. Параметр id.
     */
    static String tripRoute() {
        return """
                select trip_route.id, trip_route.trip, trip_route.seq, trip_route.route, trip_route.planned_dt,
                       trip_route.trip_status_type, trip_route.departed_dt, trip_route.arrived_dt,
                       %s as arrival
                from trip_route
                join route on route.id = trip_route.route
                where trip_route.id = :id
                """.formatted(ARRIVAL);
    }

    /**
     * Ожидающие планы маршрута рейса на остановке routeStation: число строк. Параметры tripRoute, routeStation, plan,
     * waiting.
     */
    static String waitingAt() {
        return """
                select trip_route_wagon_change.id
                from trip_route_wagon_change
                where trip_route_wagon_change.trip_route = :tripRoute
                  and trip_route_wagon_change.route_station = :routeStation
                  and trip_route_wagon_change.kind = :plan and trip_route_wagon_change.plan_status = :waiting
                """;
    }


    /**
     * Сотрудник в должности duty в бригаде рейса: действующая строка бригады или закрытая прибытием последнего маршрута
     * рейса. Параметры trip, usr, duty.
     */
    static String crewDuty() {
        return """
                select trip_crew.id
                from trip_crew
                where trip_crew.trip = :trip and trip_crew.usr = :usr and trip_crew.crew_duty_type = :duty
                  and (trip_crew.dend is null or trip_crew.dend = (select max(trip_route.arrived_dt) from trip_route
                                                                   where trip_route.trip = trip_crew.trip))
                limit 1
                """;
    }

    /** Вагоны поезда в слое kind на время time. Параметры train, kind, time. */
    static String trainWagonsAt() {
        return """
                select train_wagon.wagon
                from train_wagon
                where train_wagon.train = :train and train_wagon.kind = :kind and train_wagon.dbeg <= :time
                  and (train_wagon.dend is null or train_wagon.dend > :time)
                """;
    }

    /** Текущее расположение вагона: location_type и станция (только если вагон на станции). Параметр wagon. */
    static String wagonStation() {
        return """
                select wagon_info.location_type, %s as station
                from wagon_info
                where wagon_info.wagon = :wagon
                """.formatted(WAGON_STATION);
    }

    /** Вагон по ожидаемому составу в каком-либо маршруте рейса на время time. Параметры wagon, plan, time. */
    static String inRouteAt() {
        return """
                select trip_route_wagon.trip_route
                from trip_route_wagon
                where trip_route_wagon.wagon = :wagon and trip_route_wagon.kind = :plan
                  and trip_route_wagon.dbeg <= :time
                  and (trip_route_wagon.dend is null or trip_route_wagon.dend > :time)
                limit 1
                """;
    }

    /** Ожидающие записи Плана маршрутов рейса trip, по времени. Параметры trip, plan, waiting. */
    static String tripWaiting() {
        return """
                select trip_route_wagon_change.id
                from trip_route_wagon_change
                join trip_route on trip_route.id = trip_route_wagon_change.trip_route
                where trip_route.trip = :trip and trip_route_wagon_change.kind = :plan
                  and trip_route_wagon_change.plan_status = :waiting
                """;
    }
}
