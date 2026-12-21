package kz.zhsr.app.service;

import kz.zhsr.app.dto.ref.TripRouteRef;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Сообщение для пользователя: ключ - русский текст с подстановками {имя}, и значения подстановок. Фронт переводит ключ
 * и подставляет значения сам: время показывает в своём формате и на языке интерфейса.
 * <p>
 * Значение подстановки: строка или число - как есть; {@link OffsetDateTime} - момент, на фронт уходит
 * {"dateTime": ISO}; {@link LocalDate} - дата, {"date": ISO}; {@link Msg} - вложенное сообщение, которое фронт тоже
 * переводит, {"message": ключ, "params": {...}}; {@link TripRouteRef} (разрешённая) - маршрут рейса, фронт показывает
 * его номером, названием и плановым отправлением, {"tripRoute": {"routeNumber", "name", "plannedDt"}}.
 *
 * @param key    русский текст с подстановками {имя}
 * @param params значения подстановок по имени
 */
public record Msg(String key, Map<String, Object> params) {

    private static final Pattern PARAM = Pattern.compile("\\{(\\w+)}");

    /**
     * @param key        русский текст с подстановками {имя}
     * @param nameValues имена и значения подстановок попарно: "number", "12345", "time", time
     */
    public static Msg of(String key, Object... nameValues) {
        if (nameValues.length % 2 != 0) {
            throw new IllegalArgumentException("Подстановки сообщения - парами имя и значение: " + key);
        }
        Map<String, Object> params = new LinkedHashMap<>();
        for (int i = 0; i < nameValues.length; i += 2) {
            params.put((String) nameValues[i], nameValues[i + 1]);
        }
        return new Msg(key, Collections.unmodifiableMap(params));
    }

    /**
     * Текст по-русски, время - ISO: для журнала сервера.
     */
    public String text() {
        Matcher m = PARAM.matcher(key);
        StringBuilder res = new StringBuilder();
        while (m.find()) {
            Object value = params.get(m.group(1));
            String text = value instanceof Msg msg ? msg.text() : value == null ? "" : value.toString();
            m.appendReplacement(res, Matcher.quoteReplacement(params.containsKey(m.group(1)) ? text : m.group()));
        }
        m.appendTail(res);
        return res.toString();
    }

    /**
     * Сообщение для ответа: {"message": ключ, "params": {...}}; без подстановок - только message.
     */
    public Map<String, Object> json() {
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("message", key);
        if (!params.isEmpty()) {
            Map<String, Object> values = new LinkedHashMap<>();
            params.forEach((name, value) -> values.put(name, jsonValue(value)));
            res.put("params", values);
        }
        return res;
    }

    private static Object jsonValue(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof OffsetDateTime time) {
            return Map.of("dateTime", time.toString());
        }
        if (value instanceof LocalDate date) {
            return Map.of("date", date.toString());
        }
        if (value instanceof Msg msg) {
            return msg.json();
        }
        if (value instanceof TripRouteRef ref) {
            Map<String, Object> trip = new LinkedHashMap<>();
            trip.put("routeNumber", ref.getRouteNumber() == null ? "" : ref.getRouteNumber());
            trip.put("name", ref.getName() == null ? "" : ref.getName());
            trip.put("plannedDt", ref.getPlannedDt() == null ? "" : ref.getPlannedDt().toString());
            return Map.of("tripRoute", trip);
        }
        if (value instanceof Number) {
            return value;
        }
        return value.toString();
    }

    @Override
    public String toString() {
        return text();
    }
}
