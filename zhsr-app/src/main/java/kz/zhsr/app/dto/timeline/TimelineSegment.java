package kz.zhsr.app.dto.timeline;

import kz.zhsr.app.dto.ref.TripRouteRef;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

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
    /** место расположения по виду: станция, депо, парк отстоя или маршрут рейса */
    private Long place;
    /** маршрут рейса, в котором вагон; null - вагон не в рейсе */
    private TripRouteRef tripRoute;
    /** станция отправления маршрута рейса участка; null - не в рейсе */
    private Long departureStation;
    /** станция прибытия маршрута рейса участка; null - не в рейсе */
    private Long arrivalStation;
    /** участок выполнен: расположение по журналу; false - по плану */
    private boolean fact;
    /** вагон на участке в поезде: в рейсе, а вне рейса - в сцепе (до рейса или после прибытия, до отцепки) */
    private boolean inTrain;
    /** первое событие, которое открыло участок; null - участок открыт расположением (отправление, прибытие) */
    private TimelineEvent event;
    /**
     * все события, которые открыли участок, в одно время - по порядку выполнения: формирующие операции, затем целевая
     * (отцепка, передача, прицепка); первое - event
     */
    private List<TimelineEvent> events = new ArrayList<>();

    /** Событие, открывшее участок, - единственным; null - событий нет. */
    public void setEvent(TimelineEvent event) {
        this.event = event;
        this.events = event == null ? new ArrayList<>() : new ArrayList<>(List.of(event));
    }

    /** События, открывшие участок, по порядку; первое - event. */
    public void setEvents(List<TimelineEvent> events) {
        this.events = new ArrayList<>(events);
        this.event = events.isEmpty() ? null : events.get(0);
    }

    /** Ещё одно событие в то же время - после уже имеющихся. */
    public void addEvent(TimelineEvent e) {
        if (event == null) {
            setEvent(e);
        } else {
            events.add(e);
        }
    }
}
