package kz.zhsr.app.service.request;

import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.dto.request.WagonRequestCount;
import kz.zhsr.core.constants.Severity;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Незакрытые заявки вагонов - пункт готовности вагона и рейса. Незакрытая заявка - работа ещё не выполнена: в любом
 * статусе, кроме завершённых ({@link RequestRights#ENDED_STATUSES}: выполнена, закрыта, отклонена, отменена). Считаются все заявки вагона, видимость сотрудника не применяется: готовность
 * - факт о вагоне. Отдельный компонент без RequestService: им пользуется загрузчик готовности рейсов.
 */
@Component
public class WagonRequests {

    private final Db db;

    public WagonRequests(Db db) {
        this.db = db;
    }

    /**
     * Числа незакрытых заявок вагонов; вагоны без незакрытых заявок в ответе не повторяются.
     */
    public List<WagonRequestCount> openCounts(List<Long> wagons) throws Exception {
        if (wagons.isEmpty()) {
            return List.of();
        }
        return db.loadSql(openCountsSql(), Map.of("wagons", wagons,
                "final", List.copyOf(RequestRights.ENDED_STATUSES), "critical", Severity.CRITICAL),
                WagonRequestCount.class);
    }

    /** Незакрытые заявки вагонов. Параметры wagons, final, critical. */
    private static String openCountsSql() {
        return """
                select repair_request.wagon, count(*) as open_count,
                       count(*) filter (where repair_request.severity_type = :critical) as critical_count
                from repair_request
                join repair_request_info on repair_request_info.repair_request = repair_request.id
                where repair_request.wagon = any(:wagons)
                  and not repair_request_info.request_status_type = any(:final)
                group by repair_request.wagon
                """;
    }
}
