package kz.zhsr.app.dto.wagon;

import kz.zhsr.app.dto.composition.PlanProblem;
import kz.zhsr.app.dto.composition.WagonCheck;
import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Проверка передачи вагонов перед сохранением - вычисляемое: блокеры и предупреждения вагонов, конфликты планов,
 * которые создаст передача, и блокер всей передачи.
 */
@Getter
@Setter
public class TransferPreview {
    /** проверка каждого вагона, в порядке тела запроса */
    private List<WagonCheck> wagons = new ArrayList<>();
    /** конфликты планов после передачи, которых до неё не было */
    private List<PlanProblem> problems = new ArrayList<>();
    /** сдавший, принявший или ответственные не указаны или не подходят - сообщение в виде Msg.json(); null - подходят */
    private Map<String, Object> blocker;
}
