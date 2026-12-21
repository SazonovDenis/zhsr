package kz.zhsr.app.dto.board;

/**
 * Рейс вагона.
 *
 * @param trip маршрут рейса, в котором вагон сейчас (trip_route.id)
 */
public record BoardWagon(long trip) {
}
