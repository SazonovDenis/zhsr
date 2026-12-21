package kz.zhsr.app.dto.board;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Строка табло станции.
 *
 * @param trip         маршрут рейса (trip_route.id)
 * @param seq          номер остановки станции в маршруте (route_station.seq)
 * @param routeNumber  номер маршрута (route.route_number)
 * @param routeName    название маршрута (route.name)
 * @param city         станция назначения (табло отправления) или отправления (табло прибытия)
 * @param via          станции остановок между этой станцией и city; пусто - без остановок
 * @param planned      время события на станции по расписанию
 * @param forecast     время события с учётом опоздания; у отменённого рейса равно planned
 * @param delayMin     опоздание, минут; 0 - вовремя
 * @param state        состояние: {@code BoardState}
 * @param distanceKm   расстояние от поезда до станции, км; null - положение поезда неизвестно или поезд не в пути
 * @param standsAt     станция, на которой сейчас стоит поезд; null - поезд не стоит
 * @param trainStatus  состояние поезда для цвета: {@code BoardTrainStatus}
 */
public record BoardRow(long trip, int seq, String routeNumber, String routeName, String city, List<String> via,
                       OffsetDateTime planned, OffsetDateTime forecast, int delayMin, int state, Integer distanceKm,
                       String standsAt, int trainStatus) {
    public BoardRow {
        via = via == null ? List.of() : List.copyOf(via);
    }
}
