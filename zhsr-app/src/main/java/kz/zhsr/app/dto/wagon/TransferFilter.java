package kz.zhsr.app.dto.wagon;

import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;
import java.util.List;

/**
 * Фильтр списка актов передачи (Ф-АКТ-02).
 *
 * @param states     состояния приёма (transfer_status_type); оба списка состояний пусты - все
 * @param planStates состояния плана (TransferPlanStatus)
 * @param query      поиск по номеру вагона: в акте есть вагон, номер которого содержит строку; пусто - все
 * @param from       период: первый день; плановое время, время сдачи или приёма в периоде; null - без начала
 * @param to         период: последний день; null - без конца
 */
public record TransferFilter(
        List<Long> states,
        List<Long> planStates,
        String query,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to
) {
}
