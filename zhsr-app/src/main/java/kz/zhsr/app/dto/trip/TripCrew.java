package kz.zhsr.app.dto.trip;

import kz.zhsr.app.dto.ref.UserRef;
import kz.zhsr.app.dto.composition.CompositionChange;
import kz.zhsr.app.dto.composition.CompositionWagon;
import kz.zhsr.app.dto.composition.WagonProblem;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * Маршрут рейса: вагоны его состава по порядку, бригада рейса и операции с составом маршрута рейса.
 */
@Getter
@Setter
public class TripCrew {
    private Route tripRoute;
    /** вагоны состава маршрута рейса на время маршрута рейса: до отправления - ожидаемый состав, после - факт; по
     * позиции */
    private List<Wagon> wagons = List.of();
    /** неготовность вагонов маршрута рейса - тот же расчёт, что в готовности рейса (TripReadiness); у маршрута рейса
     * в статусе «выполнен» и «отменён» пусто */
    private List<WagonProblem> problems = List.of();
    /** бригада рейса: одна на все маршруты рейса; вагоны сотрудника - этого маршрута рейса */
    private List<Member> crew = List.of();
    /** должности, которые рейсу не требуются (CrewDuty: начальник поезда или ПЭМ): строка бригады без сотрудника */
    private List<Long> notRequired = List.of();
    /** текущие отметки готовности маршрута рейса ролями (trip_route_ready), по времени - вычисляемое */
    private List<TripReady> ready = List.of();
    /** вошедший сотрудник записан начальником поезда рейса: действующим или сменённым в рейсе */
    private boolean wasChief;
    /** проверки бригады по пометкам шаблонов (как TripReadiness.crewNotChecked); у рейса не в статусе «план» и
     * «выполняется» пусто */
    private Map<String, List<String>> crewNotChecked = Map.of();
    /** время начала последнего чек-листа проверки бригады по пометке шаблона (как TripReadiness.crewCheckedDt) */
    private Map<String, OffsetDateTime> crewCheckedDt = Map.of();
    /** пометки проверок бригады, которые проводят по рейсу целиком, не по каждому сотруднику (как
     * TripReadiness.crewTripChecks) */
    private List<String> crewTripChecks = List.of();
    /** проверки рейса целиком: пометка шаблона -> id последнего чек-листа без сотрудника; чек-листа нет - пометки нет */
    private Map<String, Long> tripCheckLists = Map.of();
    /** прицепки и отцепки маршрута рейса: факты и ожидающие планы, по времени */
    private List<CompositionChange> changes = List.of();
    /** ожидающие планы, которые надо отметить или отменить до отправления: на станции отправления маршрута рейса */
    private List<CompositionChange> pending = List.of();
    /** отменённые планы маршрута рейса, по времени: их можно вернуть */
    private List<CompositionChange> cancelled = List.of();
    /** отработанные (подтверждённые) планы маршрута рейса, по времени */
    private List<CompositionChange> done = List.of();
    /** время последнего факта прицепки или отцепки маршрута рейса: удалить можно только факт этого времени; null -
     * фактов нет */
    private OffsetDateTime lastFactDt;

    /**
     * Маршрут рейса.
     */
    @Getter
    @Setter
    public static class Route {
        /** маршрут рейса (trip_route.id) */
        private long id;
        /** рейс (trip.id) */
        private long trip;
        /** порядок в рейсе */
        private int seq;
        /** маршрут (route) */
        private long route;
        private String routeNumber;
        /** название маршрута */
        private String name;
        private long tripStatusType;
        private long transportType;
        /** время в пути, мин */
        private int duration;
        private OffsetDateTime plannedDt;
        /** null - маршрут рейса не отправлен */
        private OffsetDateTime departedDt;
        /** null - маршрут рейса не прибыл */
        private OffsetDateTime arrivedDt;
        /** когда отмечено отправление; null - не отмечено */
        private OffsetDateTime departureMarkedDt;
        /** когда отмечено прибытие; null - не отмечено */
        private OffsetDateTime arrivalMarkedDt;
        /** отправление: фактическое, если было, иначе плановое */
        private OffsetDateTime departure;
        /** плановое прибытие */
        private OffsetDateTime arrival;
        /** станция отправления; null - у маршрута нет остановок */
        private Long departureStation;
        /** станция прибытия; null - у маршрута нет остановок */
        private Long arrivalStation;
        /** остановки маршрута по порядку - id станций */
        private List<Long> stops = List.of();
        /** остановки маршрута по порядку - route_station.id, по порядку stops */
        private List<Long> routeStations = List.of();
        /** время стоянки на остановках по расписанию маршрута рейса, по порядку stops */
        private List<OffsetDateTime> stopTimes = List.of();
        /** кто отменил маршрут рейса; null - не отменён или в истории действий нет */
        private UserRef cancelledByUsr;
        private OffsetDateTime cancelledDt;
    }

    /**
     * Вагон состава маршрута рейса: до отправления - по ожидаемому составу, после - по факту.
     */
    @Getter
    @Setter
    public static class Wagon extends CompositionWagon {
        /** позиция в составе: на отправлении (у прицепляемого в пути - при прицепке) */
        private int seq;
        /** номер вагона в составе тогда же */
        private int num;
        /** вагон едет в составе маршрута рейса: в статусе «план» - на отправлении, «выполняется» - сейчас,
         * «выполнен» - на прибытии; иначе отцеплен или прицепляется в пути */
        private boolean riding;
        /** прицепки и отцепки вагона на этом маршруте рейса: факты и ожидающие планы, по времени - вычисляемое */
        private List<CompositionChange> changes = List.of();
    }

    /**
     * Сотрудник бригады.
     */
    @Getter
    @Setter
    public static class Member {
        private UserRef usr;
        private long crewDutyType;
        private boolean senior;
        /** номера вагонов, за которые сотрудник отвечает на маршрут рейса (журнал ответственных: до отправления - план
         * на маршрут рейса, в пути - факт, после прибытия - факт на момент прибытия), у вагонов, которые едут в составе
         * - вычисляемое */
        private List<String> wagons = List.of();
        /** проверки сотрудника по рейсу: пометка шаблона (CheckTemplateCode.MEDICAL, BRIEFING) -> id последнего
         * чек-листа; чек-листа нет - пометки нет - вычисляемое */
        private Map<String, Long> checkLists = Map.of();
    }
}
