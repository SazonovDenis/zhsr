package kz.zhsr.core.telegram;

import com.fasterxml.jackson.databind.ObjectMapper;
import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.repository.Db;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Очередь сообщений в Telegram (tg_message): сообщения ставят zhsr-app (рабочие события) и zhsr-events (ответы бота,
 * пассажирам), отправляет zhsr-events. Запись в очередь идёт в транзакции вызывающего: откат события откатывает и
 * сообщение; вызов вне транзакции открывает свою. Одно событие попадает в чат не больше одного раза: ключ события
 * dedup_key уникален в чате.
 */
@Component
public class TgQueue {

    /** Фото в одном сообщении: альбом Telegram - не больше 10. */
    public static final int MAX_PHOTOS = 10;

    private static final ObjectMapper JSON = new ObjectMapper();

    private final Db db;

    public TgQueue(Db db) {
        this.db = db;
    }

    /**
     * Сообщение в чат.
     *
     * @param tgChat   tg_chat.id
     * @param kind     вид сообщения ({@link TgKind})
     * @param dedupKey ключ события без получателя
     * @param text     готовый текст, разметка HTML
     */
    @Transactional
    public void toChat(long tgChat, int kind, String dedupKey, String text) throws Exception {
        toChat(tgChat, kind, dedupKey, text, List.of());
    }

    /**
     * Сообщение в чат с фото: фото - альбомом, текст - подписью.
     *
     * @param photos ключи файлов в хранилище файлов по порядку, не больше {@link #MAX_PHOTOS} - лишние отбрасываются;
     *               пусто - без фото
     */
    @Transactional
    public void toChat(long tgChat, int kind, String dedupKey, String text, List<String> photos) throws Exception {
        Map<String, Object> params = new HashMap<>();
        params.put("tgChat", tgChat);
        params.put("kind", kind);
        params.put("text", text);
        params.put("dedupKey", dedupKey);
        params.put("photos", photos.isEmpty() ? null
                : JSON.writeValueAsString(photos.subList(0, Math.min(photos.size(), MAX_PHOTOS))));
        db.execSql(TgSql.insertMessage(), params);
    }

    /**
     * Сообщение сотрудникам: в действующий чат каждого, на языке сотрудника. Сотрудник без чата или отписавшийся
     * сообщения не получает.
     *
     * @param usrs     сотрудники (usr.id)
     * @param kind     вид сообщения ({@link TgKind})
     * @param dedupKey ключ события без получателя
     * @param text     текст на языке ({@link TgLang})
     */
    @Transactional
    public void toUsrs(Collection<Long> usrs, int kind, String dedupKey, Function<String, String> text)
            throws Exception {
        toUsrs(usrs, kind, dedupKey, text, List.of());
    }

    /**
     * Сообщение сотрудникам с фото ({@link #toChat(long, int, String, String, List)}).
     */
    @Transactional
    public void toUsrs(Collection<Long> usrs, int kind, String dedupKey, Function<String, String> text,
                       List<String> photos) throws Exception {
        if (usrs.isEmpty()) {
            return;
        }
        List<DbRec> chats = db.loadSql(TgSql.usrChats(), Map.of("usrs", List.copyOf(usrs), "ru", TgLang.RU));
        for (DbRec chat : chats) {
            toChat(chat.getLong("id"), kind, dedupKey, text.apply(chat.getString("lang")), photos);
        }
    }
}
