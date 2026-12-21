package kz.zhsr.app.auth;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.service.ApiException;
import kz.zhsr.app.service.TripLayerSql;
import kz.zhsr.core.constants.CrewDuty;
import kz.zhsr.core.constants.TripStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

/**
 * Текущий сотрудник запроса: кто вошёл, его роли, депо и текущий рейс.
 * <p>
 * Сотрудник хранится principal'ом {@link CurrentUser} в SecurityContext потока; между запросами SecurityContext
 * лежит в сеансе (HttpSession). На каждый запрос {@link CurrentUserFilter} сверяет сотрудника с кэшем: отключённый
 * сотрудник теряет сеанс, новые роли, депо и текущий рейс действуют сразу после сброса кэша ({@link #evict}) или не позже
 * {@link #CACHE_TTL}.
 * <p>
 * Фоновые задачи и обработчики WebSocket выполняются от имени сотрудника через {@link #runAs}.
 */
@Service
public class CurrentUserService {

    /**
     * Сколько сотрудник живёт в кэше: столько может действовать старый набор ролей, если кэш не сброшен.
     */
    public static final Duration CACHE_TTL = Duration.ofMinutes(1);

    private final Db db;

    // usr.id -> сотрудник; отключённых и несуществующих в кэше нет
    private final Cache<Long, CurrentUser> cache = Caffeine.newBuilder()
            .expireAfterWrite(CACHE_TTL)
            .maximumSize(10_000)
            .build();

    public CurrentUserService(Db db) {
        this.db = db;
    }

    /**
     * @return текущий сотрудник; нет входа - ошибка 401
     */
    public CurrentUser get() {
        CurrentUser user = find();
        if (user == null) {
            throw ApiException.unauthorized("Требуется вход");
        }
        return user;
    }

    /**
     * @return текущий сотрудник; null - нет входа
     */
    public CurrentUser find() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof CurrentUser user ? user : null;
    }

    /**
     * Сделать сотрудника текущим в потоке: новый SecurityContext с его Authentication.
     *
     * @return SecurityContext с сотрудником - его сохраняют в сеанс при входе
     * @throws ApiException 401 - сотрудника нет или он отключён
     */
    public SecurityContext set(long usrId) {
        CurrentUser user = load(usrId);
        if (user == null) {
            throw ApiException.unauthorized("Учётная запись отключена");
        }
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication(user));
        SecurityContextHolder.setContext(context);
        return context;
    }

    /**
     * Убрать сотрудника из потока. Кэш не трогает: сотрудник остаётся в кэше для следующих запросов.
     */
    public void clear() {
        SecurityContextHolder.clearContext();
    }

    /**
     * Выполнить action от имени сотрудника и вернуть прежнего текущего сотрудника потока.
     */
    public <T> T runAs(long usrId, Callable<T> action) throws Exception {
        SecurityContext prev = SecurityContextHolder.getContext();
        try {
            set(usrId);
            return action.call();
        } finally {
            SecurityContextHolder.setContext(prev);
        }
    }

    /**
     * Сотрудник из кэша или из БД.
     *
     * @return null - сотрудника нет или он отключён (usr.disabled)
     */
    public CurrentUser load(long usrId) {
        return cache.get(usrId, this::loadFromDb);
    }

    /**
     * Сбросить сотрудника из кэша: после изменения его ролей, депо или отключения.
     */
    public void evict(long usrId) {
        cache.invalidate(usrId);
    }

    static Authentication authentication(CurrentUser user) {
        List<GrantedAuthority> authorities = user.roles().stream()
                .<GrantedAuthority>map(r -> new SimpleGrantedAuthority("ROLE_" + r.id()))
                .toList();
        return new UsernamePasswordAuthenticationToken(user, null, authorities);
    }

    private CurrentUser loadFromDb(long usrId) {
        try {
            DbRec usr = db.loadRec("usr", usrId);
            if (usr == null || usr.getBoolean("disabled")) {
                return null;
            }
            Map<String, Object> byUsr = Map.of("usr", usrId);
            List<CurrentUser.Role> roles = db.loadSql(CurrentUserSql.roles(), byUsr, CurrentUser.Role.class);
            DbRec relation = db.loadSqlRec(CurrentUserSql.currentRelation(), byUsr);
            CurrentUser.Trip[] trips = loadTrips(usrId);
            return new CurrentUser(usrId, usr.getString("login"), usr.getString("full_name"), roles,
                    relation == null ? null : relation.getLong("depot"),
                    relation == null ? null : relation.getLong("section"),
                    trips[0], usr.getBoolean("change_password"), trips[1]);
        } catch (Exception e) {
            throw new IllegalStateException("Не удалось загрузить сотрудника " + usrId, e);
        }
    }

    /**
     * Текущий и соседний рейсы сотрудника из рейсов, в бригаде которых он состоит. Выполняется рейс - он текущий,
     * соседнего нет. Иначе из последнего выполненного и ближайшего запланированного текущий - тот, что ближе к
     * сейчас: выполненный - по прибытию, запланированный - по плановому отправлению; второй - соседний.
     *
     * @return текущий и соседний; null вместо рейса - его нет
     */
    private CurrentUser.Trip[] loadTrips(long usrId) throws Exception {
        DbRec active = loadTripRec(usrId, TripStatus.IN_PROGRESS, "trip.planned_dt");
        if (active != null) {
            return new CurrentUser.Trip[]{trip(usrId, active), null};
        }
        DbRec next = loadTripRec(usrId, TripStatus.PLANNED, "trip.planned_dt");
        DbRec last = loadTripRec(usrId, TripStatus.DONE, CurrentUserSql.TRIP_ARRIVED + " desc nulls last");
        if (next == null || last == null) {
            DbRec only = next != null ? next : last;
            return new CurrentUser.Trip[]{only == null ? null : trip(usrId, only), null};
        }
        OffsetDateTime now = OffsetDateTime.now();
        OffsetDateTime arrived = last.getDateTimeTZ("arrived_dt");
        long toNext = Math.max(0, Duration.between(now, next.getDateTimeTZ("planned_dt")).toMinutes());
        long fromLast = arrived == null ? Long.MAX_VALUE : Math.max(0, Duration.between(arrived, now).toMinutes());
        return fromLast < toNext
                ? new CurrentUser.Trip[]{trip(usrId, last), trip(usrId, next)}
                : new CurrentUser.Trip[]{trip(usrId, next), trip(usrId, last)};
    }

    /**
     * Рейсы начальника поезда для телефона: выполняющийся, а если такого нет - последний выполненный; за ним все
     * запланированные по плановому отправлению. Читаются из БД при каждом вызове.
     */
    public List<CurrentUser.Trip> lnpTrips(long usrId) throws Exception {
        List<DbRec> recs = new ArrayList<>(loadLnpTripRecs(usrId, TripStatus.IN_PROGRESS, "trip.planned_dt"));
        if (recs.isEmpty()) {
            loadLnpTripRecs(usrId, TripStatus.DONE, CurrentUserSql.TRIP_ARRIVED + " desc nulls last").stream()
                    .findFirst().ifPresent(recs::add);
        }
        recs.addAll(loadLnpTripRecs(usrId, TripStatus.PLANNED, "trip.planned_dt"));
        List<CurrentUser.Trip> res = new ArrayList<>();
        for (DbRec rec : recs) {
            res.add(trip(usrId, rec));
        }
        return res;
    }

    private List<DbRec> loadLnpTripRecs(long usrId, long status, String order) throws Exception {
        return db.loadSql(CurrentUserSql.dutyTrips(order),
                Map.of("usr", usrId, "status", status, "duty", CrewDuty.LNP));
    }

    private DbRec loadTripRec(long usrId, long status, String order) throws Exception {
        return db.loadSqlRec(CurrentUserSql.trip(order), Map.of("usr", usrId, "status", status));
    }

    /**
     * Рейс из строки запроса. Вагоны сотрудника - за которые он отвечает на рейс в журнале ответственных.
     */
    private CurrentUser.Trip trip(long usrId, DbRec trip) throws Exception {
        List<Long> wagons = new ArrayList<>();
        List<String> numbers = new ArrayList<>();
        Map<String, Object> params = TripLayerSql.params();
        params.put("usr", usrId);
        params.put("trip", trip.getLong("id"));
        for (DbRec r : db.loadSql(CurrentUserSql.tripWagons(), params)) {
            if (!wagons.contains(r.getLong("wagon"))) {
                wagons.add(r.getLong("wagon"));
                numbers.add(r.getString("number"));
            }
        }
        List<DbRec> active = db.loadSql(CurrentUserSql.tripRoutes(),
                Map.of("trip", trip.getLong("id"), "cancelled", TripStatus.CANCELLED));
        // у отменённого рейса все маршруты отменены: показываются они
        List<DbRec> routes = !active.isEmpty() ? active
                : db.loadSql(CurrentUserSql.tripRoutes(), Map.of("trip", trip.getLong("id"), "cancelled", -1L));
        // текущий маршрут рейса: выполняется, иначе первый в плане, иначе последний
        DbRec cur = routes.stream().filter(r -> r.getLong("trip_status_type") == TripStatus.IN_PROGRESS).findFirst()
                .or(() -> routes.stream().filter(r -> r.getLong("trip_status_type") == TripStatus.PLANNED).findFirst())
                .orElse(routes.get(routes.size() - 1));
        OffsetDateTime departed = cur.get("departed_dt") == null ? null : cur.getDateTimeTZ("departed_dt");
        return new CurrentUser.Trip(trip.getLong("id"), cur.getLong("id"),
                String.join(" → ", routes.stream().map(r -> r.getString("route_number")).toList()),
                cur.getString("name"), trip.getLong("trip_status_type"),
                departed != null ? departed : cur.getDateTimeTZ("planned_dt"), cur.getDateTimeTZ("arrival"),
                trip.getLong("crew_duty_type"), wagons, numbers, cur.getDateTimeTZ("planned_dt"), departed,
                cur.get("arrived_dt") == null ? null : cur.getDateTimeTZ("arrived_dt"),
                cur.get("departure_marked_dt") == null ? null : cur.getDateTimeTZ("departure_marked_dt"),
                cur.get("arrival_marked_dt") == null ? null : cur.getDateTimeTZ("arrival_marked_dt"));
    }

}
