package kz.zhsr.app.dto.board;

import kz.zhsr.app.dto.route.MapPoint;

/**
 * Станция табло.
 *
 * @param id    станция (station.id)
 * @param code  код станции (station.code): по нему станция указывается в адресе табло
 * @param name  название
 * @param point точка станции на карте; null - у станции точки нет
 */
public record BoardStation(long id, String code, String name, MapPoint point) {
}
