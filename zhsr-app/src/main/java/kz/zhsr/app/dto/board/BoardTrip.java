package kz.zhsr.app.dto.board;

import kz.zhsr.app.dto.route.MapPoint;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Карточка поезда: рейс, его остановки и положение.
 *
 * @param id          маршрут рейса (trip_route.id)
 * @param routeNumber номер маршрута (route.route_number)
 * @param routeName   название маршрута (route.name)
 * @param planned     плановое отправление с начальной станции
 * @param departed    фактическое отправление; null - ещё не отправился
 * @param cancelled   рейс отменён
 * @param delayMin    опоздание сейчас, минут; 0 - вовремя
 * @param position    положение поезда; null - неизвестно или поезд не в пути
 * @param trainStatus состояние поезда для цвета: {@code BoardTrainStatus}
 * @param positionKm  километр маршрута, на котором поезд; null - положение неизвестно
 * @param stops       остановки по порядку маршрута (станции следования без остановки не входят)
 * @param line        линия маршрута на карте; пусто - линии нет
 */
public record BoardTrip(long id, String routeNumber, String routeName, OffsetDateTime planned,
                        OffsetDateTime departed, boolean cancelled, int delayMin, MapPoint position,
                        Double positionKm, int trainStatus, List<BoardStop> stops, List<MapPoint> line) {
    public BoardTrip {
        stops = stops == null ? List.of() : List.copyOf(stops);
        line = line == null ? List.of() : List.copyOf(line);
    }
}
