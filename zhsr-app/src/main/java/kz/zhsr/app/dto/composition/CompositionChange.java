package kz.zhsr.app.dto.composition;

import kz.zhsr.app.dto.ref.TrainRef;
import kz.zhsr.app.dto.ref.TripRouteRef;
import kz.zhsr.app.dto.ref.UserRef;
import kz.zhsr.app.dto.ref.WagonRef;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Запись журнала состава (trip_route_wagon_change), план или факт: прицепка или отцепка вагона или порядок и нумерация
 * вагонов маршрута рейса; вне рейса - отцепка вагона от поезда на станции. У прицепки и отцепки вагон - поля wagon,
 * seq, num, train (строка trip_route_wagon_change_item); у порядка и нумерации - tripRouteWagonChangeItem.
 */
@Getter
@Setter
public class CompositionChange {
    private long id;
    /** маршрут рейса; null - операция вне рейса */
    private TripRouteRef tripRoute;
    /** вагон прицепки или отцепки; у порядка и нумерации null */
    private WagonRef wagon;
    /** порядок и нумерация: все вагоны состава по позициям; у прицепки и отцепки пусто */
    private List<CompositionChangeItem> tripRouteWagonChangeItem = List.of();
    /** слой: константы TripRouteWagonKind */
    private int kind;
    /** статус плана: константы TripRouteWagonPlanStatus; у факта null */
    private Integer planStatus;
    /** вид: константы TripRouteWagonChangeType */
    private Integer changeType;
    /** время: у плана плановое, у факта фактическое */
    private OffsetDateTime dt;
    /** позиция, на которую прицепляют вагон; иначе null */
    private Integer seq;
    /** номер, с которым прицепляют вагон; иначе null */
    private Integer num;
    /** поезд, в который вагон входит прицепкой или из которого выходит отцепкой; у порядка и нумерации null */
    private TrainRef train;
    /** у ожидающего плана прицепки: номер, который вагон получит, если num занят; иначе null - вычисляемое */
    private Integer expectedNum;
    /** у порядка и нумерации (факт или ожидающий план): меняется порядок вагонов - вычисляемое */
    private boolean seqChanged;
    /** у порядка и нумерации (факт или ожидающий план): меняются номера вагонов - вычисляемое */
    private boolean numChanged;
    /** станция операции вне рейса; на маршруте рейса null - станция остановки, stopStation */
    private Long station;
    /** остановка маршрута рейса (route_station); null - вне рейса */
    private Long routeStation;
    /** станция остановки routeStation; вне рейса null - вычисляемое */
    private Long stopStation;
    /** у факта: отработанный им план (trip_route_wagon_change.id); null - факт без плана */
    private Long tripRouteWagonChangePlan;
    /** кто внёс */
    private UserRef usr;
    /** основания, примечания */
    private String comment;
    /** у ожидающего плана на остановке в пути: ответственные выбраны заранее - вычисляемое */
    private boolean responsibleChosen;
    /** выбранные заранее ответственные (план в wagon_responsible); пусто при responsibleChosen - "не назначен" -
     * вычисляемое */
    private List<UserRef> responsibleUsrs = new ArrayList<>();
    /** у факта по плану: плановое время - вычисляемое */
    private OffsetDateTime planDt;
    /** у факта по плану: плановая станция (станция плана или его остановки) - вычисляемое */
    private Long planStation;
    /** у отработанного плана: факт, который его отработал (trip_route_wagon_change.id); иначе null - вычисляемое */
    private Long fact;
    /** у плана: плановое время прошло, план не отмечен - вычисляемое */
    private boolean overdue;
    /** текущий сотрудник может отметить план выполненным - вычисляемое */
    private boolean canMark;
    /** текущий сотрудник может отменить план - вычисляемое */
    private boolean canCancel;
    /** текущий сотрудник может удалить ошибочный факт - вычисляемое */
    private boolean canUndo;
    /** у отменённого плана: текущий сотрудник может вернуть план - вычисляемое */
    private boolean canRestore;
    /** текущий сотрудник может исправить запись: ожидающий план - целиком, факт - основания - вычисляемое */
    private boolean canEdit;
}
