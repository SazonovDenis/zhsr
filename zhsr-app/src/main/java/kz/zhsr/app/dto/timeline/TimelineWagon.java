package kz.zhsr.app.dto.timeline;

import kz.zhsr.app.dto.ref.WagonRef;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

/**
 * Вагон таймлайна: полосы расположений и событий. Первая полоса - от факта, следующие - планы, которые нельзя
 * продолжить от предыдущего события.
 */
@Getter
@Setter
public class TimelineWagon {
    private WagonRef wagon;
    /** модель вагона (wagon.model_type) */
    private Long modelType;
    /** полосы; у вагона без расположения - пусто */
    private List<TimelineLane> lanes = List.of();
}
