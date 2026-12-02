package kz.zhsr.app.dto.wagon;

import kz.zhsr.app.dto.ref.TripRef;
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
    /** депо принадлежности (usr_relation); null - принадлежность участком или её нет - вычисляемое */
    private Long depot;
    /** станция депо принадлежности; null - депо нет - вычисляемое */
    private Long station;
    /** участок принадлежности: явный или участок станции депо; null - участка нет - вычисляемое */
    private Long section;
    /** станция текущего расположения (usr_location); null - в рейсе или расположения нет - вычисляемое */
    private Long locationStation;
    /** рейс текущего расположения (usr_location); null - не в рейсе - вычисляемое */
    private TripRef trip;
    /** станция узла акта, на которую рейс сотрудника придёт по расписанию; null - не в рейсе или рейс не заходит - вычисляемое */
    private Long arrivalStation;
    /** когда рейс сотрудника придёт на станцию arrivalStation по расписанию - вычисляемое */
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
