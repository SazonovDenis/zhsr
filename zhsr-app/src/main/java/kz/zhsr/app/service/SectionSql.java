package kz.zhsr.app.service;

/**
 * SQL участков ({@link SectionService}) и условий «сотрудник или вагон в узле».
 */
final class SectionSql {

    private SectionSql() {
    }

    /** Участки станций: station (id), section; только станции, входящие в участок. Без параметров. */
    static String stationSections() {
        return """
                select station.id, station.section
                from station
                where station.section is not null
                """;
    }

    /**
     * Сотрудники узла: включённые, у которых текущее расположение (usr_location) - станция узла, депо или парк отстоя участка узла, а если расположения
     * нет вовсе - принадлежность (usr_relation): участок узла, его станция, депо или парк отстоя. Сотрудник в рейсе в узле не
     * находится. Параметры: stations - станции узла, section - участок узла (null - у станции участка нет).
     */
    static String nodeStaff() {
        return """
                select usr.id
                from usr
                where not usr.disabled
                  and (usr.id in (select usr_location.usr from usr_location
                                  left join depot on depot.id = usr_location.depot
                                  left join yard on yard.id = usr_location.yard
                                  where usr_location.dend is null
                                    and (usr_location.station = any(:stations)
                                         or :section = coalesce(depot.section, yard.section)))
                       or (not exists (select 1 from usr_location
                                       where usr_location.usr = usr.id and usr_location.dend is null)
                           and usr.id in (select usr_relation.usr from usr_relation
                                          left join depot on depot.id = usr_relation.depot
                                          left join yard on yard.id = usr_relation.yard
                                          left join station on station.id = usr_relation.station
                                          where usr_relation.dend is null
                                            and :section = coalesce(usr_relation.section, depot.section,
                                                                    yard.section, station.section))))
                order by usr.full_name, usr.login
                """;
    }

}
