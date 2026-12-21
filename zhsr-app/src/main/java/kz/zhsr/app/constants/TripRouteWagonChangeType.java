package kz.zhsr.app.constants;

/**
 * Что операция с составом делает с вагоном: значения trip_route_wagon_change_item.change_type.
 */
public final class TripRouteWagonChangeType {

    /**
     * Прицепка: вагон входит в состав маршрута рейса и в поезд маршрута рейса.
     */
    public static final int ATTACH = 1;

    /**
     * Отцепка: вагон выходит из состава маршрута рейса и из поезда; вне рейса - только из поезда.
     */
    public static final int DETACH = 2;

    /**
     * Порядок и нумерация: вагону задаются позиция и номер в составе маршрута рейса.
     */
    public static final int SEQ_NUM = 3;

    private TripRouteWagonChangeType() {
    }

}
