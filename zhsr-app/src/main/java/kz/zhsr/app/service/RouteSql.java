package kz.zhsr.app.service;

/**
 * SQL маршрутов, общий для запросов разных сервисов.
 */
public final class RouteSql {

    /**
     * Время в пути маршрута route, мин: прибытие на конечную станцию минус отправление с начальной (route_station,
     * минуты от полуночи); у маршрута без станций 0. Выражение для select, where и order by; маршрут - таблица route
     * запроса.
     */
    public static final String DURATION = """
            (select coalesce(max(route_station.arrival_min) - min(route_station.departure_min), 0)
             from route_station where route_station.route = route.id)""";

    /** Число вагонов маршрута :route по типам вагона: wagon_type, count. */
    public static String wagonTypes() {
        return """
                select wagon.wagon_type, count(*) as count
                from route_wagon
                join wagon on wagon.id = route_wagon.wagon
                where route_wagon.route = :route
                group by wagon.wagon_type
                order by wagon.wagon_type""";
    }

    /** Маршруты вагонов :wagons: wagon, route, train_number. */
    public static String wagonRoutes() {
        return """
                select route_wagon.wagon, route_wagon.route, route.train_number
                from route_wagon
                join route on route.id = route_wagon.route
                where route_wagon.wagon = any(:wagons)
                order by route_wagon.wagon, route.train_number""";
    }

    private RouteSql() {
    }
}
