package kz.zhsr.app.service.telegram;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.auth.CurrentUser;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.service.ApiException;
import kz.zhsr.core.telegram.TgKind;
import kz.zhsr.core.telegram.TgLang;
import kz.zhsr.core.telegram.TgQueue;
import kz.zhsr.core.telegram.TgStart;
import kz.zhsr.core.telegram.TgText;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/**
 * Подписка вошедшего сотрудника на рабочие уведомления в Telegram. Подписка: приложение выдаёт ссылку на бота с
 * одноразовым токеном (tg_link_token), сотрудник открывает её в Telegram, бот (zhsr-events) привязывает чат к
 * сотруднику. Отписка: чат сотрудника отключается (tg_chat.disabled), неотправленные сообщения в него отменяются,
 * последним сообщением уходит «вы отписались».
 */
@Service
public class TelegramService {

    /**
     * Подписка сотрудника.
     *
     * @param bot        имя бота без @ (telegram.bot-username): для ссылок на бота, в том числе QR-кодов вагонов;
     *                   null - бот не настроен, подписаться нельзя
     * @param subscribed у сотрудника есть действующий чат
     */
    public record TelegramState(String bot, boolean subscribed) {
    }

    /**
     * Ссылка подписки.
     *
     * @param url      ссылка на бота с токеном; открыть в Telegram на телефоне
     * @param expireDt до какого времени ссылка действует
     */
    public record TelegramLink(String url, OffsetDateTime expireDt) {
    }

    /**
     * Бот для пассажира, без входа: кнопка на табло.
     *
     * @param bot имя бота без @; null - бот не настроен
     */
    public record TelegramBot(String bot) {
    }

    /** Сколько действует ссылка подписки. */
    public static final Duration LINK_LIFE = Duration.ofMinutes(10);

    private static final SecureRandom RANDOM = new SecureRandom();

    private final Db db;
    private final CurrentUserService currentUserService;
    private final TgQueue queue;
    private final String bot;

    public TelegramService(Db db, CurrentUserService currentUserService, TgQueue queue,
                           @Value("${telegram.bot-username:}") String bot) {
        this.db = db;
        this.currentUserService = currentUserService;
        this.queue = queue;
        this.bot = bot.trim().replaceFirst("^@", "");
    }

    /** Имя бота - без входа. */
    public TelegramBot bot() {
        return new TelegramBot(bot.isEmpty() ? null : bot);
    }

    /** Подписан ли вошедший сотрудник. */
    public TelegramState state() throws Exception {
        CurrentUser me = currentUserService.get();
        return new TelegramState(bot.isEmpty() ? null : bot, activeChat(me.id()) != null);
    }

    /**
     * Ссылка подписки: новый токен сотрудника; прежние его токены удаляются.
     *
     * @throws ApiException 409 - бот не настроен
     */
    @Transactional
    public TelegramLink link() throws Exception {
        CurrentUser me = currentUserService.get();
        if (bot.isEmpty()) {
            throw ApiException.conflict("Бот Telegram не настроен");
        }
        db.deleteRec("tg_link_token", Map.of("usr", me.id()));
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        // base64url без заполнения: 32 символа из A-Z, a-z, 0-9, - и _ - допустимы в параметре запуска бота
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        OffsetDateTime expire = OffsetDateTime.now().plus(LINK_LIFE);
        db.insertRec("tg_link_token", Map.of("token", token, "usr", me.id(), "expire_dt", expire));
        return new TelegramLink(TgStart.url(bot, token), expire);
    }

    /** Отписаться: отключить чат сотрудника. Не подписан - ничего не делает. */
    @Transactional
    public TelegramState unsubscribe() throws Exception {
        CurrentUser me = currentUserService.get();
        DbRec chat = activeChat(me.id());
        if (chat != null) {
            long id = chat.getLong("id");
            OffsetDateTime now = OffsetDateTime.now();
            Map<String, Object> pending = new HashMap<>();
            pending.put("tg_chat", id);
            pending.put("sent_dt", null);
            pending.put("failed_dt", null);
            db.updateRec("tg_message", Map.of("failed_dt", now, "error", "Сотрудник отписался"), pending);
            String lang = TgLang.of(db.loadRec("usr", me.id()).getString("lang"));
            queue.toChat(id, TgKind.UNSUBSCRIBED, "unsubscribed:" + now.toInstant().toEpochMilli(),
                    TgText.unsubscribed(lang));
            db.updateRec("tg_chat", Map.of("id", id, "disabled", true));
        }
        return state();
    }

    /** Действующий чат сотрудника; null - не подписан. */
    private DbRec activeChat(long usr) throws Exception {
        return db.loadRec("tg_chat", Map.of("usr", usr, "disabled", false));
    }
}
