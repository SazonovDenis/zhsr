package kz.zhsr.app.dto.route;

import java.util.List;

/**
 * Тело сохранения вагонов маршрута: полный набор вагонов, отданных в использование в маршрут.
 *
 * @param wagons id вагонов; пусто - в маршруте вагонов нет
 */
public record RouteWagonSave(List<Long> wagons) {
}
