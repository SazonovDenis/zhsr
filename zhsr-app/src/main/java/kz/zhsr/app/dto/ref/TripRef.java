package kz.zhsr.app.dto.ref;

import kz.kis.kisdbtools.ref.Ref;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * Рейс в данных.
 */
@Getter
@Setter
public class TripRef extends Ref {
    /** номера маршрутов рейса по порядку через стрелку: "655 → 656" */
    private String routeNumbers;
    /** плановое отправление рейса: первого маршрута рейса */
    private OffsetDateTime plannedDt;

    public TripRef() {
    }

    public TripRef(long id) {
        super(id);
    }
}
