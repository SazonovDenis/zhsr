package kz.zhsr.core.telegram;

import kz.zhsr.core.constants.RequestStatus;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Тексты сообщений в Telegram на языках {@link TgLang}: разметка HTML (parse_mode HTML). Значения из БД (номера,
 * названия) экранируются здесь. Время - в часовом поясе сервера, «дд.мм чч:мм».
 */
public final class TgText {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd.MM HH:mm");

    /** Описание заявки в сообщении - не длиннее, символов: подпись к фото в Telegram - до 1024 символов. */
    public static final int REQUEST_DESCRIPTION_MAX = 700;

    private TgText() {
    }

    /**
     * Сообщение о заявке: первая строка - событие, номер заявки - ссылка на заявку; затем вид неисправности жирным и
     * описание заявки.
     */
    public record Request(String number, String wagon, String url, String fault, String description) {
    }

    /** Ответственным за назначение: новая заявка ждёт назначения исполнителя. */
    public static String requestNew(String lang, Request r) {
        return request(lang, r,
                "Новая заявка %s, вагон %s, ждёт назначения исполнителя.",
                "Жаңа %s өтінімі, вагон %s, орындаушы тағайындауды күтуде.",
                "New request %s, wagon %s, awaits an executor.");
    }

    /** Исполнителю: работу по заявке вернули на доработку. */
    public static String requestReturned(String lang, Request r) {
        return request(lang, r,
                "Заявка %s (вагон %s) возвращена на доработку.",
                "%s өтінімі (вагон %s) пысықтауға қайтарылды.",
                "Request %s (wagon %s) has been returned for rework.");
    }

    /** Исполнителю: ему назначена заявка. */
    public static String requestAssigned(String lang, Request r) {
        return request(lang, r,
                "Вам назначена заявка %s, вагон %s.",
                "Сізге %s өтінімі тағайындалды, вагон %s.",
                "Request %s has been assigned to you, wagon %s.");
    }

    /** Прежнему исполнителю: его сняли с заявки. */
    public static String requestUnassigned(String lang, Request r) {
        return request(lang, r,
                "Вы сняты с заявки %s, вагон %s.",
                "Сіз %s өтінімінен алындыңыз, вагон %s.",
                "You have been removed from request %s, wagon %s.");
    }

    /** Принимающим работу и автору: заявка выполнена и ждёт приёмки. */
    public static String requestDone(String lang, Request r) {
        return request(lang, r,
                "Заявка %s (вагон %s) выполнена и ждёт приёмки.",
                "%s өтінімі (вагон %s) орындалды және қабылдауды күтуде.",
                "Request %s (wagon %s) is done and awaits acceptance.");
    }

    /** Автору: заявку отклонили; причина - комментарий отклонившего. */
    public static String requestRejected(String lang, Request r, String reason) {
        String res = request(lang, r,
                "Заявка %s (вагон %s) отклонена.",
                "%s өтінімі (вагон %s) қабылданбады.",
                "Request %s (wagon %s) has been rejected.");
        if (reason == null || reason.isBlank()) {
            return res;
        }
        return res + "\n" + pick(lang, "Причина", "Себебі", "Reason") + ": " + esc(cut(reason.strip()));
    }

    /**
     * ЛНП: событие по заявке вагона его рейса - части события через запятую: «подана», «статус «В работе»»,
     * «исполнитель - ФИО», «исполнитель снят».
     *
     * @param created      заявка подана
     * @param status       новый статус (RequestStatus); null - статус не менялся
     * @param executor     сменился исполнитель
     * @param executorName новый исполнитель; null - исполнителя сняли
     */
    public static String requestTrip(String lang, Request r, boolean created, Long status, boolean executor,
                                     String executorName) {
        List<String> parts = new ArrayList<>();
        if (created) {
            parts.add(pick(lang, "подана", "берілді", "submitted"));
        }
        if (status != null && !created) {
            parts.add(pick(lang, "статус «%s»", "мәртебесі «%s»", "status “%s”").formatted(statusName(lang, status)));
        }
        if (executor) {
            parts.add(executorName == null
                    ? pick(lang, "исполнитель снят", "орындаушы алынды", "executor removed")
                    : pick(lang, "исполнитель — %s", "орындаушы — %s", "executor — %s").formatted(esc(executorName)));
        }
        String head = pick(lang, "Заявка %s, вагон %s: ", "%s өтінімі, вагон %s: ", "Request %s, wagon %s: ")
                .formatted(requestNumber(r), esc(r.wagon()));
        return head + String.join(", ", parts) + "." + requestBody(r);
    }

    /** Название статуса заявки на языке. */
    private static String statusName(String lang, long status) {
        if (status == RequestStatus.NEW) {
            return pick(lang, "Новая", "Жаңа", "New");
        } else if (status == RequestStatus.ASSIGNED) {
            return pick(lang, "Назначена", "Тағайындалды", "Assigned");
        } else if (status == RequestStatus.IN_PROGRESS) {
            return pick(lang, "В работе", "Жұмыста", "In progress");
        } else if (status == RequestStatus.DONE) {
            return pick(lang, "Выполнена", "Орындалды", "Done");
        } else if (status == RequestStatus.CLOSED) {
            return pick(lang, "Закрыта", "Жабылды", "Closed");
        } else if (status == RequestStatus.REJECTED) {
            return pick(lang, "Отклонена", "Қабылданбады", "Rejected");
        } else if (status == RequestStatus.DEFERRED) {
            return pick(lang, "Отложена", "Кейінге қалдырылды", "Deferred");
        } else if (status == RequestStatus.CANCELLED) {
            return pick(lang, "Отменена", "Болдырылмады", "Cancelled");
        }
        return String.valueOf(status);
    }

    private static String request(String lang, Request r, String ru, String kk, String en) {
        return pick(lang, ru, kk, en).formatted(requestNumber(r), esc(r.wagon())) + requestBody(r);
    }

    /** Номер заявки жирным; есть адрес - ссылкой на заявку. */
    private static String requestNumber(Request r) {
        String number = "<b>" + esc(r.number()) + "</b>";
        if (r.url() != null && !r.url().isEmpty()) {
            number = "<a href=\"" + esc(r.url()) + "\">" + number + "</a>";
        }
        return number;
    }

    /** Вид неисправности жирным и описание - строками после первой. */
    private static String requestBody(Request r) {
        StringBuilder res = new StringBuilder();
        if (r.fault() != null && !r.fault().isBlank()) {
            res.append("\n<b>").append(esc(r.fault())).append("</b>");
        }
        String description = r.description() == null ? "" : r.description().strip();
        if (!description.isEmpty()) {
            res.append("\n").append(esc(cut(description)));
        }
        return res.toString();
    }

    /** Текст не длиннее {@link #REQUEST_DESCRIPTION_MAX}: длиннее - обрезан, в конце «…». */
    private static String cut(String text) {
        return text.length() > REQUEST_DESCRIPTION_MAX
                ? text.substring(0, REQUEST_DESCRIPTION_MAX - 1).stripTrailing() + "…"
                : text;
    }

    /** Принимающей стороне: вагоны ждут приёма по акту. */
    public static String actPending(String lang, String number, List<String> wagons, String url) {
        return pick(lang,
                "Вагоны ждут приёма по акту <b>%s</b>: %s.",
                "Вагондар <b>%s</b> актісі бойынша қабылдауды күтуде: %s.",
                "Wagons await acceptance under act <b>%s</b>: %s.")
                .formatted(esc(number), esc(String.join(", ", wagons))) + link(lang, url);
    }

    /**
     * Сотруднику роли: рейс ждёт его отметки готовности.
     *
     * @param forming рейс ждёт формирования - отметки планировщика вагонов
     */
    public static String tripReadyWait(String lang, String train, String route, OffsetDateTime departure,
                                       boolean forming, String url) {
        String text = forming
                ? pick(lang,
                "Рейс <b>%s</b> %s, отправление %s, ждёт формирования.",
                "<b>%s</b> рейсі %s, жөнелту %s, құрастыруды күтуде.",
                "Trip <b>%s</b> %s, departure %s, awaits forming.")
                : pick(lang,
                "Рейс <b>%s</b> %s, отправление %s, ждёт вашей отметки готовности.",
                "<b>%s</b> рейсі %s, жөнелту %s, сіздің дайындық белгіңізді күтуде.",
                "Trip <b>%s</b> %s, departure %s, awaits your readiness mark.");
        return text.formatted(esc(train), esc(route), time(departure)) + link(lang, url);
    }

    /** Пассажиру: поезд отправился. Вагон неизвестен (подписка с табло) - без вагона. */
    public static String tripDeparted(String lang, String train, String route, OffsetDateTime departed,
                                      String wagon) {
        String head = pick(lang,
                "Поезд <b>%s</b> %s отправился в %s.",
                "<b>%s</b> пойызы %s жолға шықты, уақыты %s.",
                "Train <b>%s</b> %s departed at %s.")
                .formatted(esc(train), esc(route), time(departed));
        String wagonText = wagon == null ? "" : " " + pick(lang,
                "Ваш вагон %s.",
                "Сіздің вагоныңыз %s.",
                "Your wagon is %s.").formatted(esc(wagon));
        return head + wagonText + " " + pick(lang, "Счастливого пути!", "Сапарыңыз сәтті болсын!", "Have a good trip!");
    }

    /** Пассажиру: он подписан на рейс. Вагон неизвестен (подписка с табло) - без вагона. */
    public static String passengerSubscribed(String lang, String train, String route, OffsetDateTime departure,
                                             String wagon) {
        String head = wagon == null
                ? pick(lang,
                "Вы подписаны на рейс поезда <b>%s</b> %s, отправление %s.",
                "Сіз <b>%s</b> пойызының рейсіне жазылдыңыз: %s, жөнелту %s.",
                "You are subscribed to train <b>%s</b> %s, departure %s.")
                .formatted(esc(train), esc(route), time(departure))
                : pick(lang,
                "Вы подписаны на рейс поезда <b>%s</b> %s, отправление %s, вагон %s.",
                "Сіз <b>%s</b> пойызының рейсіне жазылдыңыз: %s, жөнелту %s, вагон %s.",
                "You are subscribed to train <b>%s</b> %s, departure %s, wagon %s.")
                .formatted(esc(train), esc(route), time(departure), esc(wagon));
        return head + " " + pick(lang,
                "Сообщим, когда поезд отправится.",
                "Пойыз жолға шыққанда хабарлаймыз.",
                "We will let you know when the train departs.");
    }

    /** Пассажиру: поезд уже отправился - подписка не нужна. */
    public static String passengerAlreadyDeparted(String lang, String train, String route, OffsetDateTime departed) {
        return pick(lang,
                "Поезд <b>%s</b> %s уже отправился в %s.",
                "<b>%s</b> пойызы %s жолға шығып кетті, уақыты %s.",
                "Train <b>%s</b> %s has already departed at %s.")
                .formatted(esc(train), esc(route), time(departed));
    }

    /** Пассажиру: рейс отменён - подписка не нужна. */
    public static String passengerTripCancelled(String lang, String train, String route) {
        return pick(lang,
                "Рейс поезда <b>%s</b> %s отменён.",
                "<b>%s</b> пойызының рейсі %s тоқтатылды.",
                "Train <b>%s</b> %s has been cancelled.")
                .formatted(esc(train), esc(route));
    }

    /** Пассажиру: рейса по ссылке нет. */
    public static String passengerTripNotFound(String lang) {
        return pick(lang,
                "Рейс не найден.",
                "Рейс табылмады.",
                "Trip not found.");
    }

    /** Пассажиру: у вагона нет идущего или ближайшего рейса. */
    public static String passengerNoTrip(String lang, String wagon) {
        return pick(lang,
                "У вагона %s нет ближайшего рейса.",
                "%s вагонының жақын рейсі жоқ.",
                "Wagon %s has no upcoming trip.")
                .formatted(esc(wagon));
    }

    /** Сотруднику: чат привязан к нему, рабочие уведомления придут сюда. */
    public static String linked(String lang, String name) {
        return pick(lang,
                "%s, вы подписаны на рабочие уведомления.",
                "%s, сіз жұмыс хабарламаларына жазылдыңыз.",
                "%s, you are subscribed to work notifications.")
                .formatted(esc(name));
    }

    /** Сотруднику: он отписался, рабочие уведомления сюда больше не придут. */
    public static String unsubscribed(String lang) {
        return pick(lang,
                "Вы отписались от уведомлений. Больше сообщения приходить не будут.",
                "Сіз хабарламалардан бас тарттыңыз. Енді хабарламалар келмейді.",
                "You have unsubscribed from notifications. No more messages will be sent.");
    }

    /** Ссылка подписки недействительна или устарела. */
    public static String badLink(String lang) {
        return pick(lang,
                "Ссылка недействительна или устарела. Получите новую в профиле приложения.",
                "Сілтеме жарамсыз немесе ескірген. Қосымшаның профилінен жаңасын алыңыз.",
                "The link is invalid or expired. Get a new one in the app profile.");
    }

    /** Ответ на /start без параметра и на любое другое сообщение. */
    public static String hello(String lang) {
        return pick(lang,
                "Здравствуйте! Чтобы получать уведомления о рейсе, отсканируйте QR-код в вагоне. Сотрудники подписываются в профиле приложения.",
                "Сәлеметсіз бе! Рейс туралы хабарлама алу үшін вагондағы QR-кодты сканерлеңіз. Қызметкерлер қосымшаның профилінде жазылады.",
                "Hello! To get trip notifications, scan the QR code in the wagon. Staff subscribe in the app profile.");
    }

    /** Экранирование значения для разметки HTML Telegram. */
    public static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String link(String lang, String url) {
        if (url == null || url.isEmpty()) {
            return "";
        }
        return "\n<a href=\"" + esc(url) + "\">" + pick(lang, "Открыть", "Ашу", "Open") + "</a>";
    }

    private static String time(OffsetDateTime time) {
        return time == null ? "" : time.atZoneSameInstant(ZoneId.systemDefault()).format(TIME);
    }

    private static String pick(String lang, String ru, String kk, String en) {
        return switch (TgLang.of(lang)) {
            case TgLang.KK -> kk;
            case TgLang.EN -> en;
            default -> ru;
        };
    }
}
