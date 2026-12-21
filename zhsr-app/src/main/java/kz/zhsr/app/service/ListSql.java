package kz.zhsr.app.service;

import kz.zhsr.app.constants.TripRouteWagonChangeType;
import kz.zhsr.app.constants.TripRouteWagonPlanStatus;
import kz.zhsr.app.dto.common.ListSort;
import kz.zhsr.app.dto.route.RouteFilter;
import kz.zhsr.app.dto.trip.TripFilter;
import kz.zhsr.app.dto.wagon.WagonFilter;
import kz.zhsr.core.TripWagonSql;
import kz.zhsr.core.constants.CrewDuty;
import kz.zhsr.core.constants.LocationType;
import kz.zhsr.core.constants.TripRouteWagonKind;
import kz.zhsr.core.constants.TripStatus;
import kz.zhsr.core.constants.WagonStatus;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * SQL списков {@link ListService}: текст запроса, условия фильтра и видимости, сортировка. Логики здесь нет - только
 * сборка запроса по уже проверенному фильтру.
 * <p>
 * Пустое поле фильтра (null, пустая строка, пустой список) условия не добавляет. Алиасов нет; алиас - только у
 * выражения.
 */
final class ListSql {

    private ListSql() {
    }

    // --- вагоны

    /**
     * Поле строки -> выражение сортировки.
     */
    private static final Map<String, String> WAGON_SORT = Map.of(
            "number", "wagon.number",
            "dbegLocation", "wagon_info.dbeg_location",
            "dbegStatus", "wagon_info.dbeg_status"
    );

    /**
     * Вагоны. Расположение: location_type и place - место по виду расположения (станция, депо, парк отстоя или маршрут
     * рейса); у вагона в рейсе - trip_route.
     *
     * @param limit не больше стольких строк; null - все
     */
    /**
     * Вагоны других маршрутов рейса, проходящих станцию подбора, - к вагонам на станции.
     *
     * @param tripRoute маршрут рейса, к которому подбирают: его вагоны не добавляются
     * @param from      отправление маршрута рейса tripRoute: фактическое, иначе плановое
     * @param to        прибытие маршрута рейса tripRoute: фактическое, иначе плановое
     */
    record Pass(long tripRoute, OffsetDateTime from, OffsetDateTime to) {
    }

    /** Период маршрута рейса :id: dbeg - отправление (фактическое, иначе плановое), dend - прибытие так же. */
    static String tripRoutePeriod() {
        return """
                select coalesce(trip_route.departed_dt, trip_route.planned_dt) as dbeg,
                       coalesce(trip_route.arrived_dt, %s) as dend
                from trip_route
                join route on route.id = trip_route.route
                where trip_route.id = :id""".formatted(CompositionSql.ARRIVAL);
    }

    /**
     * Список вагонов по фильтру и видимости. pass - не null: к вагонам на станции или участке фильтра добавляются
     * вагоны других маршрутов рейса в статусе «план» и «выполняется» (слой - {@link TripWagonSql#WHERE}), маршрут
     * которых проходит станцию или участок любой станцией, а период пересекается с периодом pass.
     */
    static SqlQuery wagons(WagonFilter filter, Pass pass, Visibility.Access access, ListSort sort, Integer limit) {
        SqlWhere where = new SqlWhere();
        where.visible(
                place(access, "wagon_relation.depot = :visDepot", """
                        coalesce(wagon_relation.section,
                                 (select depot.section from depot where depot.id = wagon_relation.depot)) = :visSection"""),
                access.wagonTrips().isEmpty() ? null : "wagon.id in " + TripWagonSql.wagonsOfAny("visWagonTrips"),
                access.wagons().isEmpty() ? null : "wagon.id = any(:visWagons)",
                access);
        if (!access.wagonTrips().isEmpty()) {
            TripWagonSql.PARAMS.forEach(where::param);
            where.param("visWagonTrips", access.wagonTrips());
        }
        where.any("wagon.id", "ids", filter.ids());
        if (filter.number() != null && !filter.number().isBlank()) {
            where.add("strpos(wagon.number, :number) > 0", "number", filter.number().trim());
        }
        boolean plan = Boolean.TRUE.equals(filter.plan()) && filter.at() != null;
        String with = "";
        if (plan) {
            PLAN_AT_PARAMS.forEach(where::param);
            where.param("at", filter.at());
            with = "with " + WAGON_AT_PLAN + "\n";
        }
        String place = plan ? "wagon_at" : "wagon_info";
        List<String> at = new ArrayList<>();
        List<String> pass_ = new ArrayList<>();
        if (filter.station() != null) {
            where.param("station", filter.station());
            at.add(plan ? "(wagon_at.location_type = :stationType and wagon_at.place = :station)"
                    : "wagon_info.station = :station");
            pass_.add("route_station.station = :station");
        }
        if (filter.section() != null) {
            where.param("section", filter.section());
            pass_.add("route_station.station in (select station.id from station where station.section = :section)");
            at.add(plan ? """
                    ((wagon_at.location_type = :stationType
                      and wagon_at.place in (select station.id from station where station.section = :section))
                     or (wagon_at.location_type = :depotType
                         and wagon_at.place in (select depot.id from depot where depot.section = :section))
                     or (wagon_at.location_type = :yardType
                         and wagon_at.place in (select yard.id from yard where yard.section = :section)))"""
                    : """
                    (wagon_info.station in (select station.id from station where station.section = :section)
                     or wagon_info.depot in (select depot.id from depot where depot.section = :section)
                     or wagon_info.yard in (select yard.id from yard where yard.section = :section))""");
        }
        if (!at.isEmpty()) {
            String cond = String.join(" and ", at);
            if (pass != null) {
                cond = "(" + cond + " or wagon.id in " + passWagons(String.join(" and ", pass_)) + ")";
                where.param("passTripRoute", pass.tripRoute());
                where.param("passFrom", pass.from());
                where.param("passTo", pass.to());
                where.param("passPlanned", TripStatus.PLANNED);
                where.param("passInProgress", TripStatus.IN_PROGRESS);
                TripWagonSql.PARAMS.forEach(where::param);
            }
            where.add(cond);
        }
        if (filter.trip() != null) {
            // вагоны маршрутов рейса по слою их статуса: до отправления - ожидаемый состав, а не вагоны, уже вставшие в рейс
            where.add("wagon.id in " + TripWagonSql.wagonsOf("trip"), "trip", filter.trip());
            TripWagonSql.PARAMS.forEach(where::param);
        }
        if (filter.route() != null) {
            where.add("wagon.id in (select route_wagon.wagon from route_wagon where route_wagon.route = :route)",
                    "route", filter.route());
        }
        where.any(place + ".location_type", "locationKinds", filter.locationKinds());
        where.any(place + ".wagon_status_type", "states", filter.states());
        where.any("wagon.wagon_class", "classes", filter.classes());

        return where.query(with + """
                select wagon.id, wagon.number, wagon.wagon_type, wagon.wagon_class, wagon.model_type,
                       wagon_relation.depot, wagon_relation.section,
                       wagon_info.location_type,
                       coalesce(wagon_info.station, wagon_info.depot, wagon_info.yard, wagon_info.trip_route) as place,
                       wagon_info.trip_route, wagon_info.dbeg_location, wagon_info.wagon_status_type,
                       wagon_info.dbeg_status, wagon_info.wagon_responsible,
                       wagon_info.run_km, wagon.initial_run_km, wagon.maker, wagon.build_year, wagon.dbeg, wagon.dend
                from wagon
                join wagon_info on wagon_info.wagon = wagon.id
                left join wagon_relation on wagon_relation.id = wagon_info.wagon_relation
                """ + (plan ? "join wagon_at on wagon_at.id = wagon.id\n" : ""), sort.orderBy(WAGON_SORT, "wagon.number") + (limit == null ? "" : "\nlimit " + limit));
    }

    /** Вагоны других маршрутов рейса, проходящих станцию подбора (stationCond - на route_station): {@link Pass}. */
    private static String passWagons(String stationCond) {
        return """
                (select trip_route_wagon.wagon
                 from trip_route_wagon
                 join trip_route on trip_route.id = trip_route_wagon.trip_route
                 join route on route.id = trip_route.route
                 where trip_route.id <> :passTripRoute
                   and trip_route.trip_status_type in (:passPlanned, :passInProgress)
                   and %s
                   and coalesce(trip_route.departed_dt, trip_route.planned_dt) <= :passTo
                   and coalesce(trip_route.arrived_dt, %s) >= :passFrom
                   and exists (select 1 from route_station
                               where route_station.route = trip_route.route and %s))"""
                .formatted(TripWagonSql.WHERE, CompositionSql.ARRIVAL, stationCond);
    }

    /**
     * Вагоны маршрутов рейса в статусе «план» и «выполняется» - второй проход списка вагонов: от маршрутов рейса (их
     * немного), а не от вагонов. Вагон маршрута рейса - {@link TripWagonSql#WHERE}. Поля wagon, id (маршрут рейса),
     * trip, trip_status_type (маршрута рейса), planned_dt. Параметры planned, inProgress - состояния и
     * {@link TripWagonSql#PARAMS}.
     */
    static String activeTripWagons() {
        return """
                select distinct trip_route_wagon.wagon, trip_route.id, trip_route.trip, trip_route.trip_status_type,
                       trip_route.planned_dt
                from trip_route
                join trip_route_wagon on trip_route_wagon.trip_route = trip_route.id
                where trip_route.trip_status_type in (:planned, :inProgress)
                  and %s
                order by trip_route.planned_dt
                """.formatted(TripWagonSql.WHERE);
    }

    /** Параметры {@link #WAGON_AT_PLAN} (кроме at и ids). */
    static final Map<String, Object> PLAN_AT_PARAMS = Map.ofEntries(
            Map.entry("planKind", TripRouteWagonKind.PLAN),
            Map.entry("waiting", TripRouteWagonPlanStatus.WAITING),
            Map.entry("attach", TripRouteWagonChangeType.ATTACH),
            Map.entry("detach", TripRouteWagonChangeType.DETACH),
            Map.entry("stationType", LocationType.STATION),
            Map.entry("depotType", LocationType.DEPOT),
            Map.entry("yardType", LocationType.YARD),
            Map.entry("tripType", LocationType.TRIP),
            Map.entry("idle", WagonStatus.IN_IDLE),
            Map.entry("inTrip", WagonStatus.IN_TRIP),
            Map.entry("working", List.of(WagonStatus.IN_IDLE, WagonStatus.IN_TRIP, WagonStatus.RESERVE)));

    /**
     * Расположение и состояние каждого вагона на момент at с учётом плана (CTE wagon_at): запись журнала факта,
     * действующая в момент, а если до момента есть ожидающая плановая отцепка или прицепка - её последний результат:
     * отцепка - вагон на станции отцепки в простое, прицепка - вагон в маршруте рейса. Состояние вне рабочего парка
     * (в ремонте, отставлен) план не меняет: такой вагон план не прицепит. Исполненный план уже в журнале факта. Параметры at, {@link #PLAN_AT_PARAMS}.
     */
    private static final String WAGON_AT_PLAN = """
            plan_last as (
                select distinct on (trip_route_wagon_change_item.wagon) trip_route_wagon_change_item.wagon,
                       trip_route_wagon_change_item.change_type, trip_route_wagon_change.dt,
                       coalesce(trip_route_wagon_change.station, route_station.station) as station,
                       trip_route_wagon_change.trip_route
                from trip_route_wagon_change
                join trip_route_wagon_change_item
                    on trip_route_wagon_change_item.trip_route_wagon_change = trip_route_wagon_change.id
                left join route_station on route_station.id = trip_route_wagon_change.route_station
                where trip_route_wagon_change.kind = :planKind and trip_route_wagon_change.plan_status = :waiting
                  and trip_route_wagon_change.dt <= :at
                  and trip_route_wagon_change_item.change_type in (:attach, :detach)
                order by trip_route_wagon_change_item.wagon, trip_route_wagon_change.dt desc,
                         trip_route_wagon_change.id desc),
            wagon_at as (
                select wagon.id,
                       case when plan_last.change_type = :detach
                                 or (plan_last.change_type = :attach and plan_last.trip_route is null)
                                 then cast(:stationType as bigint)
                            when plan_last.change_type = :attach then cast(:tripType as bigint)
                            else wagon_location.location_type end as location_type,
                       case when plan_last.change_type = :detach
                                 or (plan_last.change_type = :attach and plan_last.trip_route is null)
                                 then plan_last.station
                            when plan_last.change_type = :attach then plan_last.trip_route
                            else coalesce(wagon_location.station, wagon_location.depot, wagon_location.yard,
                                          wagon_location.trip_route) end as place,
                       case when plan_last.change_type = :detach then null
                            when plan_last.change_type = :attach then plan_last.trip_route
                            else wagon_location.trip_route end as trip_route,
                       case when not wagon_status.wagon_status_type = any(:working)
                                 then wagon_status.wagon_status_type
                            when plan_last.change_type = :detach then cast(:idle as bigint)
                            when plan_last.change_type = :attach and plan_last.trip_route is not null
                                 then cast(:inTrip as bigint)
                            else wagon_status.wagon_status_type end as wagon_status_type,
                       case when plan_last.change_type is not null then plan_last.dt
                            else wagon_location.dbeg end as dbeg_location
                from wagon
                left join plan_last on plan_last.wagon = wagon.id
                left join wagon_location on wagon_location.wagon = wagon.id
                     and tstzrange(wagon_location.dbeg, wagon_location.dend) @> :at
                left join wagon_status on wagon_status.wagon = wagon.id
                     and tstzrange(wagon_status.dbeg, wagon_status.dend) @> :at)
            """;

    /** Расположение и состояние на момент с учётом плана - второй проход списка вагонов. Параметры ids, at, PLAN_AT_PARAMS. */
    static String wagonsAtPlan() {
        return "with " + WAGON_AT_PLAN + "select id, location_type, place, trip_route, wagon_status_type, dbeg_location "
                + "from wagon_at where id = any(:ids)";
    }

    /**
     * Расположение вагонов на момент - второй проход списка вагонов при фильтре at: запись журнала, действующая в
     * момент (индекс ex_wagon_location_overlap). Параметры ids, at.
     */
    static String locationsAt() {
        return """
                select wagon_location.wagon, wagon_location.location_type,
                       coalesce(wagon_location.station, wagon_location.depot, wagon_location.yard,
                                wagon_location.trip_route) as place,
                       wagon_location.trip_route, wagon_location.dbeg
                from wagon_location
                where wagon_location.wagon = any(:ids) and tstzrange(wagon_location.dbeg, wagon_location.dend) @> :at
                """;
    }

    /**
     * Ответственные за вагоны на момент по журналу фактов - второй проход списка вагонов при фильтре at: запись,
     * действующая в момент, и её сотрудники по ФИО; без сотрудников - строка с usr null. Параметры ids, at, fact.
     */
    static String responsiblesAt() {
        return """
                select wagon_responsible.wagon, wagon_responsible.dbeg, wagon_responsible_usr.usr
                from wagon_responsible
                left join wagon_responsible_usr on wagon_responsible_usr.wagon_responsible = wagon_responsible.id
                left join usr on usr.id = wagon_responsible_usr.usr
                where wagon_responsible.wagon = any(:ids) and wagon_responsible.kind = :fact
                  and tstzrange(wagon_responsible.dbeg, wagon_responsible.dend) @> :at
                order by usr.full_name, usr.login
                """;
    }

    /**
     * Последний факт по вагонам - второй проход списка вагонов при фильтре at: последняя фактическая прицепка или
     * отцепка и начало текущего расположения. Параметры ids, fact, attach, detach.
     */
    static String lastFacts() {
        return """
                select wagon_info.wagon, wagon_info.dbeg_location,
                       (select max(trip_route_wagon_change.dt)
                        from trip_route_wagon_change
                        join trip_route_wagon_change_item
                            on trip_route_wagon_change_item.trip_route_wagon_change = trip_route_wagon_change.id
                        where trip_route_wagon_change_item.wagon = wagon_info.wagon
                          and trip_route_wagon_change.kind = :fact
                          and trip_route_wagon_change_item.change_type in (:attach, :detach)) as change_dt
                from wagon_info
                where wagon_info.wagon = any(:ids)
                """;
    }

    /** Состояние вагонов на момент - как {@link #locationsAt()}. Параметры ids, at. */
    static String statusesAt() {
        return """
                select wagon_status.wagon, wagon_status.wagon_status_type
                from wagon_status
                where wagon_status.wagon = any(:ids) and tstzrange(wagon_status.dbeg, wagon_status.dend) @> :at
                """;
    }

    /**
     * Вагоны передач, ожидающих приёма, - второй проход списка вагонов: от ожидающих записей (индекс
     * ix_transfer_wagon_pending), а не от вагонов. Параметр pending - состояние.
     */
    static String pendingTransferWagons() {
        return """
                select transfer_wagon.wagon, transfer_act.id, transfer_act.number, transfer_wagon.to_station,
                       transfer_wagon.to_depot, transfer_wagon.to_yard
                from transfer_wagon
                join transfer_act on transfer_act.id = transfer_wagon.transfer_act
                where transfer_wagon.transfer_status_type = :pending
                """;
    }

    // --- рейсы

    // номера неотменённых маршрутов рейса trip по порядку через стрелку
    private static final String ROUTE_NUMBERS = """
            (select string_agg(route.route_number, ' → ' order by trip_route.seq)
             from trip_route join route on route.id = trip_route.route
             where trip_route.trip = trip.id and trip_route.trip_status_type <> :cancelled)""";

    // плановое прибытие рейса trip: самое позднее плановое прибытие неотменённых маршрутов рейса
    private static final String TRIP_ARRIVAL = """
            (select max(%s) from trip_route join route on route.id = trip_route.route
             where trip_route.trip = trip.id and trip_route.trip_status_type <> :cancelled)"""
            .formatted(CompositionSql.ARRIVAL);

    private static final Map<String, String> TRIP_SORT = Map.of(
            "routeNumbers", ROUTE_NUMBERS,
            "duration", TRIP_ARRIVAL + " - trip.planned_dt",
            "plannedDt", "trip.planned_dt"
    );

    static SqlQuery trips(TripFilter filter, Visibility.Access access, ListSort sort) {
        return trips(filter, null, access, sort);
    }

    /**
     * Рейсы: строка - рейс; маршруты рейса - вторым проходом ({@link TripSql#tripRoutesOf}). Маршрут, станция,
     * депо и видимость по месту - по любому маршруту рейса.
     *
     * @param ids id рейсов: только эти рейсы; null или пусто - без условия
     */
    static SqlQuery trips(TripFilter filter, List<Long> ids, Visibility.Access access, ListSort sort) {
        SqlWhere where = new SqlWhere();
        where.param("cancelled", TripStatus.CANCELLED);
        where.param("done", TripStatus.DONE);
        where.visible(
                place(access, anyRoute(routeViaDepot("trip_route.route")), anyRoute(routeViaSection("trip_route.route"))),
                access.trips().isEmpty() ? null : "trip.id = any(:visTrips)",
                access.lnp() == null ? null : lnpTrip(),
                access);
        if (access.lnp() != null) {
            where.param("visLnpDuty", CrewDuty.LNP);
        }
        if (filter.id() != null) {
            where.add("trip.id = :id", "id", filter.id());
        }
        where.any("trip.id", "ids", ids);
        if (filter.route() != null) {
            where.add(anyRoute("trip_route.route = :route"), "route", filter.route());
        }
        if (filter.station() != null) {
            where.add(anyRoute("""
                    exists (select 1 from route_station
                            where route_station.route = trip_route.route and route_station.station = :station)"""),
                    "station", filter.station());
        }
        if (filter.wagon() != null && !filter.wagon().isBlank()) {
            where.add("""
                    exists (select 1 from trip_route_wagon
                            join trip_route on trip_route.id = trip_route_wagon.trip_route
                            join wagon on wagon.id = trip_route_wagon.wagon
                            where trip_route.trip = trip.id and strpos(wagon.number, :wagon) > 0
                              and""" + " " + TripWagonSql.WHERE.replace("\n", " ") + ")",
                    "wagon", filter.wagon().trim());
            // состав маршрута рейса по слою его статуса: вагон, которого в составе нет, рейс не находит
            TripWagonSql.PARAMS.forEach(where::param);
        }
        if (filter.from() != null) {
            // рейс, идущий в периоде, виден и если отправился раньше from
            where.param("inProgress", TripStatus.IN_PROGRESS);
            where.add("(trip.trip_status_type = :inProgress or " + TRIP_ARRIVAL + " >= :from)", "from",
                    filter.from());
        }
        if (filter.to() != null) {
            where.add("trip.planned_dt < :to", "to", filter.to());
        }
        where.any("trip.trip_status_type", "states", filter.states());

        return where.query("""
                select trip.id, trip.trip_status_type, trip.planned_dt, %1$s as route_numbers, %2$s as arrival,
                       (select min(trip_route.departed_dt) from trip_route
                        where trip_route.trip = trip.id) as departed_dt,
                       (select max(trip_route.arrived_dt) from trip_route
                        where trip_route.trip = trip.id and trip.trip_status_type = :done) as arrived_dt
                from trip
                """.formatted(ROUTE_NUMBERS, TRIP_ARRIVAL), sort.orderBy(TRIP_SORT, "trip.planned_dt"));
    }

    /** Есть маршрут рейса trip, для которого выполняется condition (условие на trip_route). */
    private static String anyRoute(String condition) {
        return "exists (select 1 from trip_route where trip_route.trip = trip.id and " + condition + ")";
    }

    /**
     * Рейс, в бригаде которого сотрудник visLnp записан ЛНП, в том числе сменённый в рейсе: рейс, где он был ЛНП,
     * остаётся ему виден. Параметры: visLnp, visLnpDuty.
     */
    private static String lnpTrip() {
        return """
                exists (select 1 from trip_crew
                        where trip_crew.trip = trip.id and trip_crew.usr = :visLnp
                          and trip_crew.crew_duty_type = :visLnpDuty)""";
    }

    // --- маршруты

    private static final Map<String, String> ROUTE_SORT = Map.of(
            "routeNumber", "route.route_number",
            "duration", RouteSql.DURATION
    );

    /**
     * @param active true - только действующие (dend пуст или не раньше сегодняшнего дня), false - только завершённые,
     *               null - все
     */
    static SqlQuery routes(RouteFilter filter, Boolean active, Visibility.Access access, ListSort sort) {
        SqlWhere where = new SqlWhere();
        where.visible(
                place(access, routeViaDepot("route.id"), routeViaSection("route.id")),
                access.trip() == null ? null
                        : "route.id in (select trip_route.route from trip_route where trip_route.trip = :visTrip)",
                null,
                access);
        where.any("route.route_kind", "kinds", filter.kinds());
        if (Boolean.TRUE.equals(active)) {
            where.add("(route.dend is null or route.dend >= current_date)");
        } else if (Boolean.FALSE.equals(active)) {
            where.add("route.dend < current_date");
        }

        return where.query("""
                select route.id, route.route_number, route.name, route.route_kind, route.transport_type, route.dbeg,
                       route.dend, %s as duration, route.conductor_hours, route.lnp_hours, route.pem_hours
                from route
                """.formatted(RouteSql.DURATION), sort.orderBy(ROUTE_SORT, "route.route_number"));
    }

    /**
     * Условие видимости по месту: открыт участок сотрудника - sectionCond; депо из фильтра - depotCond; открыто всё -
     * "true"; по месту не открыто - null.
     */
    private static String place(Visibility.Access access, String depotCond, String sectionCond) {
        if (!access.byPlace()) {
            return null;
        }
        return access.section() != null ? sectionCond : access.depot() != null ? depotCond : "true";
    }

    /**
     * Маршрут route идёт через станцию участка :visSection.
     */
    private static String routeViaSection(String route) {
        return """
                exists (select 1 from route_station join station on station.id = route_station.station
                        where route_station.route = %s and station.section = :visSection)""".formatted(route);
    }

    /**
     * Маршрут route идёт через станцию участка депо :visDepot.
     */
    private static String routeViaDepot(String route) {
        return """
                exists (select 1 from route_station
                        join station on station.id = route_station.station
                        join depot on depot.section = station.section
                        where route_station.route = %s and depot.id = :visDepot)""".formatted(route);
    }

    /**
     * Условия WHERE и их параметры.
     */

}
