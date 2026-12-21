package kz.zhsr.app.dto.wagon;

import org.springframework.format.annotation.DateTimeFormat;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Фильтр списка вагонов.
 *
 * @param depot         id депо приписки вагона (принадлежность wagon_relation)
 * @param number        часть номера вагона
 * @param ids           id вагонов: только эти вагоны (например, состав поезда); пусто - без отбора
 * @param station       id станции: вагон на этой станции, в депо или в парке отстоя при ней
 * @param section       id участка: вагон на станции участка, в депо или в парке отстоя при ней; вместе со station - оба
 *                      условия
 * @param trip          id рейса, в составе которого вагон
 * @param route         id маршрута: только вагоны, отданные в использование в этот маршрут; null - без отбора
 * @param locationKinds id вида расположения вагона (location_type)
 * @param states        id состояния вагона (wagon_status_type)
 * @param classes       класс вагона (константы WagonClass); пусто - любой
 * @param at            момент (например, отправление рейса): дополнительно к текущим - расположение и состояние на
 *                      этот момент по журналам; null - не нужны
 * @param plan          true и задан at: станция, виды расположения и состояния отбираются, а расположение и
 *                      состояние на момент считаются по факту и по ожидающему плану (прицепки и отцепки поездов
 *                      до момента); иначе - только по текущим данным (отбор) и по факту (на момент)
 * @param tripRoute     id маршрута рейса, к которому подбирают вагоны, вместе со station или section: к вагонам на
 *                      станции (участке) добавляются вагоны других маршрутов рейса в статусе «план» и «выполняется»,
 *                      маршрут которых проходит станцию (участок) - любой станцией, и остановкой, и следования, - а
 *                      период (отправление - прибытие) пересекается с периодом маршрута рейса tripRoute
 */
public record WagonFilter(Long depot, String number, List<Long> ids, Long station, Long section, Long trip,
                          Long route,
                          List<Long> locationKinds, List<Long> states, List<Integer> classes,
                          @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime at, Boolean plan,
                          Long tripRoute) {
}
