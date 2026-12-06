package kz.zhsr.app.service;

import kz.zhsr.app.dto.common.ListSort;
import kz.zhsr.app.dto.wagon.TransferFilter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * SQL актов приёма-передачи ({@link TransferService}).
 */
final class TransferSql {

    private TransferSql() {
    }

    /**
     * Вагон - как строка таблицы вагонов (ListSql), и акт, который ждёт приёма по нему: номер и передаётся ли вагон в
     * нём с имуществом. Параметр pending - статус акта «ожидает приёма».
     */
    private static final String WAGONS = """
            select wagon.id, wagon.number, wagon.wagon_type, wagon.model_type, wagon_relation.depot,
                   wagon_relation.section,
                   wagon_info.location_type,
                   coalesce(wagon_info.station, wagon_info.depot, wagon_info.yard, wagon_info.trip) as place,
                   wagon_info.trip, wagon_info.dbeg_location, wagon_info.wagon_status_type,
                   wagon_info.dbeg_status, wagon_info.wagon_responsible,
                   wagon_info.run_km, wagon.initial_run_km,
                   (select transfer_act.number
                    from transfer_act_wagon
                    join transfer_act on transfer_act.id = transfer_act_wagon.transfer_act
                    where transfer_act_wagon.wagon = wagon.id and transfer_act.act_status_type = :pending
                    limit 1) as pending_act,
                   (select transfer_act_wagon.with_property
                    from transfer_act_wagon
                    join transfer_act on transfer_act.id = transfer_act_wagon.transfer_act
                    where transfer_act_wagon.wagon = wagon.id and transfer_act.act_status_type = :pending
                    limit 1) as pending_with_property
            from wagon
            join wagon_info on wagon_info.wagon = wagon.id
            left join wagon_relation on wagon_relation.id = wagon_info.wagon_relation
            """;

    /**
     * Вагоны на станции. Параметры: station, pending - состояние акта «ожидает приёма».
     */
    static String stationWagons() {
        return WAGONS + """
                where wagon_info.station = :station
                order by wagon.number
                """;
    }

    /**
     * Вагоны акта по их id: те же поля, что у вагонов расположения. Параметры: wagons, pending.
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
     * Сколько вагонов стоит в каждом расположении узла: на его станциях, в их депо и парках отстоя. Расположений
     * без вагонов нет. Параметр: stations - станции узла.
     */
    static String placeWagons() {
        return """
                select wagon_info.station, wagon_info.depot, wagon_info.yard, count(*) as wagon_count
                from wagon_info
                left join depot on depot.id = wagon_info.depot
                left join yard on yard.id = wagon_info.yard
                where coalesce(wagon_info.station, depot.station, yard.station) = any(:stations)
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
     * Текущая принадлежность сотрудников. Поля: usr, depot, station (станция депо), section (явный участок или участок
     * станции депо). Параметр: usrs.
     */
    static String usersRelation() {
        return """
                select usr_relation.usr, usr_relation.depot, depot.station,
                       coalesce(usr_relation.section, station.section) as section
                from usr_relation
                left join depot on depot.id = usr_relation.depot
                left join station on station.id = depot.station
                where usr_relation.dend is null and usr_relation.usr = any(:usrs)
                """;
    }

    /**
     * Текущее расположение сотрудников. Поля: usr, station, trip. Параметр: usrs.
     */
    static String usersLocation() {
        return """
                select usr_location.usr, usr_location.station, usr_location.trip
                from usr_location
                where usr_location.dend is null and usr_location.usr = any(:usrs)
                """;
    }

    private static final Map<String, String> ACT_SORT = Map.of(
            "number", "transfer_act.number",
            "station", "coalesce(section.name, station.name)",
            "transferredDt", "transfer_act.transferred_dt",
            "receivedDt", "transfer_act.received_dt"
    );

    /**
     * Акт: поля акта и станция акта - станция расположения «откуда».
     */
    private static final String ACT_SELECT = """
                select transfer_act.id, transfer_act.number,
                       transfer_act.from_station, transfer_act.from_depot, transfer_act.from_yard,
                       transfer_act.to_station, transfer_act.to_depot, transfer_act.to_yard, transfer_act.work_type,
                       transfer_act.act_status_type, transfer_act.transferred_dt, transfer_act.received_dt,
                       transfer_act.reject_reason, transfer_act.transferred_by_usr, transfer_act.received_by_usr,
                       transfer_act.created_by_usr,
                       transfer_act.transferred_by_name, transfer_act.received_by_name,
                       coalesce(transfer_act.from_station, depot.station, yard.station) as station
                from transfer_act
                left join depot on depot.id = transfer_act.from_depot
                left join yard on yard.id = transfer_act.from_yard
                left join station on station.id = coalesce(transfer_act.from_station, depot.station, yard.station)
                left join section on section.id = station.section
                """;

    /**
     * Один акт. Параметр: id.
     */
    static String one() {
        return ACT_SELECT + "where transfer_act.id = :id";
    }

    /**
     * Акты по фильтру, не больше 500.
     *
     * @param filter   состояния; номер вагона - в акте есть вагон, номер которого содержит строку; период - акт сдан
     *                 или принят в период
     * @param stations станции узла сотрудника: акт со станцией «откуда» в узле; null - все акты
     * @param sort     сортировка: номер, участок (название участка станции акта, без участка - станции), дата сдачи,
     *                 дата приёма; по умолчанию новые сдачи первыми
     */
    static SqlQuery list(TransferFilter filter, List<Long> stations, ListSort sort) {
        SqlWhere where = new SqlWhere();
        if (stations != null) {
            where.add("coalesce(transfer_act.from_station, depot.station, yard.station) = any(:stations)", "stations",
                    stations);
        }
        where.any("transfer_act.act_status_type", "states", filter.states());
        if (filter.query() != null && !filter.query().isBlank()) {
            where.add("""
                    exists (select 1 from transfer_act_wagon
                            join wagon on wagon.id = transfer_act_wagon.wagon
                            where transfer_act_wagon.transfer_act = transfer_act.id
                              and strpos(wagon.number, :query) > 0)""", "query", filter.query().trim());
        }
        if (filter.from() != null || filter.to() != null) {
            where.add("(" + inPeriod("transfer_act.transferred_dt", filter) + " or "
                      + inPeriod("transfer_act.received_dt", filter) + ")");
            if (filter.from() != null) {
                where.param("from", filter.from());
            }
            if (filter.to() != null) {
                where.param("toNext", filter.to().plusDays(1));
            }
        }
        return where.query(ACT_SELECT,
                sort.orderBy(ACT_SORT, "transfer_act.transferred_dt desc, transfer_act.number desc") + " limit 500");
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
     * Сколько актов ждёт приёма сотрудником: на станцию принимает приёмщик, в депо или парк отстоя - мастер депо, на
     * станции узла своего депо; администратор - все. Станция акта - станция расположения «откуда». Параметры: pending -
     * статус «ожидает приёма»; admin; receiver, master - роли сотрудника; stations - станции узла его депо.
     */
    static String pendingForMe() {
        return """
                select count(*) as pending_count
                from transfer_act
                left join depot on depot.id = transfer_act.from_depot
                left join yard on yard.id = transfer_act.from_yard
                where transfer_act.act_status_type = :pending
                  and (:admin
                       or (coalesce(transfer_act.from_station, depot.station, yard.station) = any(:stations)
                           and ((transfer_act.to_station is not null and :receiver)
                                or (transfer_act.to_station is null and :master))))
                """;
    }

    /**
     * Вагоны актов. Параметр: acts.
     */
    static String actWagons() {
        return """
                select transfer_act_wagon.transfer_act, transfer_act_wagon.wagon, wagon.number, transfer_act_wagon.with_property,
                       transfer_act_wagon.wagon_responsible
                from transfer_act_wagon
                join wagon on wagon.id = transfer_act_wagon.wagon
                where transfer_act_wagon.transfer_act = any(:acts)
                order by transfer_act_wagon.transfer_act, transfer_act_wagon.seq
                """;
    }

    /**
     * Следующий номер акта.
     */
    static String nextActId() {
        return "select coalesce(max(transfer_act.id), 0) + 1 as next_id from transfer_act";
    }

}
