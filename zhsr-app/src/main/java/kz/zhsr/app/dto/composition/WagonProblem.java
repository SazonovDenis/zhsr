package kz.zhsr.app.dto.composition;

import kz.zhsr.app.dto.ref.TripRouteRef;
import kz.zhsr.app.dto.ref.WagonRef;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * Неготовность вагона к прицепке или к маршруту рейса - вычисляемое (WagonConflicts). Расположение (виды «другая станция»
 * и «в депо или парке») - поля locationType, place, station и needStation; занятость в другом маршруте рейса - поля
 * tripRoute, dbeg, dend и fact, на каждый другой маршрут рейса - своя запись. Вид «вагон нужен другому плану» - поля
 * другого плана: tripRoute - маршрут рейса, пусто - передача; needDt, needStation или needLocationType и needPlace -
 * когда и где вагон нужен; locationType, place, station - куда уводит вагон этот план, пусто - занимает.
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
    /** id станции, депо, парка отстоя или маршрута рейса по locationType */
    private Long place;
    /** станция расположения; null - вагон в рейсе, станция неизвестна */
    private Long station;
    /** на какой станции вагон нужен */
    private Long needStation;
    /** где вагон нужен плану передачи (вид PLACE): вид расположения «откуда» (LocationType) */
    private Long needLocationType;
    /** id станции, депо или парка отстоя по needLocationType */
    private Long needPlace;

    /** почему вагон окажется в этом расположении - константы WagonLocationCause; null - вид "в другом рейсе" */
    private Integer causeType;
    /** время прибытия или отцепки; у текущего расположения "в рейсе" - прибытие маршрута рейса по плану; null - нет */
    private OffsetDateTime causeDt;
    /** маршрут рейса прибытия или запланированной отцепки; у текущего расположения "в рейсе" - этот маршрут рейса */
    private TripRouteRef causeTripRoute;
    /** станция прибытия маршрута рейса, в котором вагон сейчас; null - вагон не в рейсе или станция не задана */
    private Long causeStation;

    /** причина неготовности - другой план: планы конкурируют за вагон; false - мешает факт */
    private boolean competition;

    /** другой маршрут рейса */
    private TripRouteRef tripRoute;
    /** с какого времени вагон в другом маршруте рейса: прицепка или отправление */
    private OffsetDateTime dbeg;
    /** когда вагон освободится: запланированная отцепка или прибытие; null - без конца */
    private OffsetDateTime dend;
    /** станция запланированной отцепки или прибытия (dend); null - не известна */
    private Long dendStation;
    /**
     * вагон в другом маршруте рейса по факту, а не по плану; у причины «передача» - передача, которая ожидает приёма
     */
    private boolean fact;
}
