package kz.zhsr.app.dto.admin;

import java.util.List;

/**
 * Сотрудник из формы администрирования: новый или изменённый.
 *
 * @param login    логин
 * @param fullName ФИО полностью
 * @param phone    телефон +7XXXXXXXXXX; пусто - нет
 * @param organization организация сотрудника; обязательна
 * @param roles    роли - id role_type; пусто - ролей нет
 * @param depot    принадлежность: депо; null - нет. Ровно одно из depot, branch и section или все пусты. Другая
 *                 принадлежность закрывает период прежней и открывает новый с текущего момента
 * @param branch   принадлежность: филиал; null - нет
 * @param section  принадлежность: участок; null - нет
 * @param conductorCategory категория проводника (category_type со слоем CategoryKind.CONDUCTOR); null - нет. Меняется так же,
 *                 как принадлежность
 * @param lnpCategory категория ЛНП (category_type со слоем CategoryKind.LNP); null - нет. Меняется так же
 * @param disabled учётная запись отключена
 * @param password новый пароль: у нового сотрудника обязателен, у существующего пусто - пароль не меняется. Заданный
 *                 пароль сотрудник должен сменить при входе
 */
public record AdminUserDraft(String login, String fullName, String phone, Long organization, List<Long> roles, Long depot, Long branch, Long section,
                             Long station, Long yard,
                             Long conductorCategory, Long lnpCategory, boolean disabled, String password) {
    public AdminUserDraft {
        roles = roles == null ? List.of() : List.copyOf(roles);
    }
}
