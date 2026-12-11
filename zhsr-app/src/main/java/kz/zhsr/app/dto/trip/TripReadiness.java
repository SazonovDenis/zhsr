package kz.zhsr.app.dto.trip;

import kz.kis.kisdbtools.ref.Ref;
import kz.zhsr.app.dto.train.WagonProblem;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * Готовность рейса к отправлению (у рейса в статусе «Выполняется» - по текущему состоянию) - псевдо-ссылка по id
 * рейса: данные пунктов готовности заполняет TripReadinessLoader вторым проходом RefResolver. Тексты пунктов и вывод
 * «выполнен / не выполнен» строит фронт.
 */
@Getter
@Setter
public class TripReadiness extends Ref {
    /** поезд назначен */
    private boolean train;
    /** номера вагонов с ожидающими планами, которые надо отметить или отменить до отправления */
    private List<String> pending = List.of();
    /** номера вагонов прицепок и отцепок, выполненных фактом до отправления: вне рейса после планового отправления
     * предыдущего рейса поезда и самого рейса не позже его отправления */
    private List<String> done = List.of();
    /** сколько вагонов едет в поезде на отправлении (в пути - сейчас) */
    private int riding;
    /** номера едущих вагонов не на станции отправления (в пути - не в этом рейсе) */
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

    /** роли (role_type), отметившие рейс готовым (trip_ready): без отметки ЛНП рейс не отправляется */
    private List<Long> readyRoles = List.of();

    public TripReadiness() {
    }

    public TripReadiness(long id) {
        super(id);
    }
}
