package kz.zhsr.app.dto.train;

import kz.zhsr.app.dto.ref.TrainRef;
import kz.zhsr.app.dto.ref.TripRef;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Рейс, плановая прицепка вне рейса или план передачи, у вагонов которых есть неготовность: в списке проблем планов
 * (GET /plan-problems) и в предупреждениях перед сохранением (GET /trains/{id}/wagon-problems).
 */
@Getter
@Setter
public class PlanProblem {
    /** плановое отправление рейса, плановое время прицепки или передачи */
    private OffsetDateTime dt;
    /** поезд; null - план передачи */
    private TrainRef train;
    /** строка плана передачи вагонов */
    private boolean transfer;
    /** акт плана передачи в списке проблем планов; null - не передача, предупреждение перед сохранением */
    private Long transferAct;
    /** рейс; null - прицепка вне рейса */
    private TripRef trip;
    /** плановая прицепка вне рейса (train_wagon_change.id); null - рейс */
    private Long trainWagonChange;
    private List<WagonProblem> problems = List.of();
}
