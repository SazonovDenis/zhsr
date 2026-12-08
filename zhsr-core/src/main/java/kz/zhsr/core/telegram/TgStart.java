package kz.zhsr.core.telegram;

/**
 * Ссылка на бота с параметром запуска: t.me/&lt;бот&gt;?start=&lt;параметр&gt;; бот получает «/start &lt;параметр&gt;».
 * Параметр: токен привязки сотрудника (tg_link_token) или «w» и номер вагона (QR-код вагона для пассажира). Telegram
 * допускает в параметре до 64 символов A-Z, a-z, 0-9, _ и -.
 */
public final class TgStart {

    /** Начало параметра QR-кода вагона: «w304943». */
    public static final String WAGON_PREFIX = "w";

    private TgStart() {
    }

    /** Ссылка на бота bot (имя без @) с параметром запуска. */
    public static String url(String bot, String param) {
        return "https://t.me/" + bot + "?start=" + param;
    }
}
