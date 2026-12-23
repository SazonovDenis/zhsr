package kz.zhsr.app.dto.composition;

import kz.zhsr.app.dto.ref.TripRouteRef;
import kz.zhsr.app.dto.ref.UserRef;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Маршрут рейса на экране состава: отметки отправления и прибытия в журнале, выбор маршрута рейса, остановки.
 */
@Getter
@Setter
public class CompositionMark {
    /** маршрут рейса - вычисляемое */
    private TripRouteRef tripRoute;
    /** маршрут (route.id) */
    private long route;
    private long tripStatusType;
    private OffsetDateTime plannedDt;
    /** фактическое отправление; null - маршрут рейса не отправлен */
    private OffsetDateTime departedDt;
    /** фактическое прибытие; null - маршрут рейса не прибыл */
    private OffsetDateTime arrivedDt;
    /** плановое прибытие: плановое отправление плюс время в пути маршрута - вычисляемое */
    private OffsetDateTime arrival;
    /** время последнего факта журнала маршрута рейса: раньше него факт не вносится; null - фактов нет - вычисляемое */
    private OffsetDateTime lastFactDt;
    /** остановки маршрута по порядку - id станций - вычисляемое */
    private List<Long> stops = List.of();
    /** остановки маршрута по порядку - route_station.id - вычисляемое */
    private List<Long> routeStations = List.of();
    /** время стоянки на остановках по расписанию маршрута рейса, по порядку stops - вычисляемое */
    private List<OffsetDateTime> stopTimes = List.of();
    /** кто отменил маршрут рейса; null - не отменён или в истории действий нет */
    private UserRef cancelledByUsr;
    private OffsetDateTime cancelledDt;
}
