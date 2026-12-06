package kz.zhsr.app.dto.wagon;

import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;
import java.util.List;

/**
 * Фильтр списка актов приёма-передачи (Ф-АКТ-02).
 *
 * @param states состояния (act_status_type); пусто - все
 * @param query  поиск по номеру вагона: в акте есть вагон, номер которого содержит строку; пусто - все
 * @param from   период: первый день; акт сдан или принят в период; null - без начала
 * @param to     период: последний день; null - без конца
 */
public record TransferFilter(
        List<Long> states,
        String query,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to
) {
}
