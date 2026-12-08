package kz.zhsr.events;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.minio.errors.ErrorResponseException;
import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.core.storage.FileStorage;
import kz.zhsr.core.storage.Photos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Отправка очереди сообщений (tg_message) в Telegram: раз в {@link #PERIOD_MS} мс - сообщения, которым пора, по
 * времени попытки. Итог каждой попытки - в записи сообщения:
 * <ul>
 *     <li>отправлено - sent_dt;</li>
 *     <li>403 (пользователь заблокировал бота) - чат отключается, неотправленные сообщения в него прекращаются;</li>
 *     <li>429 (лимит Telegram) - повтор через retry_after, попытка не считается;</li>
 *     <li>400 (неверный запрос: чат не найден, ошибка разметки) - попытки прекращаются: повтор не поможет;</li>
 *     <li>другое (нет связи, ошибка Telegram) - повтор через {@link #RETRY}; после последней - попытки прекращаются.</li>
 * </ul>
 * Сообщение старше {@link #LIFETIME} не отправляется: событие устарело. Между отправками - пауза: лимит Telegram -
 * около 30 сообщений в секунду. Каждая попытка и её итог пишутся в журнал (лог): успех - INFO, ошибка - WARN. Итог
 * записывается в БД своей транзакцией ({@link TgMessageStore}): запрос в Telegram идёт вне транзакции.
 */
@Component
public class TgDispatcher {

    private static final Logger log = LoggerFactory.getLogger(TgDispatcher.class);

    private static final long PERIOD_MS = 2_000;

    /** Сообщений за один проход. */
    private static final int BATCH = 50;

    /** Пауза между отправками, мс: не больше 25 сообщений в секунду. */
    private static final long SEND_PAUSE_MS = 40;

    /** Пауза перед повторной попыткой: после первой неудачи, второй и так далее; попыток - на одну больше. */
    private static final List<Duration> RETRY = List.of(Duration.ofMinutes(1), Duration.ofMinutes(5),
            Duration.ofMinutes(15), Duration.ofMinutes(60));

    /** Сколько живёт сообщение в очереди. */
    private static final Duration LIFETIME = Duration.ofHours(24);

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Отношение сторон фото: у Telegram - не больше 20. */
    private static final int PHOTO_MAX_RATIO = 20;

    private final Db db;
    private final TgApi api;
    private final TgMessageStore store;
    private final FileStorage storage;

    public TgDispatcher(Db db, TgApi api, TgMessageStore store, FileStorage storage) {
        this.db = db;
        this.api = api;
        this.store = store;
        this.storage = storage;
    }

    @Scheduled(fixedDelay = PERIOD_MS)
    public void dispatch() {
        if (!api.isConfigured()) {
            return;
        }
        try {
            for (DbRec m : db.loadSql(EventsSql.due(), Map.of("limit", BATCH))) {
                send(m);
                Thread.sleep(SEND_PAUSE_MS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.error("Telegram: очередь сообщений не отправлена", e);
        }
    }

    private void send(DbRec m) throws Exception {
        long id = m.getLong("id");
        long chatId = m.getLong("chat_id");
        int attempts = m.getInt("attempt_count");
        OffsetDateTime now = OffsetDateTime.now();
        if (m.getDateTimeTZ("created_dt").plus(LIFETIME).isBefore(now)) {
            store.fail(id, "Истёк срок сообщения");
            log.warn("Telegram: сообщение {} в чат {} не отправлялось - истёк срок, попытки прекращены", id, chatId);
            return;
        }
        try {
            deliver(id, chatId, m.getString("text"), m.getString("photos"));
        } catch (TgApiException e) {
            String result = switch (e.getCode()) {
                case 403 -> {
                    store.disableChat(m.getLong("tg_chat"), e.getMessage());
                    yield "чат отключён, попытки прекращены";
                }
                case 429 -> {
                    OffsetDateTime next = now.plusSeconds(Math.max(e.getRetryAfter(), 1));
                    store.postpone(id, next, e.getMessage());
                    yield "лимит Telegram, повтор в " + next;
                }
                case 400 -> {
                    store.fail(id, e.getMessage());
                    yield "попытки прекращены";
                }
                default -> retry(id, attempts, now, e.getMessage());
            };
            log.warn("Telegram: сообщение {} в чат {}, попытка {} - ошибка {}: {}", id, chatId, attempts + 1,
                    e.getMessage(), result);
            return;
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            String result = retry(id, attempts, now, e.toString());
            log.warn("Telegram: сообщение {} в чат {}, попытка {} - ошибка {}: {}", id, chatId, attempts + 1, e,
                    result);
            return;
        }
        store.sent(id);
        log.info("Telegram: сообщение {} в чат {}, попытка {} - отправлено", id, chatId, attempts + 1);
    }

    /**
     * Отправить текст и фото: без фото - сообщением; с фото - альбомом, текст - подписью; текст длиннее подписи -
     * сначала текст, затем альбом без подписи. Фото приводятся к JPEG ({@link #photo}); файла нет или фото не
     * годится - фото пропускается; Telegram не принял фото (400) - текст уходит без фото.
     *
     * @param photosJson массив JSON ключей файлов; null - без фото
     */
    private void deliver(long id, long chatId, String text, String photosJson) throws Exception {
        List<TgApi.Photo> photos = new ArrayList<>();
        if (photosJson != null) {
            for (JsonNode key : JSON.readTree(photosJson)) {
                TgApi.Photo photo = photo(id, key.asText());
                if (photo != null) {
                    photos.add(photo);
                }
            }
        }
        if (photos.isEmpty()) {
            api.sendMessage(chatId, text);
            return;
        }
        boolean caption = text.length() <= TgApi.CAPTION_MAX;
        if (!caption) {
            api.sendMessage(chatId, text);
        }
        try {
            api.sendPhotos(chatId, photos, caption ? text : null);
        } catch (TgApiException e) {
            // фото не приняты (400) - сообщение не теряется: текст уходит без фото
            if (e.getCode() != 400) {
                throw e;
            }
            log.warn("Telegram: сообщение {} - фото не приняты ({}), отправляется без фото", id, e.getMessage());
            if (caption) {
                api.sendMessage(chatId, text);
            }
        }
    }

    /**
     * Фото из хранилища файлов в JPEG для Telegram ({@link Photos}): длинная сторона - не больше
     * {@link Photos#MAX_SIDE} (у Telegram ширина и высота вместе - не больше 10000). Файла нет, формат не читается
     * (WebP, HEIC) или фото слишком вытянуто - null.
     */
    private TgApi.Photo photo(long id, String key) throws Exception {
        FileStorage.StoredFile file;
        try {
            file = storage.get(key);
        } catch (ErrorResponseException e) {
            if ("NoSuchKey".equals(e.errorResponse().code())) {
                log.warn("Telegram: сообщение {} - фото {} нет в хранилище, отправляется без него", id, key);
                return null;
            }
            throw e;
        }
        BufferedImage img;
        try (InputStream in = file.content()) {
            img = Photos.read(in.readAllBytes());
        }
        int w = img == null ? 0 : img.getWidth();
        int h = img == null ? 0 : img.getHeight();
        if (img == null || Math.max(w, h) > (long) PHOTO_MAX_RATIO * Math.min(w, h)) {
            log.warn("Telegram: сообщение {} - фото {} ({}) не прочитано или слишком вытянуто, отправляется без него",
                    id, key, file.contentType());
            return null;
        }
        return new TgApi.Photo(Photos.jpeg(img, Photos.MAX_SIDE), "image/jpeg");
    }

    /** Неудачная попытка: повтор позже или, после последней, прекратить попытки. Возвращает итог для журнала. */
    private String retry(long id, int attempts, OffsetDateTime now, String error) throws Exception {
        if (attempts >= RETRY.size()) {
            store.failedAttempt(id, attempts, null, error);
            return "попытки исчерпаны";
        }
        OffsetDateTime next = now.plus(RETRY.get(attempts));
        store.failedAttempt(id, attempts, next, error);
        return "повтор в " + next;
    }
}
