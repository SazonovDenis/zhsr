package kz.zhsr.app.constants;

import kz.zhsr.core.constants.RoleType;

import java.util.List;

/**
 * Роли, которые отмечают готовность рейса (trip_ready), в рекомендуемом порядке отметок. Порядок не запрещает
 * отмечать раньше очереди: он определяет, у какой роли рейс ждёт отметки (счётчик пункта меню «Рейсы»).
 */
public final class TripReadyRole {

    /** Планировщик вагонов, мастер экипировки, приёмщик, инструктор, медик, ЛНП - по порядку отметок. */
    public static final List<Long> ORDER = List.of(RoleType.WAGON_PLANNER, RoleType.EQUIPPER, RoleType.RECEIVER,
            RoleType.INSTRUCTOR, RoleType.MEDIC, RoleType.LNP);

    private TripReadyRole() {
    }
}
