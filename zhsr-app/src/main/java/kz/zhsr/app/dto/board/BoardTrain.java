package kz.zhsr.app.dto.board;

import kz.zhsr.app.dto.route.MapPoint;

import java.util.List;

/**
 * Поезд на карте табло.
 *
 * @param trip        маршрут рейса (trip_route.id)
 * @param routeNumber номер маршрута (route.route_number)
 * @param routeName   название маршрута (route.name)
 * @param point       положение поезда
 * @param point       положение поезда; не отправившегося - начальная станция
 * @param delayMin    опоздание, минут
 * @param status      состояние для цвета: {@code BoardTrainStatus}
 * @param route       весь маршрут по порядку, прорежен; пусто - линии нет
 * @param passed      сколько первых точек route поезд уже проехал
 * @param ahead       точка маршрута чуть впереди поезда по ходу: куда он направлен; null - нет
 */
public record BoardTrain(long trip, String routeNumber, String routeName, MapPoint point, int delayMin, int status,
                         List<MapPoint> route, int passed, MapPoint ahead) {
    public BoardTrain {
        route = route == null ? List.of() : List.copyOf(route);
    }
}
