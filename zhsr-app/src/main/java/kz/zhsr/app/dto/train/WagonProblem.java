package kz.zhsr.app.dto.train;

import kz.zhsr.app.dto.ref.TrainRef;
import kz.zhsr.app.dto.ref.TripRef;
import kz.zhsr.app.dto.ref.WagonRef;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * Неготовность вагона к прицепке или к рейсу - вычисляемое (WagonProblems). Расположение (виды «другая станция» и «в
 * депо или парке») - поля locationType, place, station и needStation; занятость в другом поезде - поля train, trip, dbeg,
 * dend и fact, на каждый другой поезд - своя запись. Вид «вагон нужен другому плану» - поля другого плана: trip и train
 * (рейс), train без trip (прицепка вне рейса), без обоих - передача; needDt, needStation или needLocationType и
 * needPlace - когда и где вагон нужен; locationType, place, station - куда уводит вагон этот план, пусто - занимает.
 */
@Getter
@Setter
public class WagonProblem {
    private WagonRef wagon;
    /** константы WagonProblemType */
    private int wagonProblemType;
    /** уровень пункта готовности - константы ReadinessLevel */
    private int readinessLevel;

    /** когда нужен вагон: начало промежутка, в котором нужен вагон */
    private OffsetDateTime needDt;

    /** где будет вагон: вид расположения (LocationType); null - неизвестно */
    private Long locationType;
    /** id станции, депо, парка отстоя или рейса по locationType */
    private Long place;
    /** станция расположения; null - вагон в рейсе, станция неизвестна */
    private Long station;
    /** на какой станции вагон нужен */
    private Long needStation;
    /** где вагон нужен плану передачи (вид PLACE): вид расположения «откуда» (LocationType) */
    private Long needLocationType;
    /** id станции, депо или парка отстоя по needLocationType */
    private Long needPlace;

    /** почему вагон окажется в этом расположении - константы WagonLocationCause; null - вид "в другом поезде" */
    private Integer causeType;
    /** время прибытия или отцепки; у текущего расположения "в рейсе" - прибытие этого рейса по плану; null - нет */
    private OffsetDateTime causeDt;
    /** прибывающий рейс; у текущего расположения "в рейсе" - этот рейс */
    private TripRef causeTrip;
    /** поезд запланированной отцепки */
    private TrainRef causeTrain;
    /** станция прибытия рейса, в котором вагон сейчас; null - вагон не в рейсе или станция не задана */
    private Long causeStation;

    /** причина неготовности - другой план: планы конкурируют за вагон; false - мешает факт */
    private boolean competition;

    /** другой поезд */
    private TrainRef train;
    /** рейс другого поезда в это время; null - поезд не в рейсе */
    private TripRef trip;
    /** с какого времени вагон в другом поезде: прицепка */
    private OffsetDateTime dbeg;
    /** когда вагон освободится: запланированная отцепка; null - отцепка не запланирована */
    private OffsetDateTime dend;
    /** станция запланированной отцепки (dend); null - отцепка не запланирована или станция не задана */
    private Long dendStation;
    /** прицепка к другому поезду выполнена фактом, а не запланирована */
    private boolean fact;
}
