package kz.zhsr.app.dto.trip;

import kz.zhsr.app.dto.composition.CompositionChange;
import kz.zhsr.app.dto.composition.PlanProblem;
import kz.zhsr.app.dto.ref.TripRouteRef;
import kz.zhsr.app.dto.ref.UserRef;
import lombok.Getter;
import lombok.Setter;

import java.util.List;
import java.util.Map;

/**
 * Что вернёт возврат отменённого рейса или маршрута рейса (Ф-РЕЙ-05): планы, отменённые вместе с ним.
 */
@Getter
@Setter
public class TripRestorePreview {
    /** возвращаемые маршруты рейса, по порядку */
    private List<Route> tripRoutes = List.of();
    /** проблемы планов вагонов после возврата */
    private List<PlanProblem> problems = List.of();

    /**
     * Планы маршрута рейса.
     */
    @Getter
    @Setter
    public static class Route {
        private TripRouteRef tripRoute;
        /** планы операций с составом, по времени */
        private List<Change> changes = List.of();
        /** планы ответственных, по номеру вагона, затем по стадии */
        private List<Responsible> responsibles = List.of();
    }

    /**
     * План операции с составом.
     */
    @Getter
    @Setter
    public static class Change {
        private CompositionChange change;
        /** почему план не вернётся (Msg.json); null - вернётся */
        private Map<String, Object> blocker;
        /** предупреждения о плане, который вернётся (Msg.json) */
        private List<Map<String, Object>> warnings = List.of();
    }

    /**
     * План ответственных за вагон.
     */
    @Getter
    @Setter
    public static class Responsible {
        /** план; ответственные - те, кого можно назначить и сейчас */
        private TripRouteCancelPlans.Responsible plan;
        /** ответственные, которых назначить уже нельзя: в план они не вернутся */
        private List<UserRef> dropped = List.of();
        /** почему план не вернётся (Msg.json); null - вернётся */
        private Map<String, Object> blocker;
    }
}
