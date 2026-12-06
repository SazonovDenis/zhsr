package kz.zhsr.app.dto.check;

import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;
import java.util.List;

/**
 * Фильтр списка проверок (Ф-ЧЕК-04): шаблон, вагон, рейс, проверяемый сотрудник (usr), набор вагонов (пусто - все), поиск по номеру вагона, период начала проверки.
 */
public record CheckListFilter(
        Long template,
        String code,
        Long wagon,
        Long trip,
        Long usr,
        List<Long> wagons,
        String query,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to
) {
}
