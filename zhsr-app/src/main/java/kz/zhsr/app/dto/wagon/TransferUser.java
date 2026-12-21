package kz.zhsr.app.dto.wagon;

import kz.zhsr.app.dto.ref.TripRouteRef;
import kz.zhsr.app.dto.ref.UserRef;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Сотрудник в выборе участников акта (кто сдал, кто принял, ответственные): он сам, его принадлежность и где он
 * сейчас.
 */
@Getter
@Setter
public class TransferUser extends UserRef {
    /** полное ФИО (usr.full_name): по нему ищут в списке, имя в name - фамилия и инициалы - вычисляемое */
    private String fullName;
    /** роли сотрудника (role_type) по возрастанию; пусто - ролей нет - вычисляемое */
    private List<Long> roles = List.of();
    /** депо принадлежности (usr_relation); null - принадлежность не депо или её нет - вычисляемое */
    /** организация сотрудника (usr.organization) - вычисляемое */
    private Long organization;
    /** филиал принадлежности; null - принадлежность не филиал или её нет */
    private Long branch;
    private Long depot;
    /** парк отстоя принадлежности; null - принадлежность не парк или её нет - вычисляемое */
    private Long yard;
    /** станция принадлежности; null - принадлежность не станция или её нет - вычисляемое */
    private Long station;
    /** участок принадлежности: явный или участок станции, депо или парка отстоя; null - участка нет - вычисляемое */
    private Long section;
    /** станция текущего расположения (usr_location); null - расположение не станция или его нет - вычисляемое */
    private Long locationStation;
    /** депо текущего расположения (usr_location); null - расположение не депо или его нет - вычисляемое */
    private Long locationDepot;
    /** парк отстоя текущего расположения (usr_location); null - расположение не парк или его нет - вычисляемое */
    private Long locationYard;
    /** маршрут рейса текущего расположения (usr_location); null - не в рейсе - вычисляемое */
    private TripRouteRef tripRoute;
    /**
     * станция узла акта, на которую маршрут рейса сотрудника придёт по расписанию; null - не в рейсе или маршрут рейса
     * не заходит - вычисляемое
     */
    private Long arrivalStation;
    /** когда маршрут рейса сотрудника придёт на станцию arrivalStation по расписанию - вычисляемое */
    private OffsetDateTime arrivalDt;
    /** рекомендован: сотрудник узла акта с нужной ролью - вычисляемое */
    private boolean recommended;
    /** сотрудник сейчас не в узле акта: в другом участке или в рейсе - вычисляемое */
    private boolean outside;

    public TransferUser() {
    }

    public TransferUser(long id) {
        super(id);
    }
}
