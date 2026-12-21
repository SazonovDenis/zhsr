package kz.zhsr.app.dto.composition;

import kz.zhsr.app.dto.ref.TrainRef;
import kz.zhsr.app.dto.ref.TripRouteRef;
import kz.zhsr.app.dto.ref.UserRef;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Вагон состава с текущими расположением, состоянием, ответственными и поездом.
 */
@Getter
@Setter
public class CompositionWagon {
    /** вагон (wagon.id) */
    private long wagon;
    private String number;
    private long wagonType;
    /** класс вагона - константы WagonClass */
    private int wagonClass;
    /** модель вагона; null - не задана */
    private Long modelType;
    private Long locationType;
    /** место расположения по виду: станция, депо, парк отстоя или маршрут рейса; null - не задано */
    private Long place;
    /** станция расположения: только если вагон стоит на станции; в депо, парке отстоя и рейсе - null */
    private Long station;
    /** участок расположения: участок станции, депо или парка отстоя; у вагона в рейсе - null */
    private Long section;
    /** маршрут рейса, в котором вагон сейчас; null - вагон не в рейсе */
    private TripRouteRef tripRoute;
    private long wagonStatusType;
    /** с какого времени текущее состояние */
    private OffsetDateTime dbegStatus;
    /** текущая запись журнала ответственных (wagon_responsible); null - журнал ответственных пуст */
    private Long wagonResponsible;
    /** текущие ответственные за вагон, по ФИО; пусто - не назначены - вычисляемое */
    private List<UserRef> responsibleUsrs = new ArrayList<>();
    /** пассажирский вагон: норма проводников - только для пассажирских - вычисляемое */
    private boolean passenger;
    /** поезд вагона сейчас по факту; null - вагон не в поезде - вычисляемое */
    private TrainRef train;
}
