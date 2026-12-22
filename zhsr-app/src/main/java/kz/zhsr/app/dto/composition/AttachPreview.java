package kz.zhsr.app.dto.composition;

import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/**
 * Проверка пакетной прицепки перед сохранением - вычисляемое: блокеры и предупреждения вагонов и конфликты планов,
 * которые создаст прицепка.
 */
@Getter
@Setter
public class AttachPreview {
    /** проверка каждого вагона, в порядке тела запроса */
    private List<WagonCheck> wagons = new ArrayList<>();
    /** конфликты планов после прицепки; в проверке передачи перед прицепкой - только самой передачи */
    private List<PlanProblem> problems = new ArrayList<>();
}
