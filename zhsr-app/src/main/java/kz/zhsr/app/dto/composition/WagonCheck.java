package kz.zhsr.app.dto.composition;

import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Проверка операции (прицепки, отцепки, передачи) для одного вагона перед сохранением - вычисляемое: что не даст её
 * выполнить и о чём предупредить. Сообщения - в виде Msg.json(): {"message": ключ, "params": {...}}.
 */
@Getter
@Setter
public class WagonCheck {
    /** вагон (wagon.id) */
    private long wagon;
    /** блокеры: операции вагона выполнить нельзя, сохранение их отклонит */
    private List<Map<String, Object>> blockers = new ArrayList<>();
    /** предупреждения: сохранить можно */
    private List<Map<String, Object>> warnings = new ArrayList<>();
    /** время предварительного шага не задано или передача фактом не оформлена: без них сохранить нельзя */
    private boolean stepsUnset;
}
