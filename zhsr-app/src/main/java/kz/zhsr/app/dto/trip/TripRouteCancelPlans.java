package kz.zhsr.app.dto.trip;

import kz.zhsr.app.dto.composition.CompositionChange;
import kz.zhsr.app.dto.ref.TripRouteRef;
import kz.zhsr.app.dto.ref.UserRef;
import kz.zhsr.app.dto.ref.WagonRef;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

/**
 * Что отменит отмена маршрута рейса (Ф-РЕЙ-05): ожидающие планы операций с составом и ответственных.
 */
@Getter
@Setter
public class TripRouteCancelPlans {
    private TripRouteRef tripRoute;
    /** ожидающие планы операций с составом, по времени */
    private List<CompositionChange> changes = List.of();
    /** ожидающие планы ответственных, по номеру вагона, затем по стадии */
    private List<Responsible> responsibles = List.of();

    /**
     * План ответственных за вагон.
     */
    @Getter
    @Setter
    public static class Responsible {
        /** запись журнала ответственных (wagon_responsible.id) */
        private long id;
        private WagonRef wagon;
        /** стадия маршрута рейса: WagonResponsibleTripPoint */
        private int tripPoint;
        /** ответственные по ФИО; пусто - ответственных нет */
        private List<UserRef> usrs = List.of();
    }
}
