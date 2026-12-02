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
    private String login;
    private String fullName;
    private String phone;
    /** роли сотрудника, id role_type по возрастанию; пусто - ролей нет */
    private List<Long> roles = List.of();
    /** депо текущей принадлежности (usr_relation); null - принадлежность участком или её нет */
    private Long depot;
    /** участок текущей принадлежности (usr_relation); null - принадлежность депо или её нет */
    private Long section;
    /** текущая категория (usr_category); null - категории нет */
    private Long categoryType;
    private boolean disabled;
    private boolean changePassword;
}
