package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kiscore.utils.UtDb;
import kz.kis.kisdbtools.repository.Db;
import kz.kis.kisdbtools.repository.DbRecMapper;
import kz.zhsr.app.auth.CurrentUser;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.constants.CrewDuty;
import kz.zhsr.app.constants.RoleType;
import kz.zhsr.app.constants.TripReadyRole;
import kz.zhsr.app.constants.TripStatus;
import kz.zhsr.app.dto.common.ListSort;
import kz.zhsr.app.dto.trip.TripFilter;
import kz.zhsr.app.dto.trip.TripReady;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Готовность рейса с точки зрения ролей (trip_ready): роли {@link TripReadyRole#ORDER} отмечают рейс готовым и
 * отменяют отметку. Запись действует с dbeg по dend (не включая); dend пуст - текущая запись; отметка и отмена
 * закрывают текущую запись роли и открывают новую. Права и состояние рейса проверяет {@link TripService#markReady}.
 */
@Service
public class TripReadyService {

    private final Db db;
    private final CurrentUserService currentUserService;
    private final Visibility visibility;

    public TripReadyService(Db db, CurrentUserService currentUserService, Visibility visibility) {
        this.db = db;
        this.currentUserService = currentUserService;
        this.visibility = visibility;
    }

    /** Текущие отметки рейса, по времени. */
    public List<TripReady> current(long trip) throws Exception {
        return DbRecMapper.toList(db.loadSql(TripReadySql.current(), Map.of("trips", List.of(trip))), TripReady.class);
    }

    /** Роли, отметившие рейсы готовыми: рейс - роли; рейса без отметок «готов» в ответе нет. */
    public Map<Long, Set<Long>> readyRoles(List<Long> trips) throws Exception {
        Map<Long, Set<Long>> res = new HashMap<>();
        if (trips.isEmpty()) {
            return res;
        }
        for (DbRec r : db.loadSql(TripReadySql.current(), Map.of("trips", trips))) {
            if (r.getBoolean("ready")) {
                res.computeIfAbsent(r.getLong("trip"), k -> new HashSet<>()).add(r.getLong("role_type"));
            }
        }
        return res;
    }

    /** Записать отметку роли: текущая запись роли закрывается, открывается новая временем сейчас. */
    void save(long trip, long role, long usr, boolean ready) throws Exception {
        OffsetDateTime now = OffsetDateTime.now();
        db.execSql(TripReadySql.closeCurrent(), Map.of("trip", trip, "role", role, "time", now));
        db.insertRec("trip_ready", Map.of("trip", trip, "role_type", role, "usr", usr, "ready", ready, "dbeg", now));
    }

    /**
     * Сколько рейсов ждут отметки вошедшего сотрудника (счётчик пункта меню «Рейсы»): видимые ему рейсы в статусе
     * «План», у которых его роль из {@link TripReadyRole#ORDER} не отметила готовность, а все роли раньше неё по
     * порядку отметили или отметила роль после неё. Роль ЛНП - только рейсы, где сотрудник действующий начальник поезда. Рейс считается один
     * раз, сколько бы ролей сотрудника его ни ждали.
     */
    public int todoCount() throws Exception {
        CurrentUser me = currentUserService.get();
        List<Long> roles = TripReadyRole.ORDER.stream().filter(me::hasRole).toList();
        if (roles.isEmpty()) {
            return 0;
        }
        SqlQuery q = ListSql.trips(new TripFilter(null, null, null, null, null, null, null,
                List.of(TripStatus.PLANNED), null), visibility.access(me, null), new ListSort(null, false));
        List<Long> trips = List.copyOf(UtDb.<Long>uniqueValues(db.loadSql(q.sql(), q.params()), "id"));
        if (trips.isEmpty()) {
            return 0;
        }
        Map<Long, Set<Long>> ready = readyRoles(trips);
        Set<Long> chief = roles.contains(RoleType.LNP)
                ? new HashSet<>(UtDb.<Long>uniqueValues(db.loadSql(TripReadySql.chiefTrips(),
                        Map.of("trips", trips, "usr", me.id(), "duty", CrewDuty.LNP)), "trip"))
                : Set.of();
        int count = 0;
        for (long trip : trips) {
            Set<Long> marked = ready.getOrDefault(trip, Set.of());
            for (long role : roles) {
                if (role == RoleType.LNP && !chief.contains(trip)) {
                    continue;
                }
                if (awaits(marked, role)) {
                    count++;
                    break;
                }
            }
        }
        return count;
    }

    /**
     * Рейс ждёт отметки роли: роль не отметила, и либо все роли раньше неё по порядку отметили, либо отметила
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
