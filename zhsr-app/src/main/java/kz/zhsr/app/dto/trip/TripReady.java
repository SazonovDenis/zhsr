package kz.zhsr.app.dto.trip;

import kz.zhsr.app.dto.ref.UserRef;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * Текущая отметка готовности рейса ролью (trip_ready, dend пуст).
 */
@Getter
@Setter
public class TripReady {
    /** роль (role_type) - одна из TripReadyRole.ORDER */
    private long roleType;
    /** кто поставил отметку */
    private UserRef usr;
    /** true - рейс готов, false - отметка отменена */
    private boolean ready;
    /** когда поставлена отметка */
    private OffsetDateTime dbeg;
}
