package kz.zhsr.app.dto.timeline;

import lombok.Getter;
import lombok.Setter;

import java.util.List;

/**
 * Полоса таймлайна вагона: непрерывная цепочка расположений по времени; последнее расположение без конца.
 */
@Getter
@Setter
public class TimelineLane {
    private List<TimelineSegment> segments = List.of();
}
