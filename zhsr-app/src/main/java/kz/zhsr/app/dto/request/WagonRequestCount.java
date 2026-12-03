package kz.zhsr.app.dto.request;

import lombok.Getter;
import lombok.Setter;

/**
 * Сколько у вагона незакрытых заявок (работа не выполнена: кроме выполненных, закрытых, отклонённых и отменённых) и сколько из них критических. Вагона без
 * незакрытых заявок в ответе нет.
 */
@Getter
@Setter
public class WagonRequestCount {
    /** вагон (id) */
    private long wagon;
    /** незакрытых заявок */
    private int openCount;
    /** из них критических */
    private int criticalCount;
}
