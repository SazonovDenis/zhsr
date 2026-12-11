package kz.zhsr.app.dto.admin;

import lombok.Getter;
import lombok.Setter;

import java.util.List;

/**
 * Сотрудник в администрировании: строка списка и карточка.
 */
@Getter
@Setter
public class AdminUserRow {
    private long id;
    /** логин; null - войти в Систему нельзя */
    private String login;
    private String fullName;
    private String phone;
    /** организация сотрудника */
    private Long organization;
    /** роли сотрудника, id role_type по возрастанию; пусто - ролей нет */
    private List<Long> roles = List.of();
    /** депо текущей принадлежности (usr_relation); null - принадлежность участком или её нет */
    private Long depot;
    /** филиал текущей принадлежности (usr_relation); null - принадлежность другая или её нет */
    private Long branch;
    /** участок текущей принадлежности (usr_relation); null - принадлежность другая или её нет */
    private Long section;
    /** станция текущей принадлежности (usr_relation); null - принадлежность другая или её нет */
    private Long station;
    /** парк отстоя текущей принадлежности (usr_relation); null - принадлежность другая или её нет */
    private Long yard;
    /** текущая категория проводника (usr_category, слой CategoryKind.CONDUCTOR); null - категории нет - вычисляемое */
    private Long conductorCategory;
    /** текущая категория ЛНП (usr_category, слой CategoryKind.LNP); null - категории нет - вычисляемое */
    private Long lnpCategory;
    private boolean disabled;
    private boolean changePassword;
}
