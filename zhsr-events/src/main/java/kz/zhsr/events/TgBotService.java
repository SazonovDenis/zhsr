package kz.zhsr.events;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.core.TripWagonSql;
import kz.zhsr.core.constants.TripStatus;
import kz.zhsr.core.telegram.TgKind;
import kz.zhsr.core.telegram.TgLang;
import kz.zhsr.core.telegram.TgQueue;
import kz.zhsr.core.telegram.TgStart;
import kz.zhsr.core.telegram.TgText;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Сообщение пользователя боту: чат запоминается (tg_chat), команда выполняется, ответ ставится в очередь сообщений -
 * его отправит {@link TgDispatcher}.
 * <ul>
 *     <li>«/start &lt;токен&gt;» - ссылка подписки сотрудника (tg_link_token): чат привязывается к сотруднику и
 *     включается, прежний действующий чат сотрудника отключается;</li>
 *     <li>«/start w&lt;номер вагона&gt;» - QR-код вагона: чат подписывается на выполняющийся или ближайший маршрут
 *     рейса вагона (tg_trip_route_subscription) и включается;</li>
 *     <li>«/start t&lt;id маршрута рейса&gt;» - кнопка на табло: чат подписывается на маршрут рейса, вагон
 *     неизвестен;</li>
 *     <li>другое - подсказка, что делать.</li>
 * </ul>
 * Бот отвечает в чате сотрудника на языке приложения сотрудника (usr.lang), в чате пассажира - на языке Telegram.
 */
@Service
public class TgBotService {

    /**
     * Сообщение пользователя.
     *
     * @param updateId     update_id обновления Telegram: ключ ответа в очереди
     * @param chatId       id чата
     * @param text         текст сообщения
     * @param languageCode язык Telegram пользователя; null - не известен
     * @param name         имя пользователя в Telegram: @username или имя и фамилия
     */
    public record Incoming(long updateId, long chatId, String text, String languageCode, String name) {
    }

    private final Db db;
    private final TgQueue queue;

    public TgBotService(Db db, TgQueue queue) {
        this.db = db;
        this.queue = queue;
    }

    @Transactional
    public void handle(Incoming in) throws Exception {
        String tgLang = TgLang.of(in.languageCode());
        boolean start = in.text().equals("/start") || in.text().startsWith("/start ");
        long chat = saveChat(in, tgLang, start);
        String lang = replyLang(chat, tgLang);
        String param = start ? in.text().substring("/start".length()).trim() : "";
        String reply;
        String wagonNumber = TgStart.wagonNumber(param);
        Long trip = TgStart.tripId(param);
        if (param.isEmpty()) {
            reply = TgText.hello(lang);
        } else if (wagonNumber != null) {
            reply = subscribeWagon(chat, wagonNumber, lang);
        } else if (trip != null) {
            reply = subscribe(chat, trip, null, null, lang);
        } else {
            reply = link(chat, param, lang);
        }
        queue.toChat(chat, TgKind.BOT_REPLY, "bot:" + in.updateId(), reply);
    }

    /**
     * Запомнить чат: новый - добавить, известный - обновить язык и имя. /start включает отключённый чат.
     *
     * @return tg_chat.id
     */
    private long saveChat(Incoming in, String lang, boolean start) throws Exception {
        DbRec chat = db.loadRec("tg_chat", Map.of("chat_id", in.chatId()));
        Map<String, Object> values = new HashMap<>();
        values.put("lang", lang);
        values.put("name", in.name());
        if (chat == null) {
            values.put("chat_id", in.chatId());
            return db.insertRec("tg_chat", values);
        }
        long id = chat.getLong("id");
        values.put("id", id);
        if (start && chat.getBoolean("disabled")) {
            Long usr = chat.getLong("usr");
            // у сотрудника один действующий чат: включаемый чат сотрудника отключает другой его чат
            if (usr != null) {
                disableUsrChats(usr);
            }
            values.put("disabled", false);
        }
        db.updateRec("tg_chat", values);
        return id;
    }

    /** Язык ответа: в чате сотрудника - язык приложения сотрудника (usr.lang), иначе - язык Telegram. */
    private String replyLang(long chat, String tgLang) throws Exception {
        Long usr = db.loadRec("tg_chat", chat).getLong("usr");
        String usrLang = usr == null ? null : db.loadRec("usr", usr).getString("lang");
        return usrLang == null ? tgLang : TgLang.of(usrLang);
    }

    /** Подписка сотрудника по токену ссылки: привязать чат к сотруднику. */
    private String link(long chat, String token, String lang) throws Exception {
        DbRec rec = db.loadRec("tg_link_token", Map.of("token", token));
        if (rec == null || rec.getDateTimeTZ("expire_dt").isBefore(OffsetDateTime.now())) {
            return TgText.badLink(lang);
        }
        long usr = rec.getLong("usr");
        db.deleteRec("tg_link_token", rec.getLong("id"));
        disableUsrChats(usr);
        db.updateRec("tg_chat", Map.of("id", chat, "usr", usr, "disabled", false));
        DbRec u = db.loadRec("usr", usr);
        String usrLang = u.getString("lang");
        return TgText.linked(usrLang == null ? lang : TgLang.of(usrLang), u.getString("full_name"));
    }

    /** QR-код вагона: подписать чат на выполняющийся или ближайший маршрут рейса вагона. */
    private String subscribeWagon(long chat, String number, String lang) throws Exception {
        DbRec wagon = db.loadRec("wagon", Map.of("number", number));
        List<DbRec> found = wagon == null ? List.of()
                : db.loadSql(TripWagonSql.wagonTrip(), TripWagonSql.wagonTripParams(number));
        if (found.isEmpty()) {
            return TgText.passengerNoTrip(lang, number);
        }
        return subscribe(chat, found.getFirst().getLong("id"), wagon.getLong("id"), number, lang);
    }

    /**
     * Подписать чат на маршрут рейса: только маршрут рейса, который ещё не отправился; отменённый или отправившийся -
     * ответ без подписки.
     *
     * @param wagon       вагон пассажира; null - неизвестен (кнопка на табло)
     * @param wagonNumber номер вагона для ответа; null - вагон неизвестен
     */
    private String subscribe(long chat, long tripRoute, Long wagon, String wagonNumber, String lang)
            throws Exception {
        DbRec t = db.loadSqlRec(EventsSql.tripRoute(), Map.of("tripRoute", tripRoute));
        if (t == null) {
            return TgText.passengerTripNotFound(lang);
        }
        if (t.getLong("trip_status_type") == TripStatus.CANCELLED) {
            return TgText.passengerTripCancelled(lang, t.getString("route_number"), t.getString("name"));
        }
        if (t.getDateTimeTZ("departed_dt") != null) {
            return TgText.passengerAlreadyDeparted(lang, t.getString("route_number"), t.getString("name"),
                    t.getDateTimeTZ("departed_dt"));
        }
        Map<String, Object> params = new HashMap<>();
        params.put("tgChat", chat);
        params.put("tripRoute", tripRoute);
        params.put("wagon", wagon);
        db.execSql(EventsSql.subscribe(), params);
        return TgText.passengerSubscribed(lang, t.getString("route_number"), t.getString("name"),
                t.getDateTimeTZ("departure"), wagonNumber);
    }

    /** Отключить действующие чаты сотрудника. */
    private void disableUsrChats(long usr) throws Exception {
        db.updateRec("tg_chat", Map.of("disabled", true), Map.of("usr", usr, "disabled", false));
    }
}
