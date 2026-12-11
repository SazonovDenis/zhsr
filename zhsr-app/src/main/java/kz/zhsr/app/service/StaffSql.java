package kz.zhsr.app.service;

import kz.zhsr.app.dto.common.ListSort;
import kz.zhsr.app.dto.staff.StaffFilter;
import kz.zhsr.core.constants.TripStatus;

import java.time.ZoneId;
import java.util.List;
import java.util.Map;

/**
 * SQL {@link StaffService}: запросы с соединениями и условиями, которые не покрываются методами Db. Параметры
 * запросов - в описании каждого метода.
 */
final class StaffSql {

    /** Сотрудник в бригаде рейса в статусе «выполняется». Параметр: inProgress. */
    private static final String IN_TRIP = """
            exists (select 1 from trip_crew join trip on trip.id = trip_crew.trip
                    where trip_crew.usr = usr.id and trip_crew.dend is null
                      and trip.trip_status_type = :inProgress)""";

    /**
     * Поле сортировки списка -> выражение SQL: ФИО, логин, статус («в рейсе» - после свободных), участок.
     */
    private static final Map<String, String> SORT = Map.of(
            "fullName", "usr.full_name",
            "login", "usr.login",
            "factTrip", IN_TRIP,
            "section", "section.name"
    );

    private StaffSql() {
    }

    /**
     * Сотрудники по фильтру. Поля: id, full_name, login, disabled, created_dt, organization, branch, depot, station, section,
     * текущие (незакрытые) записи usr_relation; section - участок принадлежности: явный
     * или участок станции, депо, парка отстоя; branch - явный филиал или филиал участка; organization - организация
     * сотрудника (usr.organization).
     *
     * @param withDisabled показывать ли отключённых сотрудников
     * @param id           только этот сотрудник; null - все по фильтру
     */
    static SqlQuery list(StaffFilter filter, ListSort sort, boolean withDisabled, Long id) {
        SqlWhere where = new SqlWhere();
        where.param("inProgress", TripStatus.IN_PROGRESS);
        if (id != null) {
            where.add("usr.id = :id", "id", id);
        }
        if (!withDisabled) {
            where.add("usr.disabled = false");
        }
        if (filter.search() != null && !filter.search().isBlank()) {
            where.add("""
                    (strpos(lower(usr.full_name), lower(:search)) > 0
                     or strpos(lower(usr.login), lower(:search)) > 0
                     or strpos(lower(usr.phone), lower(:search)) > 0)""",
                    "search", filter.search().trim());
        }
        if (filter.organization() != null) {
            where.add("usr.organization = :organization", "organization",
                    filter.organization());
        }
        if (filter.branch() != null) {
            where.add("branch.id = :branch", "branch", filter.branch());
        }
        if (filter.section() != null) {
            where.add("section.id = :section", "section", filter.section());
        }
        if (filter.createdFrom() != null) {
            where.add("usr.created_dt >= :createdFrom", "createdFrom",
                    filter.createdFrom().atStartOfDay(ZoneId.systemDefault()).toOffsetDateTime());
        }
        if (filter.createdTo() != null) {
            where.add("usr.created_dt < :createdTo", "createdTo",
                    filter.createdTo().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toOffsetDateTime());
        }
        if (filter.trip() != null) {
            where.add("exists (select 1 from trip_crew where trip_crew.usr = usr.id and trip_crew.trip = :trip)",
                    "trip", filter.trip());
        }
        if (filter.train() != null) {
            where.add("""
                    exists (select 1 from trip_crew join trip on trip.id = trip_crew.trip
                            where trip_crew.usr = usr.id and trip.train = :train and trip.trip_status_type = any(:active))""",
                    "train", filter.train());
            where.param("active", List.of(TripStatus.PLANNED, TripStatus.IN_PROGRESS));
        }
        return where.query("""
                select usr.id, usr.full_name, usr.login, usr.disabled, usr.created_dt,
                       usr.organization, branch.id as branch,
                       usr_relation.depot, usr_relation.yard, usr_relation.station, section.id as section
                from usr
                left join usr_relation on usr_relation.usr = usr.id and usr_relation.dend is null
                left join depot on depot.id = usr_relation.depot
                left join yard on yard.id = usr_relation.yard
                left join station on station.id = usr_relation.station
                left join section on section.id = coalesce(usr_relation.section, depot.section, yard.section,
                                                           station.section)
                left join branch on branch.id = coalesce(usr_relation.branch, section.branch)
                """, sort.orderBy(SORT, "usr.full_name, usr.login"));
    }

    /**
     * Рейсы сотрудников в статусе «план» и «выполняется», по плановому отправлению. Поля: usr, trip, crew_duty_type,
     * trip_status_type. Параметры: usrs, states.
     */
    static String activeTrips() {
        return """
                select trip_crew.usr, trip_crew.trip, trip_crew.crew_duty_type, trip.trip_status_type
                from trip_crew
                join trip on trip.id = trip_crew.trip
                where trip_crew.usr = any(:usrs) and trip_crew.dend is null and trip.trip_status_type = any(:states)
                order by trip.planned_dt, trip.id, trip_crew.crew_duty_type desc
                """;
    }

    /**
     * Вагоны, за которые сотрудники отвечают сейчас: текущий факт журнала ответственных. Поля: usr, wagon - по номеру
     * вагона. Параметры: usrs, fact.
     */
    static String factWagons() {
        return """
                select wagon_responsible_usr.usr, wagon_responsible.wagon
                from wagon_responsible
                join wagon_responsible_usr on wagon_responsible_usr.wagon_responsible = wagon_responsible.id
                join wagon on wagon.id = wagon_responsible.wagon
                where wagon_responsible_usr.usr = any(:usrs) and wagon_responsible.kind = :fact
                  and wagon_responsible.dend is null
                order by wagon.number
                """;
    }

    /**
     * Вагоны сотрудников по ожидающему плану ответственных на рейс (стадия - отправление) рейсов trips. Поля: usr,
     * trip, wagon - по номеру вагона. Параметры: usrs, trips, plan, waiting, departure.
     */
    static String planWagons() {
        return """
                select wagon_responsible_usr.usr, wagon_responsible.trip, wagon_responsible.wagon
                from wagon_responsible
                join wagon_responsible_usr on wagon_responsible_usr.wagon_responsible = wagon_responsible.id
                join wagon on wagon.id = wagon_responsible.wagon
                where wagon_responsible_usr.usr = any(:usrs) and wagon_responsible.trip = any(:trips)
                  and wagon_responsible.kind = :plan and wagon_responsible.plan_status = :waiting
                  and wagon_responsible.trip_point = :departure
                order by wagon.number
                """;
    }

}
