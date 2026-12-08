package kz.zhsr.app.service.check;

import kz.zhsr.app.auth.CurrentUser;
import kz.zhsr.app.constants.CheckObject;
import kz.zhsr.app.constants.CheckTemplateCode;
import kz.zhsr.app.service.ApiException;
import kz.zhsr.core.constants.RoleType;

import java.util.List;
import java.util.Map;

/**
 * Права на чек-листы (tz.actors.md): кто проводит проверку по объекту проверки, кто составляет опись экипировки (шаблон
 * с пометкой {@link CheckTemplateCode#EQUIPMENT}). Все проверки видят все. Администратор может всё. Правится здесь; фронт держит ту же матрицу
 * (zhsr-web shared/checks/rights.ts).
 */
public final class CheckRights {

    /**
     * Объект проверки (константы CheckObject) - роли, которые проводят проверку (Ф-ЧЕК-03).
     */
    public static final Map<Integer, List<Long>> CHECK_BY_OBJECT = Map.of(
            CheckObject.WAGON, List.of(RoleType.CONDUCTOR, RoleType.LNP, RoleType.PEM, RoleType.MASTER,
                    RoleType.RECEIVER, RoleType.INSTRUCTOR),
            CheckObject.USR, List.of(RoleType.MEDIC, RoleType.INSTRUCTOR),
            CheckObject.TRIP, List.of(RoleType.LNP, RoleType.INSTRUCTOR)
    );

    /**
     * Роли, которые составляют опись экипировки (Ф-ЭКП-02).
     */
    public static final List<Long> EQUIP = List.of(RoleType.EQUIPPER, RoleType.CONDUCTOR, RoleType.LNP,
            RoleType.MASTER, RoleType.RECEIVER, RoleType.INSTRUCTOR);

    private CheckRights() {
    }

    /**
     * Проводит ли сотрудник проверку по шаблону: опись экипировки (шаблон с пометкой {@link CheckTemplateCode#EQUIPMENT}) -
     * роли {@link #EQUIP}, остальные - роли объекта проверки.
     *
     * @param code        пометка шаблона; null - без пометки
     * @param checkObject объект проверки шаблона (константы CheckObject)
     * @throws ApiException 403 - сотрудник не проводит такую проверку
     */
    public static void checkCheck(CurrentUser user, String code, int checkObject) {
        if (CheckTemplateCode.has(code, CheckTemplateCode.EQUIPMENT)) {
            if (!hasAny(user, EQUIP)) {
                throw ApiException.forbidden("Вы не составляете опись экипировки");
            }
        } else if (!hasAny(user, CHECK_BY_OBJECT.getOrDefault(checkObject, List.of()))) {
            throw ApiException.forbidden("Вы не проводите проверку по этому чек-листу");
        }
    }

    private static boolean hasAny(CurrentUser user, List<Long> roles) {
        return user.hasRole(RoleType.ADMIN) || roles.stream().anyMatch(user::hasRole);
    }

}
