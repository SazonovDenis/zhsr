package kz.zhsr.app.service.board;

import kz.kis.kiscore.model.DbRec;
import kz.zhsr.app.service.StageService;
import kz.zhsr.app.service.analytics.RouteLine;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Линии маршрутов для табло. Построение линии читает все перегоны, а открытое табло запрашивают часто, поэтому линия
 * маршрута хранится {@code TTL}: правка маршрута или перегонов доходит до табло не позже чем через это время.
 */
@Component
class BoardLines {

    private static final Duration TTL = Duration.ofMinutes(10);

    private record Entry(RouteLine line, Instant expires) {
    }

    private final StageService stageService;
    private final Map<Long, Entry> cache = new ConcurrentHashMap<>();

    BoardLines(StageService stageService) {
        this.stageService = stageService;
    }

    /**
     * Линия маршрута.
     *
     * @param route    маршрут (route.id)
     * @param stations станции маршрута по порядку (route_station), не меньше одной
     */
    RouteLine get(long route, List<DbRec> stations) throws Exception {
        Entry entry = cache.get(route);
        if (entry != null && entry.expires().isAfter(Instant.now())) {
            return entry.line();
        }
        RouteLine line = new RouteLine(stageService.lines(
                stations.stream().map(station -> station.getLong("station")).toList()), stations);
        cache.put(route, new Entry(line, Instant.now().plus(TTL)));
        return line;
    }
}
