package kz.zhsr.core.telegram;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ссылка на бота с параметром запуска: t.me/&lt;бот&gt;?start=&lt;параметр&gt;; бот получает «/start &lt;параметр&gt;».
 * Параметр: токен привязки сотрудника (tg_link_token, 32 символа), «w» и номер вагона (QR-код вагона для пассажира) или
 * «t» и id маршрута рейса (кнопка на табло для пассажира). Telegram допускает в параметре до 64 символов A-Z, a-z, 0-9, _ и -.
 */
public final class TgStart {

    /** Начало параметра QR-кода вагона: «w304943». */
    public static final String WAGON_PREFIX = "w";

    /** Начало параметра маршрута рейса с табло: «t1234». */
    public static final String TRIP_PREFIX = "t";

    /** Параметр вагона: «w» и цифры; токен привязки (32 символа) под него не подходит. */
    private static final Pattern WAGON = Pattern.compile(WAGON_PREFIX + "(\\d{1,15})");

    /** Параметр маршрута рейса: «t» и цифры. */
    private static final Pattern TRIP = Pattern.compile(TRIP_PREFIX + "(\\d{1,18})");

    private TgStart() {
    }

    /** Номер вагона из параметра; не параметр вагона - null. */
    public static String wagonNumber(String param) {
        Matcher m = WAGON.matcher(param);
        return m.matches() ? m.group(1) : null;
    }

    /** Id маршрута рейса из параметра; не параметр маршрута рейса - null. */
    public static Long tripId(String param) {
        Matcher m = TRIP.matcher(param);
        return m.matches() ? Long.valueOf(m.group(1)) : null;
    }

    /** Ссылка на бота bot (имя без @) с параметром запуска. */
    public static String url(String bot, String param) {
        return "https://t.me/" + bot + "?start=" + param;
    }
}
