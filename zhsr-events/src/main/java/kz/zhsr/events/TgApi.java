package kz.zhsr.events;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Telegram Bot API: только нужные методы - getUpdates (long polling), sendMessage, sendPhoto и sendMediaGroup (фото
 * - файлами в запросе multipart/form-data). Ответ Telegram {ok: false} - {@link TgApiException} с кодом ошибки; нет
 * связи - IOException.
 */
@Component
public class TgApi {

    /** Подпись к фото - не длиннее, символов. */
    public static final int CAPTION_MAX = 1024;

    /**
     * Фото для отправки.
     *
     * @param data        содержимое файла
     * @param contentType тип файла; null - image/jpeg
     */
    public record Photo(byte[] data, String contentType) {
    }

    /** Сколько секунд Telegram держит запрос getUpdates, если новых сообщений нет. */
    public static final int POLL_TIMEOUT_SEC = 50;

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final String token;

    public TgApi(@Value("${telegram.bot-token:}") String token) {
        this.token = token.trim();
    }

    /** Токен бота задан: бот работает. */
    public boolean isConfigured() {
        return !token.isEmpty();
    }

    /**
     * Новые сообщения боту: ждёт до {@link #POLL_TIMEOUT_SEC} секунд.
     *
     * @param offset id следующего обновления: последний полученный update_id + 1; Telegram забывает обновления до него
     */
    public List<JsonNode> getUpdates(long offset) throws IOException, InterruptedException, TgApiException {
        JsonNode result = call("getUpdates", Map.of("offset", offset, "timeout", POLL_TIMEOUT_SEC,
                "allowed_updates", List.of("message")), Duration.ofSeconds(POLL_TIMEOUT_SEC + 15));
        List<JsonNode> res = new ArrayList<>();
        result.forEach(res::add);
        return res;
    }

    /** Отправить сообщение в чат: разметка HTML, без превью ссылок. */
    public void sendMessage(long chatId, String text) throws IOException, InterruptedException, TgApiException {
        call("sendMessage", Map.of("chat_id", chatId, "text", text, "parse_mode", "HTML",
                "link_preview_options", Map.of("is_disabled", true)), Duration.ofSeconds(30));
    }

    /**
     * Отправить фото в чат: одно - sendPhoto, несколько - альбомом sendMediaGroup (до 10); подпись - у первого фото,
     * разметка HTML.
     *
     * @param caption подпись; null - без подписи; не длиннее {@link #CAPTION_MAX}
     */
    public void sendPhotos(long chatId, List<Photo> photos, String caption)
            throws IOException, InterruptedException, TgApiException {
        Multipart body = new Multipart();
        body.field("chat_id", String.valueOf(chatId));
        if (photos.size() == 1) {
            if (caption != null) {
                body.field("caption", caption);
                body.field("parse_mode", "HTML");
            }
            body.file("photo", photos.getFirst());
            call("sendPhoto", body, Duration.ofSeconds(120));
            return;
        }
        List<Map<String, Object>> media = new ArrayList<>();
        for (int i = 0; i < photos.size(); i++) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("type", "photo");
            item.put("media", "attach://p" + i);
            if (i == 0 && caption != null) {
                item.put("caption", caption);
                item.put("parse_mode", "HTML");
            }
            media.add(item);
            body.file("p" + i, photos.get(i));
        }
        body.field("media", JSON.writeValueAsString(media));
        call("sendMediaGroup", body, Duration.ofSeconds(180));
    }

    private JsonNode call(String method, Map<String, Object> body, Duration timeout)
            throws IOException, InterruptedException, TgApiException {
        return send(method, "application/json", HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)),
                timeout);
    }

    private JsonNode call(String method, Multipart body, Duration timeout)
            throws IOException, InterruptedException, TgApiException {
        return send(method, "multipart/form-data; boundary=" + Multipart.BOUNDARY,
                HttpRequest.BodyPublishers.ofByteArray(body.bytes()), timeout);
    }

    private JsonNode send(String method, String contentType, HttpRequest.BodyPublisher body, Duration timeout)
            throws IOException, InterruptedException, TgApiException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("https://api.telegram.org/bot" + token + "/" + method))
                .timeout(timeout)
                .header("Content-Type", contentType)
                .POST(body)
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        JsonNode json;
        try {
            json = JSON.readTree(response.body());
        } catch (IOException e) {
            throw new TgApiException(response.statusCode(), "ответ не JSON", 0);
        }
        if (!json.path("ok").asBoolean(false)) {
            throw new TgApiException(json.path("error_code").asInt(response.statusCode()),
                    json.path("description").asText(""), json.path("parameters").path("retry_after").asInt(0));
        }
        return json.path("result");
    }

    /** Тело запроса multipart/form-data: поля и файлы. */
    private static final class Multipart {

        static final String BOUNDARY = "zhsr-" + UUID.randomUUID();

        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        void field(String name, String value) {
            part("Content-Disposition: form-data; name=\"" + name + "\"\r\n");
            write(value.getBytes(StandardCharsets.UTF_8));
            write("\r\n");
        }

        void file(String name, Photo photo) {
            String type = photo.contentType() == null ? "image/jpeg" : photo.contentType();
            part("Content-Disposition: form-data; name=\"" + name + "\"; filename=\"" + name + ".jpg\"\r\n"
                 + "Content-Type: " + type + "\r\n");
            write(photo.data());
            write("\r\n");
        }

        byte[] bytes() {
            write("--" + BOUNDARY + "--\r\n");
            return out.toByteArray();
        }

        private void part(String headers) {
            write("--" + BOUNDARY + "\r\n" + headers + "\r\n");
        }

        private void write(String s) {
            write(s.getBytes(StandardCharsets.UTF_8));
        }

        private void write(byte[] b) {
            out.writeBytes(b);
        }
    }
}
