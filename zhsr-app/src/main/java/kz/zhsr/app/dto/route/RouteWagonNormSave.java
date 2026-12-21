package kz.zhsr.app.dto.route;

import java.util.List;

/**
 * Тело сохранения норм вагонов маршрута: полный набор норм.
 *
 * @param norms нормы; тип и класс вагона не повторяются; пусто - норм нет
 */
public record RouteWagonNormSave(List<RouteWagonNorm> norms) {
}
