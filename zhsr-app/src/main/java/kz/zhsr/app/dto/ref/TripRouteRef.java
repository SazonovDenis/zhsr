package kz.zhsr.app.dto.ref;

import kz.kis.kisdbtools.ref.Ref;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * Маршрут рейса в данных.
 */
@Getter
@Setter
public class TripRouteRef extends Ref {
    /** рейс (trip.id) */
    private long trip;
    /** порядок в рейсе */
    private int seq;
    /** номер маршрута */
    private String routeNumber;
    /** название маршрута */
    private String name;
    /** плановое отправление */
    private OffsetDateTime plannedDt;
    /** номера маршрутов рейса по порядку через стрелку: "655 → 656" */
    private String routeNumbers;

    public TripRouteRef() {
    }

    public TripRouteRef(long id) {
        super(id);
    }
}
