package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kiscore.utils.UtDb;
import kz.kis.kisdbtools.repository.Db;
import kz.kis.kisdbtools.repository.DbRecMapper;
import kz.zhsr.app.auth.CurrentUser;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.constants.TripReadyRole;
import kz.zhsr.app.dto.common.ListSort;
import kz.zhsr.app.dto.trip.TripFilter;
import kz.zhsr.app.dto.trip.TripReady;
import kz.zhsr.app.service.telegram.TgNotify;
import kz.zhsr.core.constants.CrewDuty;
import kz.zhsr.core.constants.RoleType;
import kz.zhsr.core.constants.TripStatus;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Готовность маршрута рейса с точки зрения ролей (trip_route_ready): роли {@link TripReadyRole#ORDER} отмечают маршрут
 * рейса готовым и отменяют отметку. Запись действует с dbeg по dend (не включая); dend пуст - текущая запись; отметка
 * и отмена закрывают текущую запись роли и открывают новую. Права и состояние маршрута рейса проверяет
 * {@link TripService#markReady}.
 */
@Service
public class TripReadyService {

    private final Db db;
    private final CurrentUserService currentUserService;
    private final Visibility visibility;
    private final TgNotify tgNotify;

    public TripReadyService(Db db, CurrentUserService currentUserService, Visibility visibility, TgNotify tgNotify) {
        this.db = db;
        this.currentUserService = currentUserService;
        this.visibility = visibility;
        this.tgNotify = tgNotify;
    }

    /** Текущие отметки маршрута рейса, по времени. */
    public List<TripReady> current(long tripRoute) throws Exception {
        return DbRecMapper.toList(db.loadSql(TripReadySql.current(), Map.of("tripRoutes", List.of(tripRoute))),
                TripReady.class);
    }

    /**
     * Роли, отметившие маршруты рейса готовыми: маршрут рейса - роли; маршрута рейса без отметок «готов» в ответе нет.
     */
    public Map<Long, Set<Long>> readyRoles(List<Long> tripRoutes) throws Exception {
        Map<Long, Set<Long>> res = new HashMap<>();
        if (tripRoutes.isEmpty()) {
            return res;
        }
        for (DbRec r : db.loadSql(TripReadySql.current(), Map.of("tripRoutes", tripRoutes))) {
            if (r.getBoolean("ready")) {
                res.computeIfAbsent(r.getLong("trip_route"), k -> new HashSet<>()).add(r.getLong("role_type"));
            }
        }
        return res;
    }

    /**
     * Записать отметку роли: текущая запись роли закрывается, открывается новая временем сейчас. Роли, отметки которых
     * маршрут рейса начал ждать, получают сообщение в Telegram ({@link TgNotify#tripReadyWait}).
     */
    void save(long tripRoute, long role, long usr, boolean ready) throws Exception {
        OffsetDateTime now = OffsetDateTime.now();
        Set<Long> before = readyRoles(List.of(tripRoute)).getOrDefault(tripRoute, Set.of());
        Map<String, Object> current = new HashMap<>();
        current.put("trip_route", tripRoute);
        current.put("role_type", role);
        current.put("dend", null);
        db.updateRec("trip_route_ready", Map.of("dend", now), current);
        db.insertRec("trip_route_ready", Map.of("trip_route", tripRoute, "role_type", role, "usr", usr,
                "ready", ready, "dbeg", now));
        Set<Long> after = new HashSet<>(before);
        if (ready) {
            after.add(role);
        } else {
            after.remove(role);
        }
        List<Long> waitedBefore = awaited(before);
        List<Long> started = awaited(after).stream().filter(r -> !waitedBefore.contains(r)).toList();
        tgNotify.tripReadyWait(tripRoute, started, usr, now);
    }

    /**
     * Новый маршрут рейса: ждёт отметки первых по порядку ролей (формирования - планировщика вагонов), они получают
     * сообщение в Telegram.
     *
     * @param by кто создал маршрут рейса
     */
    void created(long tripRoute, long by) throws Exception {
        tgNotify.tripReadyWait(tripRoute, awaited(Set.of()), by, OffsetDateTime.now());
    }

    /** Роли, отметки которых ждёт рейс с отметками marked ({@link #awaits}), по порядку {@link TripReadyRole#ORDER}. */
    static List<Long> awaited(Set<Long> marked) {
        return TripReadyRole.ORDER.stream().filter(role -> awaits(marked, role)).toList();
    }

    /**
     * Сколько рейсов ждут отметки вошедшего сотрудника (счётчик пункта меню «Рейсы»): видимые ему рейсы с маршрутом
     * рейса в статусе «План», у которого его роль из {@link TripReadyRole#ORDER} не отметила готовность, а все роли
     * раньше неё по порядку отметили или отметила роль после неё. Роль ЛНП - только рейсы, где сотрудник действующий
     * ЛНП. Рейс считается один раз, сколько бы ролей сотрудника и маршрутов рейса его ни ждали.
     */
    public int todoCount() throws Exception {
        CurrentUser me = currentUserService.get();
        List<Long> roles = TripReadyRole.ORDER.stream().filter(me::hasRole).toList();
        if (roles.isEmpty()) {
            return 0;
        }
        SqlQuery q = ListSql.trips(new TripFilter(null, null, null, null, null, null,
                List.of(TripStatus.PLANNED, TripStatus.IN_PROGRESS), null), visibility.access(me, null),
                new ListSort(null, false));
        List<Long> trips = List.copyOf(UtDb.<Long>uniqueValues(db.loadSql(q.sql(), q.params()), "id"));
        if (trips.isEmpty()) {
            return 0;
        }
        Map<Long, List<DbRec>> routes = UtDb.collectGroupBy_records(db.loadSql(TripReadySql.plannedRoutes(),
                Map.of("trips", trips, "planned", TripStatus.PLANNED)), "trip");
        Map<Long, Set<Long>> ready = readyRoles(routes.values().stream().flatMap(List::stream)
                .map(r -> r.getLong("id")).toList());
        Set<Long> chief = roles.contains(RoleType.LNP)
                ? new HashSet<>(UtDb.<Long>uniqueValues(db.loadSql(TripReadySql.chiefTrips(),
                        Map.of("trips", trips, "usr", me.id(), "duty", CrewDuty.LNP)), "trip"))
                : Set.of();
        int count = 0;
        for (long trip : trips) {
            if (waits(routes.getOrDefault(trip, List.of()), ready, roles, chief.contains(trip))) {
                count++;
            }
        }
        return count;
    }

    /** Какой-нибудь маршрут рейса из routes ждёт отметки одной из ролей roles; ЛНП - если сотрудник ЛНП рейса. */
    private static boolean waits(List<DbRec> routes, Map<Long, Set<Long>> ready, List<Long> roles, boolean chief) {
        for (DbRec r : routes) {
            Set<Long> marked = ready.getOrDefault(r.getLong("id"), Set.of());
            for (long role : roles) {
                if ((role != RoleType.LNP || chief) && awaits(marked, role)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Маршрут рейса ждёт отметки роли: роль не отметила, и либо все роли раньше неё по порядку отметили, либо отметила
     * какая-нибудь роль после неё.
     */
    private static boolean awaits(Set<Long> marked, long role) {
        if (marked.contains(role)) {
            return false;
        }
        int pos = TripReadyRole.ORDER.indexOf(role);
        List<Long> before = TripReadyRole.ORDER.subList(0, pos);
        List<Long> after = TripReadyRole.ORDER.subList(pos + 1, TripReadyRole.ORDER.size());
        return marked.containsAll(before) || after.stream().anyMatch(marked::contains);
    }
}
