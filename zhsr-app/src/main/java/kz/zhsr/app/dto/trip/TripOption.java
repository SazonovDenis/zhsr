package kz.zhsr.app.dto.trip;

import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Рейс как вариант выбора (комбо «Рейс»): рейс и его маршруты рейса. Строка таблицы рейсов ({@link TripRow}) - вариант
 * выбора и поля таблицы.
 */
@Getter
@Setter
public class TripOption {
    private long id;
    /** состояние рейса (trip_status_type), вычисляется по маршрутам рейса */
    private long tripStatusType;
    /** плановое отправление: самое раннее у неотменённых маршрутов рейса */
    private OffsetDateTime plannedDt;
    /** номера маршрутов неотменённых маршрутов рейса по порядку через стрелку: "655 → 656" - вычисляемое */
    private String routeNumbers;
    /** плановое прибытие рейса: самое позднее у неотменённых маршрутов рейса - вычисляемое */
    private OffsetDateTime arrival;
    /** время в пути рейса, мин: от планового отправления до планового прибытия - вычисляемое */
    private int duration;
    /** маршруты рейса по порядку, в том числе отменённые - вычисляемое */
    private List<TripRouteItem> tripRoutes = List.of();
}
