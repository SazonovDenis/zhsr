package kz.zhsr.events;

/**
 * Отказ Telegram Bot API.
 */
public class TgApiException extends Exception {

    /** Код ошибки Telegram (error_code, как код HTTP): 400 - неверный запрос, 403 - бот заблокирован, 429 - лимит. */
    private final int code;

    /** Через сколько секунд повторить (parameters.retry_after, у 429); 0 - не задано. */
    private final int retryAfter;

    public TgApiException(int code, String description, int retryAfter) {
        super(code + ": " + description);
        this.code = code;
        this.retryAfter = retryAfter;
    }

    public int getCode() {
        return code;
    }

    public int getRetryAfter() {
        return retryAfter;
    }
}
