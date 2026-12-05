package kz.zhsr.app.dto.board;

import java.util.List;

/**
 * Табло станции.
 *
 * @param station станция
 * @param kind    вид табло: {@code BoardKind}
 * @param rows    строки по времени события; пусто - поездов нет
 * @param trains  поезда для карты: рейсы строк этого вида табло; не отправившиеся стоят на начальной станции
 */
public record Board(BoardStation station, int kind, List<BoardRow> rows, List<BoardTrain> trains) {
    public Board {
        rows = rows == null ? List.of() : List.copyOf(rows);
        trains = trains == null ? List.of() : List.copyOf(trains);
    }
}
