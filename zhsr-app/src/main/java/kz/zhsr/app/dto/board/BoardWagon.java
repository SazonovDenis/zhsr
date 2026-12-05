package kz.zhsr.app.dto.board;

/**
 * Рейс вагона.
 *
 * @param trip рейс, в котором вагон сейчас (trip.id)
 */
public record BoardWagon(long trip) {
}
