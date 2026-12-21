package kz.zhsr.app.dto.composition;

import kz.zhsr.app.dto.ref.TripRouteRef;
import kz.zhsr.app.dto.ref.WagonRef;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * Где вагон пришлось бы отцепить перед прицепкой: вагон в составе другого маршрута рейса, который проходит станцию
 * прицепки, - отцепка от него на этой станции - вычисляемое. Формирующую операцию составляет окно прицепки.
 */
@Getter
@Setter
public class AttachDetach {
    private WagonRef wagon;
    /** маршрут рейса, от которого отцепят */
    private TripRouteRef tripRoute;
    /** станция маршрута (route_station), на которой отцепят */
    private long routeStation;
    /** станция отцепки */
    private long station;
    /**
     * время отцепки: план - время маршрута рейса на станции по расписанию; факт - время ожидающего плана отцепки
     * (plan), без него - время прицепки
     */
    private OffsetDateTime dt;
    /**
     * факт: ожидающий план отцепки от этого маршрута рейса не позже прицепки (trip_route_wagon_change.id) - отцепка
     * фактом отмечает его выполнение в его время и на его станции; нет - null
     */
    private Long plan;
    /** на станции у маршрута рейса есть остановка; false - станция следования: предупреждение */
    private boolean haveStop;
    /** вагон будет на станции позже времени прицепки: при сохранении - ошибка */
    private boolean late;
    /**
     * сотрудник может отцепить вагон фактом от этого маршрута рейса: планировщик вагонов и администратор, у маршрута
     * рейса в пути - ещё ЛНП того рейса и мастер депо станции маршрута
     */
    private boolean factDetachAllowed;
    /** фактическое прибытие того маршрута рейса (trip_route.arrived_dt); null - не прибыл */
    private OffsetDateTime arrivedDt;
    /** станция прибытия того маршрута рейса - последняя станция маршрута */
    private long arrivalStation;
    /** план: начало стоянки того маршрута рейса на станции отцепки по расписанию (прибытие); факт - null */
    private OffsetDateTime stopFrom;
    /** план: конец стоянки по расписанию (отправление); факт - null */
    private OffsetDateTime stopTo;
}
