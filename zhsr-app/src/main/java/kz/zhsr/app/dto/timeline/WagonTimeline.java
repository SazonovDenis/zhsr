package kz.zhsr.app.dto.timeline;

import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Таймлайн вагонов (GET /wagon-timeline): события и расположения вагонов за период. Время по ширине не масштабируется,
 * сохраняется порядок событий. Всё поле вычисляемое.
 */
@Getter
@Setter
public class WagonTimeline {
    /** начало периода: запрошенное или вычисленное */
    private OffsetDateTime from;
    /** конец периода: запрошенный или вычисленный */
    private OffsetDateTime to;
    /** настоящий момент сервера */
    private OffsetDateTime now;
    /** вагоны таймлайна по порядку */
    private List<TimelineWagon> wagons = List.of();
    /**
     * маршрут рейса окна (Query.shownTripRoute) участком «в рейсе» от отправления до прибытия - своей строкой над
     * вагонами, независимо от того, есть ли в нём вагоны; null - не задан
     */
    private TimelineSegment route;
    /** маршруты рейса участков и событий таймлайна: план и факт отправления и прибытия - для подсказки */
    private List<TimelineTrip> trips = List.of();
}
