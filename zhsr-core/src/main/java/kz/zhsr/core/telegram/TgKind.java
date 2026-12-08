package kz.zhsr.core.telegram;

/**
 * Вид сообщения в Telegram: значения tg_message.kind.
 */
public final class TgKind {

    /** Заявка назначена: сообщение исполнителю. */
    public static final int REQUEST_ASSIGNED = 1;

    /** Заявка выполнена: сообщение тем, кто принимает работу, и автору заявки. */
    public static final int REQUEST_DONE = 2;

    /** Вагоны ждут приёма по акту: сообщение принимающей стороне. */
    public static final int ACT_PENDING = 3;

    /** Рейс ждёт отметки готовности роли: сообщение сотрудникам этой роли. */
    public static final int TRIP_READY_WAIT = 4;

    /** Рейс отправился: сообщение пассажиру, подписанному на рейс. */
    public static final int TRIP_DEPARTED = 5;

    /** Ответ бота на команду пользователя (/start). */
    public static final int BOT_REPLY = 6;

    /** Сотрудник отписался от уведомлений: последнее сообщение в чат. */
    public static final int UNSUBSCRIBED = 7;

    /** Новая заявка без исполнителя: сообщение мастеру депо, по вагону в рейсе - ЛНП рейса. */
    public static final int REQUEST_NEW = 8;

    /** Работу по заявке вернули на доработку: сообщение исполнителю. */
    public static final int REQUEST_RETURNED = 9;

    /** Исполнителя сняли с заявки (сняли или назначили другого): сообщение прежнему исполнителю, без фото. */
    public static final int REQUEST_UNASSIGNED = 10;

    /** Заявку отклонили: сообщение автору заявки, с причиной. */
    public static final int REQUEST_REJECTED = 11;

    /** Событие по заявке вагона рейса (подана, сменились статус или исполнитель): сообщение ЛНП рейса. */
    public static final int REQUEST_TRIP = 12;

    private TgKind() {
    }
}
