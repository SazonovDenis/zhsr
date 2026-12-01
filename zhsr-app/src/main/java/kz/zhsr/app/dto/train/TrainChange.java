package kz.zhsr.app.dto.train;

import kz.zhsr.app.dto.ref.TrainRef;
import kz.zhsr.app.dto.ref.TripRef;
import kz.zhsr.app.dto.ref.UserRef;
import kz.zhsr.app.dto.ref.WagonRef;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Запись журнала поезда (train_wagon_change), план или факт: прицепка или отцепка вагона или порядок и нумерация
 * вагонов. У прицепки и отцепки вагон - поля wagon, seq, num (строка train_wagon_change_item); у порядка и нумерации -
 * trainWagonChangeItem.
 */
@Getter
@Setter
public class TrainChange {
    private long id;
    private TrainRef train;
    /** вагон прицепки или отцепки; у порядка и нумерации null */
    private WagonRef wagon;
    /** порядок и нумерация: все вагоны состава по позициям; у прицепки и отцепки пусто */
    private List<TrainWagonChangeItem> trainWagonChangeItem = List.of();
    /** слой: константы TrainWagonKind */
    private int kind;
    /** статус плана: константы TrainWagonPlanStatus; у факта null */
    private Integer planStatus;
    /** вид: константы TrainWagonChangeType */
    private Integer changeType;
    /** время: у плана плановое, у факта фактическое */
    private OffsetDateTime dt;
    /** позиция, на которую прицепляют вагон; иначе null */
    private Integer seq;
    /** номер, с которым прицепляют вагон; иначе null */
    private Integer num;
    /** у ожидающего плана прицепки: номер, который вагон получит, если num занят; иначе null - вычисляемое */
    private Integer expectedNum;
    /** у порядка и нумерации (факт или ожидающий план): меняется порядок вагонов - вычисляемое */
    private boolean seqChanged;
    /** у порядка и нумерации (факт или ожидающий план): меняются номера вагонов - вычисляемое */
    private boolean numChanged;
    private long station;
    /** рейс прицепки или отцепки; null - вне рейса */
    private TripRef trip;
    /** остановка маршрута рейса (route_station); null - вне рейса */
    private Long routeStation;
    /** у факта: отработанный им план (train_wagon_change.id); null - факт без плана */
    private Long plan;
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
    /** у факта по плану: плановая станция - вычисляемое */
    private Long planStation;
    /** у отработанного плана: факт, который его отработал (train_wagon_change.id); иначе null - вычисляемое */
    private Long fact;
    /** у плана: плановое время прошло, план не отмечен - вычисляемое */
    private boolean overdue;
    /** текущий сотрудник может отметить план выполненным - вычисляемое */
    private boolean canMark;
    /** текущий сотрудник может отменить план - вычисляемое */
    private boolean canCancel;
    /** текущий сотрудник может удалить ошибочный факт (если факт последний у поезда) - вычисляемое */
    private boolean canUndo;
    /** у отменённого плана: текущий сотрудник может вернуть план - вычисляемое */
    private boolean canRestore;
    /** текущий сотрудник может исправить запись: ожидающий план - целиком, факт - основания - вычисляемое */
    private boolean canEdit;
}
