package kz.zhsr.app.dto.route;

import java.util.List;

/**
 * Маршруты, на которые назначен вагон.
 *
 * @param wagon  id вагона
 * @param routes маршруты вагона по номеру поезда; пусто - вагон не назначен ни на один маршрут
 */
public record WagonRoutes(long wagon, List<RouteTrain> routes) {

    /**
     * Маршрут вагона.
     *
     * @param id          id маршрута
     * @param trainNumber номер поезда маршрута
     */
    public record RouteTrain(long id, String trainNumber) {
    }
}
