package kz.zhsr.app.dto.trip;

import kz.zhsr.app.dto.composition.WagonProblem;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Рейс целиком: маршруты рейса по порядку, у каждого - состав, бригада рейса и операции с составом.
 */
@Getter
@Setter
public class TripCard {
    private Trip trip;
    /** маршруты рейса по порядку (seq) */
    private List<TripCrew> tripRoutes = List.of();
    /** неготовность рейса целиком: по всем маршрутам рейса (TripReadiness); у рейса в статусе «выполнен» и «отменён»
     * пусто */
    private List<WagonProblem> problems = List.of();

    /**
     * Рейс.
     */
    @Getter
    @Setter
    public static class Trip {
        private long id;
        /** статус: вычисляемый бэком по маршрутам рейса */
        private long tripStatusType;
        /** плановое отправление рейса: самое раннее у неотменённых маршрутов рейса */
        private OffsetDateTime plannedDt;
        /** номера маршрутов рейса по порядку через стрелку: "655 → 656" */
        private String routeNumbers;
        /** плановое прибытие рейса: самое позднее у неотменённых маршрутов рейса */
        private OffsetDateTime arrival;
        /** станция отправления первого маршрута рейса; null - у маршрута нет остановок */
        private Long departureStation;
        /** маршрут рейса, который отправляется следующим (первый в статусе «план», все маршруты рейса, с остановки
         * которых он начинается, отправлены); null - такого нет */
        private Long nextTripRoute;
    }
}
