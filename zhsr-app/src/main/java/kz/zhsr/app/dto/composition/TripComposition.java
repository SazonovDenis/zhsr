package kz.zhsr.app.dto.composition;

import kz.zhsr.app.dto.ref.TripRef;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

/**
 * Состав рейса (Ф-ПОЕ-02): маршруты рейса, журнал состава всех маршрутов рейса одной шкалой и участие вагонов.
 */
@Getter
@Setter
public class TripComposition {
    /** рейс - вычисляемое */
    private TripRef trip;
    private long tripStatusType;
    /** маршруты рейса по порядку: отметки отправления и прибытия, остановки, последний факт */
    private List<CompositionMark> tripRoutes = List.of();
    /** журнал всех маршрутов рейса: записи Факта и ожидающие записи Плана, по времени */
    private List<CompositionChange> changes = List.of();
    /** планы, отменённые вместе с отменёнными маршрутами рейса, по времени: только для показа */
    private List<CompositionChange> cancelled = List.of();
    /** участие вагонов в маршрутах рейса: оба слоя, вся история */
    private List<CompositionState> states = List.of();
    /** вагоны из журнала и участия с текущими расположением и состоянием */
    private List<CompositionWagon> compositionWagons = List.of();
    /** текущий сотрудник может менять состав: планировщик вагонов или администратор */
    private boolean canEdit;
    /** текущий сотрудник может прицеплять и отцеплять вагоны: кто меняет состав, а у маршрута рейса в пути - ещё
     * ЛНП рейса и мастер депо станции маршрута */
    private boolean canCouple;
}
