package kz.zhsr.app.dto.timeline;

import kz.zhsr.app.dto.ref.TripRef;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * Участок полосы: вагон в одном расположении от dbeg до dend. Событие (прицепка, отцепка, передача) делит расположение
 * на участки: оно же открывает свой участок.
 */
@Getter
@Setter
public class TimelineSegment {
    /** начало участка */
    private OffsetDateTime dbeg;
    /** конец участка; null - без конца: вагон остаётся в этом расположении */
    private OffsetDateTime dend;
    /** вид расположения (location_type) */
    private long locationType;
    /** место расположения по виду: станция, депо, парк отстоя или рейс */
    private Long place;
    /** рейс, в котором вагон; null - вагон не в рейсе */
    private TripRef trip;
    /** станция отправления рейса участка; null - не в рейсе */
    private Long departureStation;
    /** станция прибытия рейса участка; null - не в рейсе */
    private Long arrivalStation;
    /** участок выполнен: расположение по журналу; false - по плану */
    private boolean fact;
    /** вагон на участке в поезде: в рейсе, а вне рейса - в проезде (до рейса или после него, до отцепки) */
    private boolean inTrain;
    /** событие, которое открыло участок; null - участок открыт расположением (отправление, прибытие) */
    private TimelineEvent event;
}
