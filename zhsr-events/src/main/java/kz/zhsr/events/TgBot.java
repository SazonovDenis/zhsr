package kz.zhsr.events;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Бот Telegram: получает сообщения пользователей (long polling getUpdates) в своём потоке и передаёт текстовые
 * сообщения личных чатов {@link TgBotService}. Токен не задан - бот не запускается. Telegram отдаёт обновления только
 * одному получателю: второй запущенный рассыльщик с тем же токеном получает 409, поэтому процесс один.
 * <p>
 * Ошибка обработки сообщения пишется в лог, сообщение пропускается: повтор той же ошибки остановил бы бота.
 */
@Component
public class TgBot {

    private static final Logger log = LoggerFactory.getLogger(TgBot.class);

    /** Пауза после ошибки связи или отказа Telegram, мс. */
    private static final long ERROR_PAUSE_MS = 10_000;

    private final TgApi api;
    private final TgBotService service;
    private volatile boolean running;
    private Thread thread;

    public TgBot(TgApi api, TgBotService service) {
        this.api = api;
        this.service = service;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (!api.isConfigured()) {
            log.warn("Telegram: токен бота не задан (TG_BOT_TOKEN) - бот не запущен");
            return;
        }
        running = true;
        thread = new Thread(this::poll, "tg-bot");
        thread.setDaemon(true);
        thread.start();
        log.info("Telegram: бот запущен");
    }

    @PreDestroy
    public void stop() {
        running = false;
        if (thread != null) {
            thread.interrupt();
        }
    }

    private void poll() {
        long offset = 0;
        while (running) {
            try {
                for (JsonNode update : api.getUpdates(offset)) {
                    offset = Math.max(offset, update.path("update_id").asLong() + 1);
                    handle(update);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (TgApiException e) {
                log.error("Telegram: getUpdates отклонён: {}", e.getMessage());
                pause();
            } catch (Exception e) {
                log.error("Telegram: getUpdates: {}", e.toString());
                pause();
            }
        }
    }

    /** Текстовое сообщение личного чата - боту; остальное (группы, фото, правки) пропускается. */
    private void handle(JsonNode update) {
        JsonNode message = update.path("message");
        JsonNode chat = message.path("chat");
        if (!message.path("text").isTextual() || !"private".equals(chat.path("type").asText())) {
            return;
        }
        JsonNode from = message.path("from");
        try {
            service.handle(new TgBotService.Incoming(update.path("update_id").asLong(), chat.path("id").asLong(),
                    message.path("text").asText().trim(), textOrNull(from.path("language_code")), name(from)));
        } catch (Exception e) {
            log.error("Telegram: сообщение {} не обработано", update.path("update_id").asLong(), e);
        }
    }

    /** Имя пользователя: @username, иначе имя и фамилия. */
    private static String name(JsonNode from) {
        String username = textOrNull(from.path("username"));
        if (username != null) {
            return "@" + username;
        }
        String first = from.path("first_name").asText("");
        String last = from.path("last_name").asText("");
        String name = (first + " " + last).trim();
        return name.isEmpty() ? null : name.length() > 255 ? name.substring(0, 255) : name;
    }

    private static String textOrNull(JsonNode node) {
        return node.isTextual() && !node.asText().isEmpty() ? node.asText() : null;
    }

    private void pause() {
        try {
            Thread.sleep(ERROR_PAUSE_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            running = false;
        }
    }
}
