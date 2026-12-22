package kz.zhsr.app.dto.timeline;

import kz.zhsr.app.dto.ref.TripRouteRef;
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
    /** записанный план, выполнение которого отметит окно: время и подпись - как у операции окна, черта - плана */
    private boolean marked;
    /** передача оформлена актом, который ожидает приёма: вагон ещё в «откуда» */
    private boolean pending;
    /** маршрут рейса прицепки или отцепки; у передачи null */
    private TripRouteRef tripRoute;
    /** где: станция прицепки или отцепки; у передачи - расположение «куда» (вид и место) */
    private long locationType;
    private Long place;
    /** передача: расположение «откуда» (вид и место); у прицепки и отцепки, а также если не выбрано, - null */
    private Long fromLocationType;
    private Long fromPlace;
}
