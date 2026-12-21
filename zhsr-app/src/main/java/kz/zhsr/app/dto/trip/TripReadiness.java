package kz.zhsr.app.dto.trip;

import kz.kis.kisdbtools.ref.Ref;
import kz.zhsr.app.dto.composition.WagonProblem;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * Готовность маршрута рейса к отправлению (у маршрута рейса в статусе «Выполняется» - по текущему состоянию) -
 * псевдо-ссылка по id маршрута рейса: данные пунктов готовности заполняет TripReadinessLoader вторым проходом
 * RefResolver. Тексты пунктов, вывод «выполнен / не выполнен» и что из неготовности блокирует рейс (первый и
 * следующий маршрут рейса) строит фронт.
 */
@Getter
@Setter
public class TripReadiness extends Ref {
    /** номера вагонов с ожидающими планами, которые надо отметить или отменить до отправления */
    private List<String> pending = List.of();
    /** номера вагонов прицепок и отцепок маршрута рейса, выполненных фактом не позже его отправления */
    private List<String> done = List.of();
    /** сколько вагонов едет в составе маршрута рейса на отправлении (в пути - сейчас) */
    private int riding;
    /** номера едущих вагонов не на станции отправления (в пути - не в этом маршруте рейса) */
    private List<String> away = List.of();
    /** неготовность вагонов рейса: едущих на отправлении (в пути - сейчас) и прицепляемых планом на остановках */
    private List<WagonProblem> problems = List.of();
    /** назначен ЛНП */
    private boolean lnp;
    /** назначен ПЭМ */
    private boolean pem;
    /** в бригаде есть хотя бы один проводник */
    private boolean conductors;
    /** номера вагонов, у которых не выполнена норма проводников (TripNorm) */
    private List<String> normNotOk = List.of();

    /** сколько позиций описей экипировки в недостаче: по последней описи каждого едущего вагона по каждому шаблону */
    private int equipShortage;

    /** номера едущих вагонов, у которых опись экипировки не проводилась ни разу */
    private List<String> equipNoList = List.of();

    /** проверки бригады по пометкам шаблонов (CheckTemplateCode.MEDICAL, BRIEFING): пометка - ФИО членов бригады без
     * чек-листа с этой пометкой по этому рейсу; пометка есть и список пуст - прошли все; бригады нет - пусто */
    private Map<String, List<String>> crewNotChecked = Map.of();

    /** пометки проверок бригады, шаблон которых проверяет рейс целиком (check_object - рейс): по ним в crewNotChecked
     * - все члены бригады без проверки рейса, ФИО не показывают */
    private List<String> crewTripChecks = List.of();

    /** проверки бригады: пометка - время начала последнего чек-листа с этой пометкой по рейсу; чек-листов нет - пометки нет */
    private Map<String, OffsetDateTime> crewCheckedDt = Map.of();

    /** незакрытых заявок на едущие вагоны рейса (WagonRequests) */
    private int requestOpen;

    /** из них критических */
    private int requestCritical;

    /** у маршрута есть норма вагонов (route_wagon_norm): без нормы пункта нормы нет */
    private boolean wagonNorm;
    /** норма вагонов маршрута (route_wagon_norm), которая не выполнена: строки нормы с числом вагонов в составе */
    private List<WagonNormShort> wagonNormShort = List.of();
    /** роли (role_type), отметившие маршрут рейса готовым (trip_route_ready): без отметки ЛНП маршрут рейса не отправляется */
    private List<Long> readyRoles = List.of();

    public TripReadiness() {
    }

    public TripReadiness(long id) {
        super(id);
    }

    /**
     * Строка нормы вагонов маршрута, которая не выполнена.
     *
     * @param wagonType  тип вагона (wagon_type)
     * @param wagonClass класс вагона (константы WagonClass)
     * @param quantity   сколько вагонов требует норма
     * @param actual     сколько таких вагонов едет в составе
     */
    public record WagonNormShort(long wagonType, int wagonClass, int quantity, int actual) {
    }
}
