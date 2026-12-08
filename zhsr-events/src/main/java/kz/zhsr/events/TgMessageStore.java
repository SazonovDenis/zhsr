package kz.zhsr.events;

import kz.kis.kisdbtools.repository.Db;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;

/**
 * Итог попытки отправки сообщения (tg_message) - каждый в своей транзакции: запрос в Telegram идёт вне транзакции,
 * а итог одного сообщения не откатывается ошибкой другого.
 */
@Component
public class TgMessageStore {

    private final Db db;

    public TgMessageStore(Db db) {
        this.db = db;
    }

    /** Отправлено. */
    @Transactional
    public void sent(long id) throws Exception {
        db.updateRec("tg_message", Map.of("id", id, "sent_dt", OffsetDateTime.now()));
    }

    /** Повторить не раньше next; попытка не считается (лимит Telegram). */
    @Transactional
    public void postpone(long id, OffsetDateTime next, String error) throws Exception {
        db.updateRec("tg_message", Map.of("id", id, "next_try_dt", next, "error", error));
    }

    /**
     * Неудачная попытка: повтор через pause; pause = null - попытки прекращаются.
     *
     * @param attempts неудачных попыток до этой
     */
    @Transactional
    public void failedAttempt(long id, int attempts, OffsetDateTime next, String error) throws Exception {
        Map<String, Object> values = new HashMap<>();
        values.put("id", id);
        values.put("attempt_count", attempts + 1);
        values.put("error", error);
        if (next == null) {
            values.put("failed_dt", OffsetDateTime.now());
        } else {
            values.put("next_try_dt", next);
        }
        db.updateRec("tg_message", values);
    }

    /** Прекратить попытки: повтор не поможет. */
    @Transactional
    public void fail(long id, String error) throws Exception {
        db.updateRec("tg_message", Map.of("id", id, "failed_dt", OffsetDateTime.now(), "error", error));
    }

    /** Бот заблокирован: чат отключается, все неотправленные сообщения в него прекращаются. */
    @Transactional
    public void disableChat(long chat, String error) throws Exception {
        db.updateRec("tg_chat", Map.of("id", chat, "disabled", true));
        Map<String, Object> pending = new HashMap<>();
        pending.put("tg_chat", chat);
        pending.put("sent_dt", null);
        pending.put("failed_dt", null);
        db.updateRec("tg_message", Map.of("failed_dt", OffsetDateTime.now(), "error", error), pending);
    }
}
