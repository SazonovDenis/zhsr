package kz.zhsr.app.service.ref;

/**
 * SQL ссылок на рейс и маршрут рейса.
 */
public final class TripRefSql {

    /**
     * Номера маршрутов рейса по порядку через стрелку: "655 → 656". Выражение для select; рейс - таблица trip запроса.
     */
    public static final String ROUTE_NUMBERS = """
            (select string_agg(route.route_number, ' → ' order by trip_route.seq)
             from trip_route
             join route on route.id = trip_route.route
             where trip_route.trip = trip.id)""";

    private TripRefSql() {
    }

}
