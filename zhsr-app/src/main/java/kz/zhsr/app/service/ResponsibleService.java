package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.ref.RefResolver;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.dto.ref.TripRef;
import kz.zhsr.app.dto.wagon.ResponsibleCandidate;
import kz.zhsr.app.constants.CategoryCode;
import kz.zhsr.core.constants.CrewDuty;
import kz.zhsr.core.constants.TripRouteWagonKind;
import kz.zhsr.core.constants.TripStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Ответственный за вагон: кого можно назначить. Для рейса (текущего или закончившегося) - бригада рейса и сотрудники
 * узла станции (станция прибытия, станция отцепки или прицепки); для передачи - сотрудники узла станции акта и
 * бригады рейсов поезда вагонов: последнего закончившегося, текущего и ближайшего. Сотрудник узла - сотрудник, чьё
 * текущее расположение (usr_location) - станция, депо или парк отстоя участка станции, а без расположения - чья принадлежность
 * (usr_relation) - место этого участка или сам участок; станция без участка - узел из одной станции. Роль не
 * важна.
 */
@Service
public class ResponsibleService {

    private final Db db;
    private final CurrentUserService currentUserService;
    private final RefResolver refResolver;
    private final SectionService sectionService;
    private final OurOrganization ourOrganization;

    public ResponsibleService(Db db, CurrentUserService currentUserService, RefResolver refResolver,
                              SectionService sectionService, OurOrganization ourOrganization) {
        this.ourOrganization = ourOrganization;
        this.db = db;
        this.currentUserService = currentUserService;
        this.refResolver = refResolver;
        this.sectionService = sectionService;
    }

    /**
     * Кого можно назначить ответственным (GET /wagons/responsibles): сначала бригада, затем сотрудники узла; по ФИО.
     *
     * @param station станция: сотрудники её узла; null - у рейса станция прибытия, иначе без них
     * @param trip    рейс: его бригада; null - без неё
     * @param wagons  id вагонов: бригады рейсов, в маршрутах рейса которых есть вагоны; пусто - без них
     */
    public List<ResponsibleCandidate> candidates(Long station, Long trip, List<Long> wagons) throws Exception {
        return candidates(station, null, trip, wagons);
    }

    /**
     * Кого можно назначить ответственным: сначала бригада, затем сотрудники узла; по ФИО.
     *
     * @param section участок: сотрудники его узла (если не задана станция); null - без них
     */
    public List<ResponsibleCandidate> candidates(Long station, Long section, Long trip, List<Long> wagons)
            throws Exception {
        return candidates(station, section, trip, wagons, true);
    }

    /**
     * @param ourOnly только сотрудники нашей организации: ответственные за вагоны вне передачи на сторону; false -
     *                любые сотрудники узла: ответственные при передаче вагонов на сторону
     */
    private List<ResponsibleCandidate> candidates(Long station, Long section, Long trip, List<Long> wagons,
                                                   boolean ourOnly) throws Exception {
        currentUserService.get();
        if (station == null && trip != null) {
            DbRec arrival = db.loadSqlRec(WagonSql.tripArrivalStation(), Map.of("trip", trip,
                    "cancelled", TripStatus.CANCELLED));
            station = arrival == null ? null : arrival.getLong("station");
        }
        Set<Long> trips = new LinkedHashSet<>();
        if (trip != null) {
            trips.add(trip);
        }
        trips.addAll(wagonTrips(wagons));

        Map<Long, ResponsibleCandidate> res = new LinkedHashMap<>();
        if (!trips.isEmpty()) {
            for (DbRec r : db.loadSql(WagonSql.crewCandidates(),
                    Map.of("trips", List.copyOf(trips), "senior", CategoryCode.SENIOR))) {
                ResponsibleCandidate c = res.computeIfAbsent(r.getLong("usr"), ResponsibleCandidate::candidate);
                // у сотрудника несколько должностей: проводник остаётся проводником - правило проводников к нему применяется
                if (c.getTrip() == null || r.getLong("crew_duty_type") == CrewDuty.CONDUCTOR) {
                    c.setTrip(new TripRef(r.getLong("trip")));
                    c.setCrewDutyType(r.getLong("crew_duty_type"));
                }
                c.setSenior(r.getBoolean("senior"));
            }
        }
        List<Long> staff = station != null ? sectionService.staff(station)
                : section != null ? sectionService.staffOfSection(section) : List.of();
        if (ourOnly && !staff.isEmpty()) {
            staff = db.loadList("usr", Map.of("id", staff)).stream()
                    .filter(u -> ourOrganization.isOurs(u.getLong("organization"))).map(u -> u.getLong("id")).toList();
        }
        for (Long usr : staff) {
            res.computeIfAbsent(usr, ResponsibleCandidate::candidate).setDepotStaff(true);
        }
        List<ResponsibleCandidate> list = new ArrayList<>(res.values());
        refResolver.resolve(list);
        refResolver.resolve(list.stream().map(ResponsibleCandidate::getTrip).filter(Objects::nonNull).toList());
        list.sort(Comparator.comparing((ResponsibleCandidate c) -> c.getTrip() == null)
                .thenComparing(c -> c.getName() == null ? "" : c.getName()));
        return list;
    }

    /**
     * Ответственные за вагоны вне передачи на сторону - только сотрудники нашей организации.
     *
     * @throws ApiException 400 - есть сотрудник другой организации
     */
    private void requireOurs(List<Long> usrs) throws Exception {
        for (DbRec u : db.loadList("usr", Map.of("id", usrs))) {
            if (!ourOrganization.isOurs(u.getLong("organization"))) {
                throw ApiException.badRequest("Ответственным за вагон вне передачи на сторону назначают только сотрудников нашей организации");
            }
        }
    }

    /**
     * Проверить выбранных ответственных за вагоны передачи в участке section.
     *
     * @throws ApiException 400 - сотрудника нельзя назначить
     */
    public void checkInSection(List<Long> usrs, Long section, List<Long> wagons) throws Exception {
        if (usrs == null || usrs.isEmpty()) {
            return;
        }
        Set<Long> allowed = new HashSet<>();
        candidates(null, section, null, wagons, false).forEach(u -> allowed.add(u.getId()));
        if (!allowed.containsAll(usrs)) {
            throw ApiException.badRequest("Этого сотрудника нельзя назначить ответственным за вагон");
        }
    }

    /**
     * Проверить выбранных ответственных: все среди тех, кого можно назначить.
     *
     * @param usrs ответственные; пусто или null - не назначены, проверять нечего
     * @throws ApiException 400 - сотрудника нельзя назначить
     */
    public void check(List<Long> usrs, Long station, Long trip) throws Exception {
        check(usrs, station, trip, List.of());
    }

    /**
     * Проверить выбранных ответственных за вагоны передачи: все среди тех, кого можно назначить.
     *
     * @param usrs   ответственные; пусто или null - не назначены, проверять нечего
     * @param wagons id вагонов
     * @throws ApiException 400 - сотрудника нельзя назначить
     */
    public void check(List<Long> usrs, Long station, Long trip, List<Long> wagons) throws Exception {
        if (usrs == null || usrs.isEmpty()) {
            return;
        }
        requireOurs(usrs);
        Set<Long> allowed = new HashSet<>();
        candidates(station, trip, wagons).forEach(u -> allowed.add(u.getId()));
        if (!allowed.containsAll(usrs)) {
            throw ApiException.badRequest("Этого сотрудника нельзя назначить ответственным за вагон");
        }
    }

    /**
     * Рейсы вагонов: рейсы в статусе «план» и «выполняется», в маршрутах рейса которых вагоны есть по плану или по
     * факту, и рейс последнего выполненного маршрута рейса вагонов.
     */
    private List<Long> wagonTrips(List<Long> wagons) throws Exception {
        if (wagons == null || wagons.isEmpty()) {
            return List.of();
        }
        List<Long> res = new ArrayList<>();
        for (DbRec r : db.loadSql(WagonSql.activeWagonTrips(), Map.of("wagons", wagons,
                "active", List.of(TripStatus.PLANNED, TripStatus.IN_PROGRESS)))) {
            res.add(r.getLong("trip"));
        }
        DbRec done = db.loadSqlRec(WagonSql.lastDoneWagonTrip(), Map.of("wagons", wagons,
                "fact", TripRouteWagonKind.FACT, "done", TripStatus.DONE));
        if (done != null) {
            res.add(done.getLong("trip"));
        }
        return res;
    }

}
