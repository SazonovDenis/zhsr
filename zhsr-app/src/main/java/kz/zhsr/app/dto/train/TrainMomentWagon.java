package kz.zhsr.app.dto.train;

import kz.zhsr.app.dto.ref.TripRef;
import kz.zhsr.app.dto.ref.UserRef;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Расположение, состояние и ответственные вагона на момент; имена полей - как у {@link TrainWagon}.
 */
@Getter
@Setter
public class TrainMomentWagon {
    /** вагон (wagon.id) */
    private long wagon;
    /** вид расположения; null - на момент неизвестно */
    private Long locationType;
    /** место расположения по виду: станция, депо, парк отстоя или рейс */
    private Long place;
    /** станция расположения: сама станция, станция депо или парка отстоя; у вагона в рейсе - null */
    private Long station;
    /** рейс, в котором вагон на момент; null - вагон не в рейсе */
    private TripRef trip;
    /** состояние; null - на момент неизвестно */
    private Long wagonStatusType;
    /** с какого времени состояние на момент */
    private OffsetDateTime dbegStatus;
    /** ответственные на момент, по ФИО; пусто - не назначены - вычисляемое */
    private List<UserRef> responsibleUsrs = new ArrayList<>();
}
