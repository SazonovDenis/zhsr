package kz.zhsr.app.dto.composition;

import kz.zhsr.app.dto.ref.TripRouteRef;
import kz.zhsr.app.dto.ref.UserRef;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Вагон состава на момент: расположение, состояние, ответственные.
 */
@Getter
@Setter
public class CompositionMomentWagon {
    /** вагон (wagon.id) */
    private long wagon;
    /** вид расположения; null - на момент неизвестно */
    private Long locationType;
    /** место расположения по виду: станция, депо, парк отстоя или маршрут рейса */
    private Long place;
    /** станция расположения: сама станция, станция депо или парка отстоя; у вагона в рейсе - null */
    private Long station;
    /** маршрут рейса, в котором вагон на момент; null - вагон не в рейсе */
    private TripRouteRef tripRoute;
    /** состояние; null - на момент неизвестно */
    private Long wagonStatusType;
    /** с какого времени состояние на момент */
    private OffsetDateTime dbegStatus;
    /** ответственные на момент, по ФИО; пусто - не назначены - вычисляемое */
    private List<UserRef> responsibleUsrs = new ArrayList<>();
}
