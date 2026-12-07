package kz.zhsr.app.service.board;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kiscore.utils.UtDb;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.constants.BoardKind;
import kz.zhsr.app.constants.BoardState;
import kz.zhsr.app.constants.BoardTrainStatus;
import kz.zhsr.app.constants.TransportType;
import kz.zhsr.app.constants.TripStatus;
import kz.zhsr.app.dto.board.Board;
import kz.zhsr.app.dto.board.BoardRow;
import kz.zhsr.app.dto.board.BoardStation;
import kz.zhsr.app.dto.board.BoardStop;
import kz.zhsr.app.dto.board.BoardTrain;
import kz.zhsr.app.dto.board.BoardTrip;
import kz.zhsr.app.dto.board.BoardWagon;
import kz.zhsr.app.dto.route.MapPoint;
import kz.zhsr.app.service.ApiException;
import kz.zhsr.app.service.TripWagonSql;
import kz.zhsr.app.service.analytics.RouteLine;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Онлайн-табло поездов: открытые данные без входа. Отдаёт только расписание, опоздание и положение пассажирских
 * рейсов; бригады, вагоны, заявки и грузовые рейсы в ответы не попадают.
 */
@Service
public class BoardService {

    /** Событие, случившееся раньше, чем столько минут назад, с табло уходит. */
    private static final int KEEP_MIN = 10;

    /** Табло показывает поезда на столько часов вперёд. */
    private static final int AHEAD_HOURS = 24;

    /** Рейс мог отправиться не раньше чем столько суток назад (самый длинный маршрут идёт около трёх суток). */
    private static final int BACK_DAYS = 4;

    /** Рейс, не отправленный через столько часов после планового отправления, на табло не показывается. */
    private static final int NOT_DEPARTED_MAX_HOURS = 6;

    /** Дальше стольких точек линия маршрута в ответ не идёт: лишние точки на карте не видны. */
    private static final int LINE_POINTS = 800;

    private static final double KM_PER_DEGREE = 111.2;

    private final Db db;
    private final BoardLines lines;

    public BoardService(Db db, BoardLines lines) {
        this.db = db;
        this.lines = lines;
    }

    /** Станции, на которых останавливаются пассажирские поезда, по названию. */
    public List<BoardStation> stations() throws Exception {
        List<BoardStation> res = new ArrayList<>();
        for (DbRec rec : db.loadSql(BoardSql.stations(), Map.of("passenger", TransportType.PASSENGER))) {
            res.add(station(rec, rec.get("x") == null ? null
                    : new MapPoint(TripRun.number(rec, "x"), TripRun.number(rec, "y"))));
        }
        return res;
    }

    /** Ближайшая к точке станция из {@link #stations()}; станций с точкой нет - 404. */
    public BoardStation nearest(double x, double y) throws Exception {
        BoardStation best = null;
        double bestKm = Double.MAX_VALUE;
        for (BoardStation station : stations()) {
            if (station.point() == null) {
                continue;
            }
            double k = Math.cos(Math.toRadians((y + station.point().getY()) / 2));
            double km = KM_PER_DEGREE * Math.hypot((x - station.point().getX()) * k, y - station.point().getY());
            if (km < bestKm) {
                best = station;
                bestKm = km;
            }
        }
        if (best == null) {
            throw ApiException.notFound("Станции не найдены");
        }
        return best;
    }

    /**
     * Табло станции: поезда на ближайшие сутки и поезда, у которых событие случилось не больше {@code KEEP_MIN} минут
     * назад.
     *
     * @param code код станции (station.code)
     * @param kind вид табло: {@link BoardKind}
     */
    public Board board(String code, int kind) throws Exception {
        if (kind != BoardKind.DEPARTURE && kind != BoardKind.ARRIVAL) {
            throw ApiException.badRequest("Неизвестный вид табло");
        }
        List<DbRec> found = db.loadList("station", Map.of("code", code));
        if (found.isEmpty()) {
            throw ApiException.notFound("Станция не найдена");
        }
        long station = found.getFirst().getLong("id");
        OffsetDateTime now = OffsetDateTime.now();
        List<DbRec> trips = db.loadSql(BoardSql.stationTrips(), Map.of("station", station,
                "passenger", TransportType.PASSENGER, "from", now.minusDays(BACK_DAYS),
                "to", now.plusHours(AHEAD_HOURS), "inProgress", TripStatus.IN_PROGRESS));
        Runs runs = runs(trips, now, true);
        Names names = names(runs.stops.values());
        boolean dep = kind == BoardKind.DEPARTURE;

        List<BoardRow> rows = new ArrayList<>();
        for (TripRun run : runs.list) {
            DbRec route = runs.routes.get(run.trip.getLong("route"));
            int last = run.stops.size() - 1;
            for (int i = 0; i <= last; i++) {
                DbRec stop = run.stops.get(i);
                if (stop.getLong("station") != station || !Boolean.TRUE.equals(stop.get("have_stop"))) {
                    continue;
                }
                OffsetDateTime planned = dep ? run.departure[i] : run.arrival[i];
                if (planned == null) {
                    continue;
                }
                OffsetDateTime forecast = run.cancelled ? planned
                        : dep ? run.departureForecast(i) : run.arrivalForecast(i);
                // у прибытия событие длится, пока поезд стоит на станции
                OffsetDateTime end = !dep && run.departure[i] != null && !run.cancelled ? run.departureForecast(i)
                        : forecast;
                if (end.isBefore(now.minusMinutes(KEEP_MIN)) || planned.isAfter(now.plusHours(AHEAD_HOURS))) {
                    continue;
                }
                int state = state(run, i, dep, forecast, now);
                boolean done = state == BoardState.DONE;
                int delay = run.cancelled ? 0 : (int) Math.max(0, Math.round(TripRun.minutes(planned, forecast)));
                // участок поездки: отправление - от станции до конечной, прибытие - от начальной до станции
                int to = dep ? last : i;
                int from = dep ? i : 0;
                int far = dep ? to : from;
                List<String> via = new ArrayList<>();
                for (int j = from + 1; j < to; j++) {
                    if (Boolean.TRUE.equals(run.stops.get(j).get("have_stop"))) {
                        via.add(names.name(run.stops.get(j).getLong("station")));
                    }
                }
                Integer distance = null;
                String standsAt = null;
                if (!done && !run.cancelled && run.km != null && run.stopKm != null) {
                    distance = (int) Math.max(0, Math.round(run.stopKm[i] - run.km));
                    standsAt = standsAt(run, names);
                }
                rows.add(new BoardRow(run.trip.getLong("id"), stop.getInt("seq"), route.getString("train_number"),
                        route.getString("name"), names.name(run.stops.get(far).getLong("station")), via, planned,
                        forecast, delay, state, distance, standsAt, trainStatus(run, now, state, delay)));
            }
        }
        rows.sort(Comparator.comparing(BoardRow::forecast).thenComparing(BoardRow::planned)
                .thenComparing(BoardRow::trainNumber));
        // для карты: поезда списка этого вида табло, цвет - по состоянию на этой станции; ещё не отправившиеся - на
        // начальной станции. Рейс в списке может быть несколько раз: берётся ближайшая строка
        Map<Long, BoardRow> byTrip = new HashMap<>();
        for (BoardRow row : rows) {
            byTrip.putIfAbsent(row.trip(), row);
        }
        Map<Long, BoardTrain> moving = new HashMap<>();
        for (BoardTrain train : trains()) {
            moving.put(train.trip(), train);
        }
        List<BoardTrain> trains = new ArrayList<>();
        for (TripRun run : runs.list) {
            long id = run.trip.getLong("id");
            BoardRow row = byTrip.get(id);
            if (row == null) {
                continue;
            }
            boolean left = run.trip.getDateTimeTZ("departed_dt") != null;
            BoardTrain train = moving.get(id);
            MapPoint point = left ? train == null ? null : train.point()
                    : names.station(run.stops.getFirst().getLong("station")).point();
            if (point == null) {
                continue;
            }
            DbRec route = runs.routes.get(run.trip.getLong("route"));
            RouteLine line = lines.get(run.trip.getLong("route"), run.stops);
            int at = 0;
            while (at < run.stops.size() && run.stops.get(at).getInt("seq") != row.seq()) {
                at++;
            }
            List<MapPoint> shape = List.of();
            int passed = 0;
            MapPoint ahead = null;
            Double km = left ? run.km : Double.valueOf(0);
            if (km != null && line.stops().size() == run.stops.size()) {
                List<double[]> thinned = RouteThinning.thin(line);
                shape = shape(thinned);
                passed = passed(thinned, km);
                ahead = ahead(line, km);
            }
            trains.add(new BoardTrain(id, route.getString("train_number"), route.getString("name"), point,
                    row.delayMin(), row.trainStatus(), shape, passed, ahead));
        }
        return new Board(names.station(station), kind, rows, trains);
    }

    /** Насколько впереди поезда точка направления, км. */
    private static final double AHEAD_KM = 3;

    /** Весь маршрут по порядку; прореживание по перегонам ({@link RouteThinning}) одинаково у всех маршрутов. */
    private static List<MapPoint> shape(List<double[]> thinned) {
        List<MapPoint> res = new ArrayList<>();
        for (double[] p : thinned) {
            res.add(new MapPoint(p[0], p[1]));
        }
        return res;
    }

    /** Сколько первых точек прореженной линии поезд на километре {@code trainKm} уже проехал. */
    private static int passed(List<double[]> thinned, double trainKm) {
        int count = 0;
        for (double[] p : thinned) {
            if (p[2] > trainKm) {
                break;
            }
            count++;
        }
        return count;
    }

    /** Точка маршрута чуть впереди поезда по ходу: стрелка смотрит на неё. */
    private static MapPoint ahead(RouteLine line, double trainKm) {
        for (double[] p : line.points()) {
            if (p[2] >= trainKm + AHEAD_KM) {
                return new MapPoint(p[0], p[1]);
            }
        }
        double[] last = line.points().getLast();
        return new MapPoint(last[0], last[1]);
    }

    /** Карточка поезда. Рейс не найден или не пассажирский - 404. */
    public BoardTrip trip(long id) throws Exception {
        List<DbRec> found = db.loadList("trip", Map.of("id", id));
        if (found.isEmpty()) {
            throw ApiException.notFound("Рейс не найден");
        }
        OffsetDateTime now = OffsetDateTime.now();
        Runs runs = runs(found, now, false);
        if (runs.list.isEmpty()) {
            throw ApiException.notFound("Рейс не найден");
        }
        TripRun run = runs.list.getFirst();
        DbRec route = runs.routes.get(run.trip.getLong("route"));
        Names names = names(runs.stops.values());
        List<BoardStop> stops = new ArrayList<>();
        for (int i = 0; i < run.stops.size(); i++) {
            DbRec stop = run.stops.get(i);
            if (!Boolean.TRUE.equals(stop.get("have_stop"))) {
                continue;
            }
            stops.add(new BoardStop(stop.getInt("seq"), names.station(stop.getLong("station")), stop.getInt("km"),
                    run.arrival[i], run.departure[i], run.cancelled ? run.arrival[i] : run.arrivalForecast(i),
                    run.cancelled ? run.departure[i] : run.departureForecast(i), !run.cancelled && run.passed(i)));
        }
        RouteLine line = run.stopKm == null ? null : lines.get(run.trip.getLong("route"), run.stops);
        List<MapPoint> points = new ArrayList<>();
        if (line != null) {
            int step = Math.max(1, line.points().size() / LINE_POINTS);
            for (int i = 0; i < line.points().size(); i += step) {
                points.add(new MapPoint(line.points().get(i)[0], line.points().get(i)[1]));
            }
            MapPoint end = new MapPoint(line.points().getLast()[0], line.points().getLast()[1]);
            points.add(end);
        }
        return new BoardTrip(id, route.getString("train_number"), route.getString("name"), run.planned,
                run.trip.getDateTimeTZ("departed_dt"), run.cancelled, run.delayMin,
                run.point == null ? null : new MapPoint(run.point[0], run.point[1]), run.km,
                trainStatus(run, OffsetDateTime.now(), BoardState.SCHEDULED, run.delayMin), stops, points);
    }

    /** Поезда в пути с положением: общая карта табло. */
    public List<BoardTrain> trains() throws Exception {
        OffsetDateTime now = OffsetDateTime.now();
        List<DbRec> trips = db.loadSql(BoardSql.activeTrips(),
                Map.of("passenger", TransportType.PASSENGER, "inProgress", TripStatus.IN_PROGRESS));
        Runs runs = runs(trips, now, true);
        List<BoardTrain> res = new ArrayList<>();
        for (TripRun run : runs.list) {
            if (run.point == null) {
                continue;
            }
            DbRec route = runs.routes.get(run.trip.getLong("route"));
            res.add(new BoardTrain(run.trip.getLong("id"), route.getString("train_number"), route.getString("name"),
                    new MapPoint(run.point[0], run.point[1]), run.delayMin,
                    trainStatus(run, now, BoardState.SCHEDULED, run.delayMin), List.of(), 0, null));
        }
        return res;
    }

    /** Рейс вагона: идущий либо ближайший плановый рейс поезда, в составе которого вагон; нет такого - 404. */
    public BoardWagon wagon(String number) throws Exception {
        Map<String, Object> params = new HashMap<>(TripWagonSql.PARAMS);
        params.put("number", number);
        params.put("tripInProgress", TripStatus.IN_PROGRESS);
        params.put("tripPlanned", TripStatus.PLANNED);
        List<DbRec> found = db.loadSql(BoardSql.wagonTrip(), params);
        if (found.isEmpty()) {
            throw ApiException.notFound("У вагона нет рейса");
        }
        return new BoardWagon(found.getFirst().getLong("id"));
    }

    // ---------- расчёт ----------

    /** Рассчитанные рейсы и данные, на которые они ссылаются. */
    private record Runs(List<TripRun> list, Map<Long, List<DbRec>> stops, Map<Long, DbRec> routes) {
    }

    /**
     * Ход рейсов на момент. Пассажирские рейсы без станций, а при filter - ещё и отправленные давно, но не
     * отправленные, в список не входят. Линия маршрута строится при filter только рейсам с GPS, иначе - всем.
     */
    private Runs runs(List<DbRec> trips, OffsetDateTime now, boolean filter) throws Exception {
        Set<Long> routeIds = UtDb.uniqueValues(trips, "route");
        Map<Long, DbRec> routes = new HashMap<>();
        Map<Long, List<DbRec>> stops = new HashMap<>();
        if (!routeIds.isEmpty()) {
            for (DbRec route : db.loadList("route", Map.of("id", routeIds))) {
                if (route.getLong("transport_type") == TransportType.PASSENGER) {
                    routes.put(route.getLong("id"), route);
                }
            }
            Map<Long, List<DbRec>> byRoute = UtDb.collectGroupBy_records(
                    db.loadList("route_station", Map.of("route", routeIds)), "route");
            byRoute.forEach((route, list) -> stops.put(route, list.stream()
                    .sorted(Comparator.comparingInt(rec -> rec.getInt("seq"))).toList()));
        }
        List<DbRec> shown = new ArrayList<>();
        for (DbRec trip : trips) {
            List<DbRec> own = stops.get(trip.getLong("route"));
            boolean stale = filter && trip.getDateTimeTZ("departed_dt") == null
                    && trip.getDateTimeTZ("planned_dt").plusHours(NOT_DEPARTED_MAX_HOURS).isBefore(now);
            if (routes.containsKey(trip.getLong("route")) && own != null && own.size() > 1 && !stale) {
                shown.add(trip);
            }
        }
        // GPS нужен отправленным рейсам, которые ещё в пути или только что прибыли
        List<Long> tracked = shown.stream()
                .filter(trip -> trip.getDateTimeTZ("departed_dt") != null
                        && trip.getLong("trip_status_type") != TripStatus.CANCELLED
                        && (trip.getDateTimeTZ("arrived_dt") == null
                        || trip.getDateTimeTZ("arrived_dt").isAfter(now.minusMinutes(KEEP_MIN))))
                .map(trip -> trip.getLong("id")).toList();
        Map<Long, List<DbRec>> points = tracked.isEmpty() ? Map.of() : UtDb.collectGroupBy_records(
                db.loadSql(BoardSql.tripPoints(), Map.of("trips", tracked, "to", now)), "id");
        List<TripRun> res = new ArrayList<>();
        for (DbRec trip : shown) {
            List<DbRec> own = stops.get(trip.getLong("route"));
            List<DbRec> track = points.getOrDefault(trip.getLong("id"), List.of());
            RouteLine line = track.isEmpty() && filter ? null : lines.get(trip.getLong("route"), own);
            res.add(new TripRun(trip, own, line, track, now));
        }
        return new Runs(res, stops, routes);
    }

    /**
     * Состояние поезда для цвета на выбранной станции: посадка на ней - посадка; рейс не отправился - ожидание; иначе
     * по опозданию на этой станции - с опозданием либо по графику.
     *
     * @param state состояние поезда на станции: {@link BoardState}
     * @param delay опоздание на станции, минут
     */
    private static int trainStatus(TripRun run, OffsetDateTime now, int state, int delay) {
        if (run.cancelled) {
            return BoardTrainStatus.WAITING;
        }
        if (state == BoardState.BOARDING) {
            return BoardTrainStatus.BOARDING;
        }
        if (run.trip.getDateTimeTZ("departed_dt") == null) {
            return run.departureForecast(0).isAfter(now.plusMinutes(BoardState.BOARDING_MIN))
                    ? BoardTrainStatus.WAITING : BoardTrainStatus.BOARDING;
        }
        return delay >= BoardTrainStatus.LATE_MIN ? BoardTrainStatus.LATE : BoardTrainStatus.ON_TIME;
    }

    /** Состояние поезда в строке табло: {@link BoardState}. */
    private static int state(TripRun run, int i, boolean dep, OffsetDateTime forecast, OffsetDateTime now) {
        if (run.cancelled) {
            return BoardState.CANCELLED;
        }
        if (dep) {
            if (run.departed[i] != null) {
                return BoardState.DONE;
            }
            boolean boarding = i == 0 ? !forecast.isAfter(now.plusMinutes(BoardState.BOARDING_MIN))
                    : run.arrived[i] != null;
            return boarding ? BoardState.BOARDING : waiting(run, i);
        }
        if (run.arrived[i] == null) {
            return waiting(run, i);
        }
        return i == run.stops.size() - 1 || run.departed[i] != null ? BoardState.DONE : BoardState.PRESENT;
    }

    /**
     * Поезд ещё не на станции: на начальной он ожидается; к транзитной прибывает, а если уже отправился с неё раньше
     * по маршруту (оборотный рейс) - вернётся.
     */
    private static int waiting(TripRun run, int i) {
        if (i == 0) {
            return BoardState.SCHEDULED;
        }
        return left(run, i) >= 0 ? BoardState.RETURNING : BoardState.ARRIVING;
    }

    /** Остановка той же станции раньше по маршруту, с которой поезд уже отправился; -1 - такой нет. */
    private static int left(TripRun run, int i) {
        long station = run.stops.get(i).getLong("station");
        for (int j = i - 1; j >= 0; j--) {
            if (run.stops.get(j).getLong("station") == station && run.departed[j] != null) {
                return j;
            }
        }
        return -1;
    }

    /** Станция, на которой стоит поезд; null - поезд между станциями или его место неизвестно. */
    private static String standsAt(TripRun run, Names names) {
        for (int j = 0; j < run.stops.size(); j++) {
            if (Boolean.TRUE.equals(run.stops.get(j).get("have_stop"))
                    && Math.abs(run.stopKm[j] - run.km) <= TripRun.STATION_KM) {
                return names.name(run.stops.get(j).getLong("station"));
            }
        }
        return null;
    }

    // ---------- станции ----------

    private static BoardStation station(DbRec rec, MapPoint point) {
        return new BoardStation(rec.getLong("id"), rec.getString("code"), rec.getString("name"), point);
    }

    /** Станции остановок: названия, коды и точки. */
    private Names names(Collection<List<DbRec>> stops) throws Exception {
        Set<Long> ids = new HashSet<>();
        stops.forEach(list -> list.forEach(stop -> ids.add(stop.getLong("station"))));
        Map<Long, BoardStation> res = new HashMap<>();
        if (!ids.isEmpty()) {
            Map<Long, MapPoint> points = new HashMap<>();
            for (DbRec rec : db.loadList("station_point", Map.of("station", ids))) {
                points.put(rec.getLong("station"), new MapPoint(TripRun.number(rec, "x"), TripRun.number(rec, "y")));
            }
            for (DbRec rec : db.loadList("station", Map.of("id", ids))) {
                res.put(rec.getLong("id"), station(rec, points.get(rec.getLong("id"))));
            }
        }
        return new Names(res);
    }

    private record Names(Map<Long, BoardStation> stations) {
        BoardStation station(long id) {
            return stations.get(id);
        }

        String name(long id) {
            return stations.get(id).name();
        }
    }
}
