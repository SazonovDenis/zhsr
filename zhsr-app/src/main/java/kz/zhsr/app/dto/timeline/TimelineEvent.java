package kz.zhsr.app.dto.timeline;

import kz.zhsr.app.dto.ref.TrainRef;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * Событие вагона на таймлайне: прицепка, отцепка или передача.
 */
@Getter
@Setter
public class TimelineEvent {
    /** что произошло: WagonLocationCause.ATTACH, DETACH или TRANSFER */
    private int cause;
    /** время события */
    private OffsetDateTime dt;
    /** событие выполнено; false - план */
    private boolean fact;
    /** операция, которую готовит окно, ещё не записанная: на таймлайне её черта пунктиром */
    private boolean candidate;
    /** поезд прицепки или отцепки; у передачи null */
    private TrainRef train;
    /** где: станция прицепки или отцепки; у передачи - расположение «куда» (вид и место) */
    private long locationType;
    private Long place;
}
