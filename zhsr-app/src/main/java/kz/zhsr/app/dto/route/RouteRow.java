package kz.zhsr.app.dto.route;

import lombok.Getter;
import lombok.Setter;


/**
 * Строка таблицы маршрутов: вариант выбора маршрута и поля таблицы. Все станции маршрута (точки) - только в карточке
 * маршрута ({@link Route}, GET /routes/{id}).
 */
@Getter
@Setter
public class RouteRow extends RouteOption {
    /** вид перевозки (transport_type) */
    private long transportType;
    /** норма часов за рейс для проводника */
    private Double conductorHours;
    /** норма часов за рейс для ЛНП */
    private Double lnpHours;
    /** норма часов за рейс для ПЭМ */
    private Double pemHours;
}
