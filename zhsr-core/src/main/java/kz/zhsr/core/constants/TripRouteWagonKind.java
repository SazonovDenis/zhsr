package kz.zhsr.core.constants;

/**
 * Слой журнала состава маршрута рейса и состояний, которые он строит: значения trip_route_wagon_change.kind,
 * trip_route_wagon.kind и train_wagon.kind.
 */
public final class TripRouteWagonKind {

    /**
     * План: у журнала - запланированная операция; у состояния - ожидаемый состав маршрута рейса и ожидаемый поезд.
     */
    public static final int PLAN = 1;

    /**
     * Факт: у журнала - операция, которая состоялась; у состояния - история состава и поезда.
     */
    public static final int FACT = 2;

    private TripRouteWagonKind() {
    }

}
