package kz.zhsr.app.service.telegram;

import kz.zhsr.app.constants.TripReadyRole;
import kz.zhsr.core.constants.RoleType;
import kz.zhsr.core.telegram.TgKind;

import java.util.Map;
import java.util.Set;

/**
 * Кому что отправлять в Telegram: вид рабочего события ({@link TgKind}) - правило получателей. Вида нет в карте -
 * сообщения этого вида не отправляются. Получатель - только сотрудник с действующим чатом (подписан); тот, кто вызвал
 * событие, сообщения о нём не получает.
 */
public final class TgRules {

    /** Кто получает сообщение. */
    public enum Scope {
        /** сотрудник события: исполнитель заявки, автор заявки */
        PERSON,
        /**
         * принимающие работу по заявке и автор заявки: вагон в рейсе - роли ЛНП (начальник поезда рейса) и
         * проводник (проводник, отвечающий за вагон в рейсе), вагон не в рейсе - остальные роли в узле станции вагона
         */
        REQUEST_ACCEPT,
        /**
         * кто назначает исполнителя новой заявки: вагон в рейсе - роль ЛНП (начальник поезда рейса), иначе - остальные
         * роли в узле станции вагона
         */
        REQUEST_NEW,
        /** ЛНП (начальник поезда) рейса, в составе которого вагон события */
        TRIP_CHIEF,
        /**
         * сотрудники ролей события в узле станции события (участок станции, станция без участка - сама станция):
         * роли события, которые есть в {@link Rule#roles}. Станция рейса - станция отправления, станция акта - станция
         * узла акта. Роль ЛНП у рейса - только начальник поезда этого рейса, без узла.
         */
        NODE
    }

    /**
     * Правило получателей.
     *
     * @param scope кто получает
     * @param roles для {@link Scope#NODE}: роли, которые получают сообщение; роль события не из списка - не получает
     */
    public record Rule(Scope scope, Set<Long> roles) {
    }

    /** Правила по виду события. */
    public static final Map<Integer, Rule> RULES = Map.of(
            // новая заявка без исполнителя: вагон в рейсе - ЛНП (начальнику поезда) рейса, иначе - мастеру депо в узле
            // станции вагона
            TgKind.REQUEST_NEW, new Rule(Scope.REQUEST_NEW, Set.of(RoleType.MASTER, RoleType.LNP)),
            // заявка назначена - исполнителю
            TgKind.REQUEST_ASSIGNED, new Rule(Scope.PERSON, Set.of()),
            // исполнителя сняли с заявки - прежнему исполнителю
            TgKind.REQUEST_UNASSIGNED, new Rule(Scope.PERSON, Set.of()),
            // заявка выполнена и ждёт приёмки - тем, кто принимает работу (как RequestRights.canAccept), и автору
            TgKind.REQUEST_DONE, new Rule(Scope.REQUEST_ACCEPT,
                    Set.of(RoleType.LNP, RoleType.CONDUCTOR, RoleType.INSTRUCTOR, RoleType.OPERATOR)),
            // работу вернули на доработку - исполнителю
            TgKind.REQUEST_RETURNED, new Rule(Scope.PERSON, Set.of()),
            // заявку отклонили - автору, с причиной
            TgKind.REQUEST_REJECTED, new Rule(Scope.PERSON, Set.of()),
            // заявка вагона рейса подана, сменились статус или исполнитель - ЛНП рейса
            TgKind.REQUEST_TRIP, new Rule(Scope.TRIP_CHIEF, Set.of(RoleType.LNP)),
            // вагоны ждут приёма по акту - принимающей стороне узла акта: на станцию - приёмщик, в депо или парк
            // отстоя - мастер депо
            TgKind.ACT_PENDING, new Rule(Scope.NODE, Set.of(RoleType.RECEIVER, RoleType.MASTER)),
            // рейс ждёт отметки готовности роли (у планировщика вагонов - формирования) - сотрудникам этой роли в
            // узле станции отправления рейса; ЛНП - начальнику поезда рейса
            TgKind.TRIP_READY_WAIT, new Rule(Scope.NODE, Set.copyOf(TripReadyRole.ORDER))
    );

    private TgRules() {
    }
}
