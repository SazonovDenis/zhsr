package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.ref.RefResolver;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.dto.ref.TripRef;
import kz.zhsr.app.dto.wagon.ResponsibleCandidate;
import kz.zhsr.core.constants.ConductorCategory;
import kz.zhsr.core.constants.CrewDuty;
import kz.zhsr.core.constants.TrainWagonKind;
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
 * текущее расположение (usr_location) - станция участка станции, а без расположения - чья принадлежность
 * (usr_relation) - депо на станции участка или сам участок; станция без участка - узел из одной станции. Роль не
 * важна.
 */
@Service
public class ResponsibleService {

    private final Db db;
    private final CurrentUserService currentUserService;
    private final RefResolver refResolver;
    private final SectionService sectionService;

    public ResponsibleService(Db db, CurrentUserService currentUserService, RefResolver refResolver,
                              SectionService sectionService) {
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
     * @param wagons  id вагонов: бригады рейсов поезда вагонов; пусто - без них
     */
    public List<ResponsibleCandidate> candidates(Long station, Long trip, List<Long> wagons) throws Exception {
        currentUserService.get();
        if (station == null && trip != null) {
            DbRec arrival = db.loadSqlRec(WagonSql.tripArrivalStation(), Map.of("trip", trip));
            station = arrival == null ? null : arrival.getLong("station");
        }
        Set<Long> trips = new LinkedHashSet<>();
        if (trip != null) {
            trips.add(trip);
        }
        trips.addAll(trainTrips(wagons));

        Map<Long, ResponsibleCandidate> res = new LinkedHashMap<>();
        if (!trips.isEmpty()) {
            for (DbRec r : db.loadSql(WagonSql.crewCandidates(),
                    Map.of("trips", List.copyOf(trips), "senior", ConductorCategory.SENIOR))) {
                ResponsibleCandidate c = res.computeIfAbsent(r.getLong("usr"), ResponsibleCandidate::candidate);
                // у сотрудника несколько должностей: проводник остаётся проводником - правило проводников к нему применяется
                if (c.getTrip() == null || r.getLong("crew_duty_type") == CrewDuty.CONDUCTOR) {
                    c.setTrip(new TripRef(r.getLong("trip")));
                    c.setCrewDutyType(r.getLong("crew_duty_type"));
                }
                c.setSenior(r.getBoolean("senior"));
            }
        }
        if (station != null) {
            for (Long usr : sectionService.staff(station)) {
                res.computeIfAbsent(usr, ResponsibleCandidate::candidate).setDepotStaff(true);
            }
        }
        List<ResponsibleCandidate> list = new ArrayList<>(res.values());
        refResolver.resolve(list);
        refResolver.resolve(list.stream().map(ResponsibleCandidate::getTrip).filter(Objects::nonNull).toList());
        list.sort(Comparator.comparing((ResponsibleCandidate c) -> c.getTrip() == null)
                .thenComparing(c -> c.getName() == null ? "" : c.getName()));
        return list;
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
        Set<Long> allowed = new HashSet<>();
        candidates(station, trip, wagons).forEach(u -> allowed.add(u.getId()));
        if (!allowed.containsAll(usrs)) {
            throw ApiException.badRequest("Этого сотрудника нельзя назначить ответственным за вагон");
        }
    }

    /**
     * Рейсы поездов вагонов: у каждого поезда - последний закончившийся, выполняющийся и ближайший запланированный.
     */
    private List<Long> trainTrips(List<Long> wagons) throws Exception {
        if (wagons == null || wagons.isEmpty()) {
            return List.of();
        }
        List<Long> res = new ArrayList<>();
        for (DbRec train : db.loadSql(WagonSql.currentTrainsOf(), Map.of("wagons", wagons,
                "fact", TrainWagonKind.FACT))) {
            List<DbRec> trips = db.loadList("trip", Map.of("train", train.getLong("train"), "trip_status_type",
                    List.of(TripStatus.PLANNED, TripStatus.IN_PROGRESS, TripStatus.DONE)));
            trips.stream().filter(t -> t.getLong("trip_status_type") == TripStatus.IN_PROGRESS)
                    .forEach(t -> res.add(t.getLong("id")));
            trips.stream().filter(t -> t.getLong("trip_status_type") == TripStatus.DONE && t.get("arrived_dt") != null)
                    .max(Comparator.comparing(t -> t.getDateTimeTZ("arrived_dt")))
                    .ifPresent(t -> res.add(t.getLong("id")));
            trips.stream().filter(t -> t.getLong("trip_status_type") == TripStatus.PLANNED)
                    .min(Comparator.comparing(t -> t.getDateTimeTZ("planned_dt")))
                    .ifPresent(t -> res.add(t.getLong("id")));
        }
        return res;
    }

}
