package kz.zhsr.events;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.core.telegram.TgKind;
import kz.zhsr.core.telegram.TgQueue;
import kz.zhsr.core.telegram.TgText;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Map;

/**
 * Уведомления пассажирам об отправлении маршрута рейса: раз в {@link #PERIOD_MS} мс - подписанным на маршрут рейса,
 * который отправился за последние {@link #LOOKBACK}, сообщение «поезд отправился» в очередь. Сообщение в чат об одном
 * маршруте рейса - одно (ключ события trip-departed:&lt;маршрут рейса&gt;): отмена и повторная отметка отправления второго сообщения не дают. Подписка не
 * снимается, других сообщений по ней нет.
 */
@Component
public class TripDepartedJob {

    private static final Logger log = LoggerFactory.getLogger(TripDepartedJob.class);

    private static final long PERIOD_MS = 30_000;

    /** Отправление старше - событие устарело, сообщение не ставится. */
    private static final Duration LOOKBACK = Duration.ofHours(6);

    private static final String KEY_PREFIX = "trip-departed:";

    private final Db db;
    private final TgQueue queue;
    private final TgApi api;

    public TripDepartedJob(Db db, TgQueue queue, TgApi api) {
        this.db = db;
        this.queue = queue;
        this.api = api;
    }

    @Scheduled(fixedDelay = PERIOD_MS)
    public void run() {
        if (!api.isConfigured()) {
            return;
        }
        try {
            OffsetDateTime since = OffsetDateTime.now().minus(LOOKBACK);
            for (DbRec r : db.loadSql(EventsSql.departedSubscriptions(),
                    Map.of("since", since, "keyPrefix", KEY_PREFIX))) {
                queue.toChat(r.getLong("tg_chat"), TgKind.TRIP_DEPARTED, KEY_PREFIX + r.getLong("trip_route"),
                        TgText.tripDeparted(r.getString("lang"), r.getString("route_number"), r.getString("name"),
                                r.getDateTimeTZ("departed_dt"), r.getString("number")));
            }
        } catch (Exception e) {
            log.error("Telegram: уведомления об отправлении рейсов не поставлены", e);
        }
    }
}
