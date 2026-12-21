package kz.zhsr.app.dto.request;

import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;
import java.util.List;

/**
 * Фильтр списка заявок (Ф-ЗАЯ-06).
 *
 * @param scope      mine - поданные сотрудником; todo - ждут его действия лично (назначены ему, в работе у него,
 *                   ждут его приёма); all - видные ему: по службе для исполнения, ждут его действия или поданы
 *                   им, администратору - все; пусто - все заявки
 * @param query      поиск по номеру заявки, номеру вагона и названию неисправности
 * @param statuses   статусы (request_status_type)
 * @param severities критичность (severity_type)
 * @param services   службы (service)
 * @param faultTypes неисправности (fault_type)
 * @param depot      текущее депо того, кто был исполнителем в момент первого выполнения (id); null - без ограничения
 * @param trip       рейс заявки: заявки на любом его маршруте рейса
 * @param wagon      вагон заявки (id)
 * @param from       с этой даты включительно; null - без ограничения. Время подачи заявки; но если выбраны только
 *                   завершённые статусы ({@code RequestRights.ENDED_STATUSES}) или задан openAlways - время, когда
 *                   заявка стала в текущем статусе (выполнена, закрыта - время выполнения, закрытия)
 * @param to         по эту дату включительно; null - без ограничения; время то же, что у from
 * @param openAlways true - период относится только к завершённым заявкам, остальные проходят его при любой дате
 */
public record RequestFilter(
        String scope,
        String query,
        List<Long> statuses,
        List<Long> severities,
        List<Long> services,
        List<Long> faultTypes,
        Long depot,
        Long trip,
        Long wagon,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
        boolean openAlways
) {
}
