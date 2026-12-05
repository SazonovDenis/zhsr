package kz.zhsr.app.dto.board;

import java.time.OffsetDateTime;

/**
 * Остановка рейса в карточке поезда.
 *
 * @param seq               номер в маршруте (route_station.seq)
 * @param station           станция
 * @param km                расстояние от начальной станции маршрута, км (route_station.km)
 * @param arrival           прибытие по расписанию; null - у начальной станции
 * @param departure         отправление по расписанию; null - у конечной станции
 * @param forecastArrival   прибытие с учётом опоздания или фактическое; null - у начальной станции
 * @param forecastDeparture отправление с учётом опоздания или фактическое; null - у конечной станции
 * @param passed            поезд уже проехал станцию
 */
public record BoardStop(int seq, BoardStation station, int km, OffsetDateTime arrival, OffsetDateTime departure,
                        OffsetDateTime forecastArrival, OffsetDateTime forecastDeparture, boolean passed) {
}
