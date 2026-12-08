package kz.zhsr.core.telegram;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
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

    private static String request(String lang, Request r, String ru, String kk, String en) {
        String number = "<b>" + esc(r.number()) + "</b>";
        if (r.url() != null && !r.url().isEmpty()) {
            number = "<a href=\"" + esc(r.url()) + "\">" + number + "</a>";
        }
        StringBuilder res = new StringBuilder(pick(lang, ru, kk, en).formatted(number, esc(r.wagon())));
        if (r.fault() != null && !r.fault().isBlank()) {
            res.append("\n<b>").append(esc(r.fault())).append("</b>");
        }
        String description = r.description() == null ? "" : r.description().strip();
        if (!description.isEmpty()) {
            if (description.length() > REQUEST_DESCRIPTION_MAX) {
                description = description.substring(0, REQUEST_DESCRIPTION_MAX - 1).stripTrailing() + "…";
            }
            res.append("\n").append(esc(description));
        }
        return res.toString();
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

    /** Пассажиру: поезд отправился. */
    public static String tripDeparted(String lang, String train, String route, OffsetDateTime departed,
                                      String wagon) {
        return pick(lang,
                "Поезд <b>%s</b> %s отправился в %s. Ваш вагон %s. Счастливого пути!",
                "<b>%s</b> пойызы %s жолға шықты, уақыты %s. Сіздің вагоныңыз %s. Сапарыңыз сәтті болсын!",
                "Train <b>%s</b> %s departed at %s. Your wagon is %s. Have a good trip!")
                .formatted(esc(train), esc(route), time(departed), esc(wagon));
    }

    /** Пассажиру: он подписан на рейс вагона. */
    public static String passengerSubscribed(String lang, String train, String route, OffsetDateTime departure,
                                             String wagon) {
        return pick(lang,
                "Вы подписаны на рейс поезда <b>%s</b> %s, отправление %s, вагон %s. Сообщим, когда поезд отправится.",
                "Сіз <b>%s</b> пойызының рейсіне жазылдыңыз: %s, жөнелту %s, вагон %s. Пойыз жолға шыққанда хабарлаймыз.",
                "You are subscribed to train <b>%s</b> %s, departure %s, wagon %s. We will let you know when the train departs.")
                .formatted(esc(train), esc(route), time(departure), esc(wagon));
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
