package kz.zhsr.app.dto.route;

import lombok.Getter;
import lombok.Setter;

/**
 * Норма вагонов маршрута (route_wagon_norm): сколько вагонов типа и класса нужно в составе маршрута рейса.
 */
@Getter
@Setter
public class RouteWagonNorm {
    /** тип вагона (wagon_type.id) */
    private long wagonType;
    /** класс вагона - константы WagonClass */
    private int wagonClass;
    /** число вагонов, больше нуля */
    private int quantity;
}
