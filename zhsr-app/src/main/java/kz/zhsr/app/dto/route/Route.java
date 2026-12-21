package kz.zhsr.app.dto.route;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.util.List;

/**
 * Карточка маршрута: маршрут и все его станции по порядку.
 */
@Getter
@Setter
public class Route {
    private long id;
    private String routeNumber;
    private String name;
    /** вид маршрута (константы RouteKind) */
    private int routeKind;
    private long transportType;
    private LocalDate dbeg;
    /** null - маршрут действует */
    private LocalDate dend;
    private Double conductorHours;
    private Double lnpHours;
    private Double pemHours;
    private List<RoutePoint> points = List.of();
    /** вагоны, отданные в использование в маршрут, по типам вагона; пусто - вагонов нет */
    private List<RouteWagonType> wagonTypes = List.of();
    /** нормы вагонов по типу и классу, по типу и классу вагона; пусто - норм нет */
    private List<RouteWagonNorm> wagonNorms = List.of();
}
