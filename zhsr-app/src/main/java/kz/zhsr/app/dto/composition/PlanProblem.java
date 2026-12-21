package kz.zhsr.app.dto.composition;

import kz.zhsr.app.dto.ref.TripRouteRef;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Проблемы плана: маршрута рейса или передачи вагонов - вычисляемое.
 */
@Getter
@Setter
public class PlanProblem {
    /** плановое отправление маршрута рейса, плановое время прицепки или передачи */
    private OffsetDateTime dt;
    /** строка плана передачи вагонов */
    private boolean transfer;
    /** акт плана передачи в списке проблем планов; null - не передача, предупреждение перед сохранением */
    private Long transferAct;
    /** маршрут рейса; null - передача */
    private TripRouteRef tripRoute;
    private List<WagonProblem> problems = List.of();
}
