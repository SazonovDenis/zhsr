package kz.zhsr.app.dto.trip;

import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * Строка таблицы рейсов: вариант выбора рейса и поля таблицы.
 */
@Getter
@Setter
public class TripRow extends TripOption {
    /** фактическое отправление: первое у маршрутов рейса; null - рейс не отправлен - вычисляемое */
    private OffsetDateTime departedDt;
    /** фактическое прибытие: последнее у маршрутов рейса, если рейс выполнен; иначе null - вычисляемое */
    private OffsetDateTime arrivedDt;
    /**
     * готовность к отправлению следующего маршрута рейса (первого в статусе «План») - у рейса в статусе «План» и
     * «Выполняется»; у остальных null - вычисляемое
     */
    private TripReadiness readiness;
    /** вошедший сотрудник записан ЛНП в бригаде рейса - вычисляемое */
    private boolean myLnp;
    /** вошедший сотрудник записан ЛНП в рейсе: действующим или сменённым - вычисляемое */
    private boolean wasLnp;
}
