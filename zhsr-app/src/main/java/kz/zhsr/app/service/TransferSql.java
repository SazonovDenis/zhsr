package kz.zhsr.app.service;

import kz.zhsr.app.constants.TransferKind;
import kz.zhsr.app.constants.TransferPlanStatus;
import kz.zhsr.app.dto.common.ListSort;
import kz.zhsr.app.dto.wagon.TransferFilter;
import kz.zhsr.core.constants.TransferStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * SQL передач вагонов ({@link TransferService}).
 */
final class TransferSql {

    private TransferSql() {
    }

    /**
     * Вагон - как строка таблицы вагонов (ListSql), и передача, которая ждёт приёма по нему: номер акта и передаётся ли
     * вагон с имуществом. Параметр pending - состояние «ожидает приёма».
     */
    private static final String WAGONS = """
            select wagon.id, wagon.number, wagon.wagon_type, wagon.model_type, wagon_relation.depot,
                   wagon_relation.section,
                   wagon_info.location_type,
                   coalesce(wagon_info.station, wagon_info.depot, wagon_info.yard, wagon_info.trip_route) as place,
                   wagon_info.trip_route, wagon_info.dbeg_location, wagon_info.wagon_status_type,
                   wagon_info.dbeg_status, wagon_info.wagon_responsible,
                   wagon_info.run_km, wagon.initial_run_km,
                   (select transfer_act.number
                    from transfer_wagon
                    join transfer_act on transfer_act.id = transfer_wagon.transfer_act
                    where transfer_wagon.wagon = wagon.id and transfer_wagon.transfer_status_type = :pending
                    limit 1) as pending_act,
                   (select transfer_wagon.with_property
                    from transfer_wagon
                    where transfer_wagon.wagon = wagon.id and transfer_wagon.transfer_status_type = :pending
                    limit 1) as pending_with_property
            from wagon
            join wagon_info on wagon_info.wagon = wagon.id
            left join wagon_relation on wagon_relation.id = wagon_info.wagon_relation
            """;

    /**
     * Вагоны на станции. Параметры: station, pending.
     */
    static String stationWagons() {
        return WAGONS + """
                where wagon_info.station = :station
                order by wagon.number
                """;
    }

    /**
     * Вагоны по их id: те же поля, что у вагонов расположения. Параметры: wagons, pending.
     */
    static String wagonsByIds() {
        return WAGONS + """
                where wagon.id = any(:wagons)
                order by wagon.number
                """;
    }

    /**
     * Вагоны в депо. Параметры: depot, pending.
     */
    static String depotWagons() {
        return WAGONS + """
                where wagon_info.depot = :depot
                order by wagon.number
                """;
    }

    /**
     * Вагоны в парке отстоя. Параметры: yard, pending.
     */
    static String yardWagons() {
        return WAGONS + """
                where wagon_info.yard = :yard
                order by wagon.number
                """;
    }

    /**
     * Вагоны, которые могут оказаться в расположении к плановому времени: стоят в нём сейчас или придут по ожидающему
     * плану передачи, а на станцию - ещё по плану отцепки или в ожидаемом составе маршрута рейса, который прибывает на
     * эту станцию. Успеет ли вагон ко времени плана, показывают предупреждения. Параметры: station, depot, yard (два из
     * них null), pending; waitingKind, waiting - слой и состояние ожидающего плана передачи и плана состава; states -
     * состояния маршрутов рейса «план» и «выполняется»; detach - вид изменения «отцепка».
     */
    static String expectedWagons() {
        return WAGONS + """
                where wagon_info.station = :station or wagon_info.depot = :depot or wagon_info.yard = :yard
                   or wagon.id in (select transfer_wagon.wagon from transfer_wagon
                                   where transfer_wagon.kind = :waitingKind and transfer_wagon.plan_status = :waiting
                                     and (transfer_wagon.to_station = :station or transfer_wagon.to_depot = :depot
                                          or transfer_wagon.to_yard = :yard))
                   or wagon.id in (select trip_route_wagon_change_item.wagon from trip_route_wagon_change
                                   join trip_route_wagon_change_item
                                       on trip_route_wagon_change_item.trip_route_wagon_change
                                          = trip_route_wagon_change.id
                                   left join route_station
                                       on route_station.id = trip_route_wagon_change.route_station
                                   where trip_route_wagon_change.kind = :waitingKind
                                     and trip_route_wagon_change.plan_status = :waiting
                                     and trip_route_wagon_change_item.change_type = :detach
                                     and coalesce(trip_route_wagon_change.station, route_station.station) = :station)
                   or wagon.id in (select trip_route_wagon.wagon from trip_route_wagon
                                   join trip_route on trip_route.id = trip_route_wagon.trip_route
                                   where trip_route_wagon.kind = :waitingKind and trip_route_wagon.dend is null
                                     and trip_route.trip_status_type = any(:states)
                                     and (select route_station.station from route_station
                                          where route_station.route = trip_route.route and route_station.have_stop
                                          order by route_station.seq desc
                                          limit 1) = :station)
                order by wagon.number
                """;
    }

    /**
     * Сколько вагонов стоит в каждом расположении узла: на его станциях, в их депо и парках отстоя. Расположений
     * без вагонов нет. Параметры: stations - станции узла, section - участок узла.
     */
    static String placeWagons() {
        return """
                select wagon_info.station, wagon_info.depot, wagon_info.yard, count(*) as wagon_count
                from wagon_info
                left join depot on depot.id = wagon_info.depot
                left join yard on yard.id = wagon_info.yard
                where wagon_info.station = any(:stations) or depot.section = :section or yard.section = :section
                group by wagon_info.station, wagon_info.depot, wagon_info.yard
                """;
    }

    /**
     * Сотрудники узла с ролью. Параметры: role, staff - сотрудники узла ({@link SectionService#staff}).
     */
    static String roleStaff() {
        return """
                select usr.id
                from usr
                join usr_role on usr_role.usr = usr.id
                where usr_role.role_type = :role and usr.id = any(:staff)
                order by usr.full_name, usr.login
                """;
    }

    /**
     * Все включённые сотрудники по ФИО. Без параметров.
     */
    static String allUsers() {
        return """
                select usr.id
                from usr
                where not usr.disabled
                order by usr.full_name, usr.login
                """;
    }

    /**
     * Текущая принадлежность сотрудников. Поля: usr, branch - филиал, depot, yard, station - место принадлежности,
     * section - участок (явный или участок места). Параметр: usrs.
     */
    static String usersRelation() {
        return """
                select usr_relation.usr, usr_relation.branch, usr_relation.depot, usr_relation.yard, usr_relation.station,
                       coalesce(usr_relation.section, depot.section, yard.section, station.section) as section
                from usr_relation
                left join depot on depot.id = usr_relation.depot
                left join yard on yard.id = usr_relation.yard
                left join station on station.id = usr_relation.station
                where usr_relation.dend is null and usr_relation.usr = any(:usrs)
                """;
    }

    /**
     * Текущее расположение сотрудников. Поля: usr, station, depot, yard, trip_route. Параметр: usrs.
     */
    static String usersLocation() {
        return """
                select usr_location.usr, usr_location.station, usr_location.depot, usr_location.yard,
                       usr_location.trip_route
                from usr_location
                where usr_location.dend is null and usr_location.usr = any(:usrs)
                """;
    }

    /** Участок расположения «откуда» записи передачи. */
    private static final String FROM_JOIN = """
            left join depot on depot.id = transfer_wagon.from_depot
            left join yard on yard.id = transfer_wagon.from_yard
            left join station on station.id = transfer_wagon.from_station
            """;

    private static final Map<String, String> ACT_SORT = Map.of(
            "number", "transfer_act.number",
            "section", "(select section.name from transfer_wagon " + FROM_JOIN
                    + " left join section on section.id = coalesce(depot.section, yard.section, station.section)"
                    + " where transfer_wagon.transfer_act = transfer_act.id limit 1)",
            "transferredDt", "(select min(transfer_wagon.dt) from transfer_wagon"
                    + " where transfer_wagon.transfer_act = transfer_act.id)",
            "receivedDt", "(select max(transfer_wagon.received_dt) from transfer_wagon"
                    + " where transfer_wagon.transfer_act = transfer_act.id)"
    );

    private static final String ACT_SELECT = """
            select transfer_act.id, transfer_act.number, transfer_act.comment, transfer_act.created_by_usr,
                   transfer_act.created_dt
            from transfer_act
            """;

    /**
     * Один акт. Параметр: id.
     */
    static String one() {
        return ACT_SELECT + "where transfer_act.id = :id";
    }

    /**
     * Акты, в которых есть записи вагонов по фильтру, не больше 500.
     *
     * @param filter  состояния приёма и состояния плана (пусто оба - любые); номер вагона; период - плановое время,
     *                время сдачи или приёма в периоде
     * @param section участок узла сотрудника: акты с расположением «откуда» в участке; null - все акты
     * @param sort    сортировка: номер, участок, время, время приёма; по умолчанию сначала позднее время
     */
    static SqlQuery list(TransferFilter filter, Long section, ListSort sort) {
        SqlWhere where = new SqlWhere();
        where.add("exists (select 1 from transfer_wagon where transfer_wagon.transfer_act = transfer_act.id)");
        if (section != null) {
            where.add("exists (select 1 from transfer_wagon " + FROM_JOIN
                    + " where transfer_wagon.transfer_act = transfer_act.id"
                    + " and coalesce(depot.section, yard.section, station.section) = :section)", "section", section);
        }
        List<String> states = new ArrayList<>();
        if (filter.states() != null && !filter.states().isEmpty()) {
            states.add("transfer_wagon.transfer_status_type = any(:states)");
            where.param("states", filter.states());
        }
        if (filter.planStates() != null && !filter.planStates().isEmpty()) {
            states.add("transfer_wagon.plan_status = any(:planStates)");
            where.param("planStates", filter.planStates());
        }
        if (!states.isEmpty()) {
            where.add("exists (select 1 from transfer_wagon where transfer_wagon.transfer_act = transfer_act.id and ("
                    + String.join(" or ", states) + "))");
        }
        if (filter.query() != null && !filter.query().isBlank()) {
            where.add("""
                    exists (select 1 from transfer_wagon
                            join wagon on wagon.id = transfer_wagon.wagon
                            where transfer_wagon.transfer_act = transfer_act.id
                              and strpos(wagon.number, :query) > 0)""", "query", filter.query().trim());
        }
        if (filter.from() != null || filter.to() != null) {
            where.add("exists (select 1 from transfer_wagon where transfer_wagon.transfer_act = transfer_act.id and ("
                    + inPeriod("transfer_wagon.dt", filter) + " or "
                    + inPeriod("transfer_wagon.received_dt", filter) + "))");
            if (filter.from() != null) {
                where.param("from", filter.from());
            }
            if (filter.to() != null) {
                where.param("toNext", filter.to().plusDays(1));
            }
        }
        return where.query(ACT_SELECT,
                sort.orderBy(ACT_SORT, ACT_SORT.get("transferredDt") + " desc, transfer_act.number desc")
                        + " limit 500");
    }

    /** Время column в периоде фильтра: не раньше первого дня и раньше дня после последнего. */
    private static String inPeriod(String column, TransferFilter filter) {
        List<String> parts = new ArrayList<>();
        if (filter.from() != null) {
            parts.add(column + " >= :from");
        }
        if (filter.to() != null) {
            parts.add(column + " < :toNext");
        }
        return "(" + String.join(" and ", parts) + ")";
    }

    /**
     * Сколько актов с вагонами, ожидающими приёма, ждёт сотрудника: на станцию принимает приёмщик, в депо или парк
     * отстоя - мастер депо участка «откуда»; администратор - все. Параметры: pending; admin; receiver, master - роли
     * сотрудника; section - участок сотрудника.
     */
    static String pendingForMe() {
        return """
                select count(distinct transfer_wagon.transfer_act) as pending_count
                from transfer_wagon
                """ + FROM_JOIN + """
                where transfer_wagon.transfer_status_type = :pending
                  and (:admin
                       or (coalesce(depot.section, yard.section, station.section) = :section
                           and ((transfer_wagon.to_station is not null and :receiver)
                                or (transfer_wagon.to_station is null and :master))))
                """;
    }

    /**
     * Записи вагонов актов по порядку в акте. Параметры: acts, pending.
     */
    static String actWagons() {
        return """
                select transfer_wagon.id, transfer_wagon.transfer_act, transfer_wagon.wagon, wagon.number,
                       transfer_wagon.with_property, transfer_wagon.kind, transfer_wagon.plan_status,
                       transfer_wagon.transfer_status_type, transfer_wagon.dt,
                       transfer_wagon.from_station, transfer_wagon.from_depot, transfer_wagon.from_yard,
                       transfer_wagon.to_station, transfer_wagon.to_depot, transfer_wagon.to_yard,
                       coalesce(depot.section, yard.section, station.section) as section,
                       transfer_wagon.transferred_by_usr, transfer_wagon.received_by_usr, transfer_wagon.received_dt,
                       transfer_wagon.transfer_receive_act, transfer_receive_act.reject_reason,
                       transfer_cancel_act.cancel_reason,
                       transfer_wagon.cancelled_by_usr, transfer_wagon.cancelled_dt, transfer_wagon.wagon_responsible,
                       (select plan.dt from transfer_wagon plan
                        where plan.id = transfer_wagon.transfer_wagon_plan) as plan_dt,
                       exists (select 1 from transfer_wagon fact
                               where fact.transfer_wagon_plan = transfer_wagon.id
                                 and fact.transfer_status_type = :pending) as plan_pending
                from transfer_wagon
                join wagon on wagon.id = transfer_wagon.wagon
                left join transfer_receive_act on transfer_receive_act.id = transfer_wagon.transfer_receive_act
                left join transfer_cancel_act on transfer_cancel_act.id = transfer_wagon.transfer_cancel_act
                """ + FROM_JOIN + """
                where transfer_wagon.transfer_act = any(:acts)
                order by transfer_wagon.transfer_act, transfer_wagon.seq, wagon.number
                """;
    }

    /**
     * Ожидающие планы передачи вагонов, ближайшие первыми. Параметры: wagons.
     */
    static String waitingPlans() {
        return """
                select transfer_wagon.wagon, transfer_wagon.transfer_act, transfer_wagon.dt,
                       transfer_wagon.from_station, transfer_wagon.from_depot, transfer_wagon.from_yard,
                       transfer_wagon.to_station, transfer_wagon.to_depot, transfer_wagon.to_yard
                from transfer_wagon
                where transfer_wagon.wagon = any(:wagons) and transfer_wagon.kind = %d
                  and transfer_wagon.plan_status = %d
                order by transfer_wagon.dt
                """.formatted(TransferKind.PLAN, TransferPlanStatus.WAITING);
    }

    /** Ответственные, выбранные в планах, по ФИО. Параметр: records - transfer_wagon.id. */
    static String planUsrs() {
        return """
                select transfer_wagon_usr.transfer_wagon, transfer_wagon_usr.usr
                from transfer_wagon_usr
                join usr on usr.id = transfer_wagon_usr.usr
                where transfer_wagon_usr.transfer_wagon = any(:records)
                order by usr.full_name, usr.login
                """;
    }

    /** Следующий номер акта таблицы table: transfer_act, transfer_receive_act или transfer_cancel_act. */
    static String nextId(String table) {
        return "select coalesce(max(id), 0) + 1 as next_id from " + table;
    }

    /** Сколько записей передачи ссылается на акт приёма. Параметр: act. */
    static String receiveActUse() {
        return """
                select count(*) as use_count
                from transfer_wagon
                where transfer_wagon.transfer_receive_act = :act
                """;
    }

}
