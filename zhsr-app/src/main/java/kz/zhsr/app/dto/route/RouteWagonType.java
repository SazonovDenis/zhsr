package kz.zhsr.app.dto.route;

/**
 * Вагоны одного типа, отданные в использование в маршрут.
 *
 * @param wagonType id типа вагона (справочник WagonType)
 * @param count     число вагонов этого типа
 */
public record RouteWagonType(long wagonType, int count) {
}
