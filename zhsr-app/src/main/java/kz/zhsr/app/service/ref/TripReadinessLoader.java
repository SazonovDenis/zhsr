package kz.zhsr.app.service.ref;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kiscore.utils.UtCnv;
import kz.kis.kiscore.utils.UtDb;
import kz.kis.kisdbtools.ref.RefLoader;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.constants.CategoryCode;
import kz.zhsr.app.constants.CheckObject;
import kz.zhsr.app.constants.CheckTemplateCode;
import kz.zhsr.app.constants.TrainWagonChangeType;
import kz.zhsr.app.constants.TrainWagonPlanStatus;
import kz.zhsr.app.dto.ref.UserRef;
import kz.zhsr.app.dto.request.WagonRequestCount;
import kz.zhsr.app.dto.train.PlanProblem;
import kz.zhsr.app.dto.train.WagonProblem;
import kz.zhsr.app.dto.trip.TripCrew;
import kz.zhsr.app.dto.trip.TripReadiness;
import kz.zhsr.app.service.RouteService;
import kz.zhsr.app.service.TagSql;
import kz.zhsr.app.service.TrainJournalStore;
import kz.zhsr.app.service.TripLayerSql;
import kz.zhsr.app.service.TripNorm;
import kz.zhsr.app.service.TripReadyService;
import kz.zhsr.app.service.TripService;
import kz.zhsr.app.service.WagonProblems;
import kz.zhsr.app.service.request.WagonRequests;
import kz.zhsr.core.constants.CrewDuty;
import kz.zhsr.core.constants.LocationType;
import kz.zhsr.core.constants.TrainWagonKind;
import kz.zhsr.core.constants.TripStatus;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Готовность рейсов к отправлению (Ф-РЕЙ-02): поезд назначен и ожидающие планы до отправления отмечены, вагоны на
 * станции отправления, ЛНП и ПЭМ назначены, норма проводников выполнена (информационный пункт: отправление не блокирует), недостачи экипировки нет, опись проведена. У рейса в статусе «Выполняется» - те же
 * пункты по текущему состоянию: состав - текущий по факту, вагоны должны быть в рейсе, планов до отправления нет.
 * Выполненное до отправления - прицепки и отцепки фактом (и отмеченные планы, и факты без плана): вне рейса после
 * планового отправления предыдущего рейса поезда и самого рейса - не позже отправления.
 * <p>
 * Данные блока рейсов загружаются списками, без запросов на каждый рейс: рейсы, станции маршрутов, последний факт
 * поездов, состав поездов, места вагонов, ожидающие планы поездов, бригады и ответственные на рейс. Состав на
 * отправлении - записи слоя «план», действующие на момент отправления: плановое отправление, но не раньше
 * последнего факта поезда (как в TrainService.tripWagons); у выполняющегося рейса - открытые записи слоя «факт».
 */
@Component
class TripReadinessLoader extends RefLoader<TripReadiness> {

    /** Проверки члена бригады по пометкам шаблонов: пройденной считается проверка по этому рейсу. */
    private static final List<String> CREW_CODES = List.of(CheckTemplateCode.MEDICAL, CheckTemplateCode.BRIEFING);

    private final Db db;
    private final RouteService routeService;
    private final WagonProblems wagonProblems;
    private final TrainJournalStore journalStore;
    private final WagonRequests wagonRequests;
    private final TripReadyService tripReadyService;

    TripReadinessLoader(Db db, RouteService routeService, WagonProblems wagonProblems,
                        TrainJournalStore journalStore, WagonRequests wagonRequests,
                        TripReadyService tripReadyService) {
        this.tripReadyService = tripReadyService;
        this.journalStore = journalStore;
        this.wagonRequests = wagonRequests;
        this.db = db;
        this.routeService = routeService;
        this.wagonProblems = wagonProblems;
    }

    @Override
    public Class<TripReadiness> refClass() {
        return TripReadiness.class;
    }

    @Override
    protected List<DbRec> loadBlock(List<Long> ids) throws Exception {
        List<DbRec> trips = db.loadList("trip", Map.of("id", ids));
        Map<Long, Set<Long>> readyRoles = tripReadyService.readyRoles(ids);
        List<Long> trains = trips.stream().map(t -> t.getLong("train")).filter(Objects::nonNull).distinct()
                .toList();
        Map<Long, List<DbRec>> stations = routeService.stations(UtDb.<Long>uniqueValues(trips, "route"));

        // момент состава на отправлении: плановое отправление, но не раньше последнего факта поезда
        Map<Long, OffsetDateTime> lastFact = new HashMap<>();
        if (!trains.isEmpty()) {
            for (DbRec r : db.loadSql(lastFacts(), Map.of("trains", trains, "fact", TrainWagonKind.FACT))) {
                lastFact.merge(r.getLong("train"), r.getDateTimeTZ("dt"), (a, b) -> a.isAfter(b) ? a : b);
            }
        }
        Map<Long, OffsetDateTime> moments = new HashMap<>();
        List<Long> tripTrains = new ArrayList<>();
        for (DbRec t : trips) {
            Long train = t.getLong("train");
            if (train == null) {
                continue;
            }
            if (inTrip(t)) {
                tripTrains.add(train);
                continue;
            }
            OffsetDateTime planned = t.getDateTimeTZ("planned_dt");
            OffsetDateTime last = lastFact.get(train);
            moments.put(t.getLong("id"), last != null && last.isAfter(planned) ? last : planned);
        }

        Map<Long, List<DbRec>> states = Map.of();
        Map<Long, List<DbRec>> waiting = Map.of();
        Map<Long, List<DbRec>> facts = Map.of();
        if (!tripTrains.isEmpty()) {
            facts = UtDb.collectGroupBy_records(db.loadSql(openStates(), Map.of("trains", tripTrains,
                    "kind", TrainWagonKind.FACT)), "train");
        }
        if (!moments.isEmpty()) {
            OffsetDateTime from = moments.values().stream().min(Comparator.naturalOrder()).orElseThrow();
            OffsetDateTime to = moments.values().stream().max(Comparator.naturalOrder()).orElseThrow();
            states = UtDb.collectGroupBy_records(db.loadSql(planStates(), Map.of("trains", trains,
                    "kind", TrainWagonKind.PLAN, "from", from, "to", to)), "train");
            waiting = UtDb.collectGroupBy_records(db.loadSql(waitingPlans(), Map.of("trains", trains,
                    "kind", TrainWagonKind.PLAN, "waiting", TrainWagonPlanStatus.WAITING)), "train");
        }

        // едущие вагоны рейсов на отправлении (у выполняющегося - сейчас), по позиции
        Map<Long, List<DbRec>> riding = new HashMap<>();
        for (DbRec t : trips) {
            long id = t.getLong("id");
            if (inTrip(t) && t.get("train") != null) {
                riding.put(id, facts.getOrDefault(t.getLong("train"), List.of()).stream()
                        .sorted(Comparator.comparingInt(r -> r.getInt("seq")))
                        .toList());
                continue;
            }
            OffsetDateTime moment = moments.get(id);
            if (moment == null) {
                continue;
            }
            riding.put(id, states.getOrDefault(t.getLong("train"), List.of()).stream()
                    .filter(r -> !r.getDateTimeTZ("dbeg").isAfter(moment)
                            && (r.get("dend") == null || r.getDateTimeTZ("dend").isAfter(moment)))
                    .sorted(Comparator.comparingInt(r -> r.getInt("seq")))
                    .toList());
        }
        Map<Long, DbRec> wagons = new HashMap<>();
        List<Long> wagonIds = riding.values().stream().flatMap(List::stream).map(r -> r.getLong("wagon")).distinct()
                .toList();
        if (!wagonIds.isEmpty()) {
            for (DbRec w : db.loadSql(wagonPlaces(), Map.of("wagons", wagonIds))) {
                wagons.put(w.getLong("wagon"), w);
            }
        }

        // недостача по последним описям едущих вагонов: вагон -> позиции шаблонов
        Map<Long, Set<Long>> shortages = new HashMap<>();
        if (!wagonIds.isEmpty()) {
            for (DbRec r : db.loadSql(equipShortages(),
                    Map.of("wagons", wagonIds, "code", CheckTemplateCode.EQUIPMENT))) {
                shortages.computeIfAbsent(r.getLong("wagon"), k -> new HashSet<>())
                        .add(r.getLong("check_list_template_item"));
            }
        }

        // незакрытые заявки едущих вагонов
        Map<Long, WagonRequestCount> requests = new HashMap<>();
        for (WagonRequestCount c : wagonRequests.openCounts(wagonIds)) {
            requests.put(c.getWagon(), c);
        }

        // проверки бригады: рейс -> пометка -> сотрудники с чек-листом по этому рейсу; чек-лист без сотрудника -
        // проверка рейса целиком (null среди сотрудников)
        Map<Long, Map<String, Set<Long>>> crewChecked = new HashMap<>();
        Map<Long, Map<String, OffsetDateTime>> crewCheckedDt = new HashMap<>();
        for (DbRec r : db.loadSql(crewChecks(), Map.of("trips", ids, "medical", CheckTemplateCode.MEDICAL,
                "briefing", CheckTemplateCode.BRIEFING))) {
            // у шаблона может быть несколько пометок: чек-лист засчитывается по каждой пометке проверки бригады
            for (String code : CREW_CODES) {
                if (!CheckTemplateCode.has(r.getString("code"), code)) {
                    continue;
                }
                crewChecked.computeIfAbsent(r.getLong("trip"), k -> new HashMap<>())
                        .computeIfAbsent(code, k -> new HashSet<>()).add(r.getLong("usr"));
                crewCheckedDt.computeIfAbsent(r.getLong("trip"), k -> new HashMap<>())
                        .merge(code, r.getDateTimeTZ("dt"), (a, b) -> a.isAfter(b) ? a : b);
            }
        }
        // пометки, шаблон которых сейчас проверяет рейс целиком: первый включённый шаблон с пометкой по порядку
        List<String> tripCodes = new ArrayList<>();
        Set<String> seenCodes = new HashSet<>();
        for (DbRec r : db.loadSql(crewTemplates(), Map.of("medical", CheckTemplateCode.MEDICAL,
                "briefing", CheckTemplateCode.BRIEFING))) {
            for (String code : CREW_CODES) {
                if (CheckTemplateCode.has(r.getString("code"), code) && seenCodes.add(code)
                    && r.getInt("check_object") == CheckObject.TRIP) {
                    tripCodes.add(code);
                }
            }
        }

        // вагоны, у которых описей не было вовсе
        Set<Long> listed = new HashSet<>();
        if (!wagonIds.isEmpty()) {
            for (DbRec r : db.loadSql(listedWagons(),
                    Map.of("wagons", wagonIds, "code", CheckTemplateCode.EQUIPMENT))) {
                listed.add(r.getLong("wagon"));
            }
        }

        // факты поездов и рейсы поездов: выполненное до отправления рейса - факты вне рейса после планового
        // отправления предыдущего рейса поезда и факты самого рейса до его отправления
        Map<Long, List<DbRec>> trainFacts = Map.of();
        Map<Long, List<DbRec>> trainTrips = Map.of();
        if (!trains.isEmpty()) {
            trainFacts = UtDb.collectGroupBy_records(db.loadSql(trainFacts(), Map.of("trains", trains,
                    "fact", TrainWagonKind.FACT)), "train");
            trainTrips = UtDb.collectGroupBy_records(db.loadSql(trainTrips(), Map.of("trains", trains,
                    "cancelled", TripStatus.CANCELLED)), "train");
        }
        Map<Long, List<DbRec>> crew = UtDb.collectGroupBy_records(db.loadSql(crew(),
                Map.of("trips", ids, "senior", CategoryCode.SENIOR)), "trip");
        Map<String, Object> params = TripLayerSql.params();
        params.put("trips", ids);
        Map<Long, List<DbRec>> responsibles = UtDb.collectGroupBy_records(db.loadSql(crewWagons(), params), "id");

        Map<Long, List<WagonProblem>> problems = problems(trips, stations, moments, riding, trains);

        List<DbRec> res = new ArrayList<>();
        for (DbRec t : trips) {
            long id = t.getLong("id");
            List<DbRec> points = stations.getOrDefault(t.getLong("route"), List.of()).stream()
                    .filter(rs -> rs.getBoolean("have_stop")).toList();
            DbRec departure = points.isEmpty() ? null : points.get(0);

            List<TripCrew.Wagon> composition = new ArrayList<>();
            for (DbRec r : riding.getOrDefault(id, List.of())) {
                DbRec w = wagons.get(r.getLong("wagon"));
                TripCrew.Wagon wagon = new TripCrew.Wagon();
                wagon.setWagon(r.getLong("wagon"));
                wagon.setNumber(w.getString("number"));
                wagon.setLocationType(w.getLong("location_type"));
                wagon.setPlace(w.getLong("place"));
                wagon.setPassenger(!TripService.NOT_PASSENGER.contains(w.getString("code")));
                wagon.setSeq(r.getInt("seq"));
                wagon.setRiding(true);
                composition.add(wagon);
            }
            Set<Long> ridingIds = composition.stream().map(TripCrew.Wagon::getWagon).collect(Collectors.toSet());

            // вагоны сотрудников - ответственные на рейс у вагонов, которые едут в поезде
            Map<Long, List<String>> usrWagons = new HashMap<>();
            for (DbRec r : responsibles.getOrDefault(id, List.of())) {
                if (ridingIds.contains(r.getLong("wagon"))) {
                    usrWagons.computeIfAbsent(r.getLong("usr"), k -> new ArrayList<>()).add(r.getString("number"));
                }
            }
            Map<String, TripCrew.Member> members = new LinkedHashMap<>();
            Map<Long, String> usrNames = new HashMap<>();
            // должности с отметкой «не требуется» - строки бригады без сотрудника
            Set<Long> notRequired = new HashSet<>();
            for (DbRec r : crew.getOrDefault(id, List.of())) {
                if (r.getLong("usr") == null) {
                    notRequired.add(r.getLong("crew_duty_type"));
                    continue;
                }
                usrNames.putIfAbsent(r.getLong("usr"), r.getString("name"));
                TripCrew.Member m = new TripCrew.Member();
                m.setUsr(new UserRef(r.getLong("usr")));
                m.setCrewDutyType(r.getLong("crew_duty_type"));
                m.setSenior(r.getBoolean("senior"));
                m.setWagons(usrWagons.getOrDefault(r.getLong("usr"), List.of()));
                members.putIfAbsent(r.getLong("usr") + ":" + r.getLong("crew_duty_type"), m);
            }

            Long train = t.getLong("train");
            List<String> pending = new ArrayList<>();
            if (train != null && departure != null && !inTrip(t)) {
                OffsetDateTime planned = t.getDateTimeTZ("planned_dt");
                for (DbRec c : waiting.getOrDefault(train, List.of())) {
                    Long changeTrip = c.getLong("trip");
                    boolean atDeparture = changeTrip != null && changeTrip == id
                            && c.getLong("route_station").longValue() == departure.getLong("id");
                    boolean before = changeTrip == null && !c.getDateTimeTZ("dt").isAfter(planned);
                    if ((atDeparture || before) && !pending.contains(c.getString("number"))) {
                        pending.add(c.getString("number"));
                    }
                }
            }

            // где должны быть вагоны: до отправления - на станции отправления, в пути - в этом рейсе
            long placeType = inTrip(t) ? LocationType.TRIP : LocationType.STATION;
            Long place = inTrip(t) ? Long.valueOf(id) : departure == null ? null : departure.getLong("station");
            DbRec rec = new DbRec();
            rec.put("id", id);
            rec.put("train", train != null);
            rec.put("pending", pending);
            // выполнено до отправления: факты вне рейса после планового отправления предыдущего рейса поезда и
            // факты самого рейса - не позже отправления (у выполняющегося - фактического, иначе планового)
            List<String> done = new ArrayList<>();
            if (train != null) {
                OffsetDateTime planned = t.getDateTimeTZ("planned_dt");
                OffsetDateTime until = inTrip(t) && t.get("departed_dt") != null ? t.getDateTimeTZ("departed_dt")
                        : planned;
                OffsetDateTime prev = trainTrips.getOrDefault(train, List.of()).stream()
                        .map(r -> r.getDateTimeTZ("planned_dt"))
                        .filter(dt -> dt.isBefore(planned))
                        .max(Comparator.naturalOrder()).orElse(null);
                for (DbRec c : trainFacts.getOrDefault(train, List.of())) {
                    Long changeTrip = c.getLong("trip");
                    OffsetDateTime dt = c.getDateTimeTZ("dt");
                    boolean outside = changeTrip == null && (prev == null || dt.isAfter(prev));
                    boolean own = changeTrip != null && changeTrip == id;
                    if ((outside || own) && !dt.isAfter(until) && !done.contains(c.getString("number"))) {
                        done.add(c.getString("number"));
                    }
                }
            }
            rec.put("done", done);
            rec.put("riding", composition.size());
            rec.put("problems", problems.getOrDefault(id, List.of()));
            rec.put("away", composition.stream()
                    .filter(w -> !Objects.equals(w.getLocationType(), placeType) || place == null || !place.equals(w.getPlace()))
                    .map(TripCrew.Wagon::getNumber)
                    .toList());
            rec.put("lnp", members.values().stream().anyMatch(m -> m.getCrewDutyType() == CrewDuty.LNP)
                    || notRequired.contains(CrewDuty.LNP));
            rec.put("pem", members.values().stream().anyMatch(m -> m.getCrewDutyType() == CrewDuty.PEM)
                    || notRequired.contains(CrewDuty.PEM));
            rec.put("conductors", members.values().stream().anyMatch(m -> m.getCrewDutyType() == CrewDuty.CONDUCTOR));
            // позиции с недостачей: по каждому шаблону - в последней описи каждого едущего вагона
            Set<Long> shortItems = new HashSet<>();
            for (Long wagon : ridingIds) {
                shortItems.addAll(shortages.getOrDefault(wagon, Set.of()));
            }
            rec.put("equip_shortage", shortItems.size());
            // заявки: по всем едущим вагонам рейса
            int requestOpen = 0;
            int requestCritical = 0;
            for (Long wagon : ridingIds) {
                WagonRequestCount c = requests.get(wagon);
                if (c != null) {
                    requestOpen += c.getOpenCount();
                    requestCritical += c.getCriticalCount();
                }
            }
            rec.put("request_open", requestOpen);
            rec.put("request_critical", requestCritical);
            Map<String, List<String>> crewNotChecked = new LinkedHashMap<>();
            if (!members.isEmpty()) {
                for (String code : CREW_CODES) {
                    Set<Long> checked = crewChecked.getOrDefault(id, Map.of()).getOrDefault(code, Set.of());
                    // проверка рейса целиком (usr = null) проходит всей бригаде; прежние проверки сотрудников
                    // остаются за ними
                    boolean tripChecked = tripCodes.contains(code) && checked.stream().anyMatch(Objects::isNull);
                    crewNotChecked.put(code, tripChecked ? List.of()
                            : members.values().stream().map(m -> m.getUsr().getId()).distinct()
                            .filter(usr -> !checked.contains(usr)).map(usrNames::get).toList());
                }
            }
            rec.put("crew_not_checked", crewNotChecked);
            rec.put("crew_trip_checks", tripCodes);
            rec.put("crew_checked_dt", members.isEmpty() ? Map.of() : crewCheckedDt.getOrDefault(id, Map.of()));
            rec.put("equip_no_list", composition.stream().filter(w -> !listed.contains(w.getWagon()))
                    .map(TripCrew.Wagon::getNumber).toList());
            rec.put("norm_not_ok", TripNorm.notOk(composition, new ArrayList<>(members.values())));
            rec.put("ready_roles", List.copyOf(readyRoles.getOrDefault(id, Set.of())));
            res.add(rec);
        }
        return res;
    }

    @Override
    @SuppressWarnings("unchecked")
    protected void fill(TripReadiness ref, DbRec rec) {
        ref.setTrain(rec.getBoolean("train"));
        ref.setPending((List<String>) rec.get("pending"));
        ref.setDone((List<String>) rec.get("done"));
        ref.setRiding(rec.getInt("riding"));
        ref.setAway((List<String>) rec.get("away"));
        ref.setProblems((List<WagonProblem>) rec.get("problems"));
        ref.setLnp(rec.getBoolean("lnp"));
        ref.setPem(rec.getBoolean("pem"));
        ref.setConductors(rec.getBoolean("conductors"));
        ref.setCrewNotChecked((Map<String, List<String>>) rec.get("crew_not_checked"));
        ref.setCrewCheckedDt((Map<String, OffsetDateTime>) rec.get("crew_checked_dt"));
        ref.setCrewTripChecks((List<String>) rec.get("crew_trip_checks"));
        ref.setEquipNoList((List<String>) rec.get("equip_no_list"));
        ref.setEquipShortage(rec.getInt("equip_shortage"));
        ref.setRequestOpen(rec.getInt("request_open"));
        ref.setRequestCritical(rec.getInt("request_critical"));
        ref.setNormNotOk((List<String>) rec.get("norm_not_ok"));
        ref.setReadyRoles((List<Long>) rec.get("ready_roles"));
    }

    /** Конец потребности вагона: прибытие рейса или плановая отцепка вагона после from, если она раньше. */
    private static OffsetDateTime untilDetach(List<DbRec> detaches, long wagon, OffsetDateTime from,
                                              OffsetDateTime arrival) {
        return detaches.stream()
                .filter(d -> d.getLong("wagon") == wagon)
                .map(d -> d.getDateTimeTZ("dt"))
                .filter(dt -> dt.isAfter(from) && dt.isBefore(arrival))
                .min(Comparator.naturalOrder())
                .orElse(arrival);
    }

    /**
     * Неготовность вагонов рейсов. Вагон нужен от отправления (у выполняющегося рейса - с этого момента) до прибытия по
     * расписанию или до плановой отцепки в пути: едущий на отправлении - на станции отправления (в пути расположение не проверяется), прицепляемый
     * планом на остановке - с планового времени прицепки на станции остановки.
     */
    private Map<Long, List<WagonProblem>> problems(List<DbRec> trips, Map<Long, List<DbRec>> stations,
                                                   Map<Long, OffsetDateTime> moments,
                                                   Map<Long, List<DbRec>> riding, List<Long> trains)
            throws Exception {
        Map<Long, List<DbRec>> attaches = trains.isEmpty() ? Map.of() : UtDb.collectGroupBy_records(
                journalStore.wagonChanges(Map.of("train", trains, "kind", TrainWagonKind.PLAN,
                        "plan_status", TrainWagonPlanStatus.WAITING, "change_type", TrainWagonChangeType.ATTACH)),
                "train");
        // плановые отцепки: отцепка в пути - штатно, дальше вагон рейсу не нужен
        Map<Long, List<DbRec>> detaches = trains.isEmpty() ? Map.of() : UtDb.collectGroupBy_records(
                journalStore.wagonChanges(Map.of("train", trains, "kind", TrainWagonKind.PLAN,
                        "plan_status", TrainWagonPlanStatus.WAITING, "change_type", TrainWagonChangeType.DETACH)),
                "train");
        OffsetDateTime now = OffsetDateTime.now();
        List<WagonProblems.Need> needs = new ArrayList<>();
        List<Long> needTrips = new ArrayList<>();
        for (DbRec t : trips) {
            long id = t.getLong("id");
            Long train = t.getLong("train");
            List<DbRec> route = stations.getOrDefault(t.getLong("route"), List.of());
            List<DbRec> points = route.stream().filter(rs -> rs.getBoolean("have_stop")).toList();
            if (train == null || points.isEmpty()) {
                continue;
            }
            boolean inTrip = inTrip(t);
            OffsetDateTime from = inTrip ? now : moments.get(id);
            DbRec first = points.get(0);
            DbRec last = points.get(points.size() - 1);
            int minutes = (int) (UtCnv.toLong(last.get("arrival_min")) - UtCnv.toLong(first.get("departure_min")));
            OffsetDateTime arrival = t.getDateTimeTZ("planned_dt").plusMinutes(minutes);
            OffsetDateTime to = arrival.isAfter(from) ? arrival : from.plusMinutes(1);
            Long departure = inTrip ? null : first.getLong("station");
            for (DbRec r : riding.getOrDefault(id, List.of())) {
                needs.add(new WagonProblems.Need(r.getLong("wagon"), train, departure, from,
                        untilDetach(detaches.getOrDefault(train, List.of()), r.getLong("wagon"), from, to)));
                needTrips.add(id);
            }
            for (DbRec c : attaches.getOrDefault(train, List.of())) {
                Long changeTrip = c.getLong("trip");
                if (changeTrip == null || changeTrip != id
                        || (!inTrip && c.getLong("route_station").longValue() == first.getLong("id"))) {
                    continue;
                }
                OffsetDateTime dt = c.getDateTimeTZ("dt");
                needs.add(new WagonProblems.Need(c.getLong("wagon"), train, c.getLong("station"), dt,
                        untilDetach(detaches.getOrDefault(train, List.of()), c.getLong("wagon"), dt,
                                to.isAfter(dt) ? to : dt.plusMinutes(1))));
                needTrips.add(id);
            }
        }
        Map<Long, List<WagonProblem>> res = new HashMap<>();
        List<List<WagonProblem>> found = wagonProblems.find(needs);
        for (int i = 0; i < needs.size(); i++) {
            if (!found.get(i).isEmpty()) {
                res.computeIfAbsent(needTrips.get(i), k -> new ArrayList<>()).addAll(found.get(i));
            }
        }
        // встречные проблемы: неотмеченный рейс забирает вагон у другого плана
        Set<Long> ids = trips.stream().map(t -> t.getLong("id")).collect(Collectors.toSet());
        for (PlanProblem row : wagonProblems.taken(needs.stream().map(WagonProblems.Need::wagon).distinct().toList())) {
            if (row.getTrip() != null && ids.contains(row.getTrip().getId())) {
                res.computeIfAbsent(row.getTrip().getId(), k -> new ArrayList<>()).addAll(row.getProblems());
            }
        }
        return res;
    }

    private static boolean inTrip(DbRec trip) {
        return trip.getLong("trip_status_type") == TripStatus.IN_PROGRESS;
    }

    /** Последний Факт журнала поездов. Параметры trains, fact. */
    private static String lastFacts() {
        return """
                select train_wagon_change.train, max(train_wagon_change.dt) as dt
                from train_wagon_change
                where train_wagon_change.train = any(:trains) and train_wagon_change.kind = :fact
                group by train_wagon_change.train
                """;
    }

    /** Записи участия поездов слоя kind, действующие в какой-то момент промежутка [from, to]. */
    private static String planStates() {
        return """
                select train_wagon.train, train_wagon.wagon, train_wagon.seq, train_wagon.dbeg, train_wagon.dend
                from train_wagon
                where train_wagon.train = any(:trains) and train_wagon.kind = :kind and train_wagon.dbeg <= :to
                  and (train_wagon.dend is null or train_wagon.dend > :from)
                """;
    }

    /** Открытые записи участия поездов слоя kind - текущий состав. Параметры trains, kind. */
    private static String openStates() {
        return """
                select train_wagon.train, train_wagon.wagon, train_wagon.seq
                from train_wagon
                where train_wagon.train = any(:trains) and train_wagon.kind = :kind and train_wagon.dend is null
                """;
    }

    /** Место вагонов: вид места и id станции, депо, парка или рейса; тип вагона - для признака «пассажирский». */
    private static String wagonPlaces() {
        return """
                select wagon_info.wagon, wagon.number, wagon_type.code, wagon_info.location_type,
                       coalesce(wagon_info.station, wagon_info.depot, wagon_info.yard, wagon_info.trip) as place
                from wagon_info
                join wagon on wagon.id = wagon_info.wagon
                join wagon_type on wagon_type.id = wagon.wagon_type
                where wagon_info.wagon = any(:wagons)
                """;
    }

    /**
     * Позиции с недостачей (число ниже нижней границы) в последней описи вагона по каждому шаблону с пометкой code:
     * вагон и позиция. Параметры wagons, code.
     */
    private static String equipShortages() {
        return """
                select check_list.wagon, check_list_value.check_list_template_item
                from check_list_value
                join check_list on check_list.id = check_list_value.check_list
                join check_list_template on check_list_template.id = check_list.check_list_template
                where check_list.wagon = any(:wagons) and """ + TagSql.has("check_list_template.code", "code") + """
                  and check_list_value.value_number is not null and check_list_value.num_min is not null
                  and check_list_value.value_number < check_list_value.num_min
                  and check_list.id = (select last.id from check_list as last
                                       where last.wagon = check_list.wagon
                                         and last.check_list_template = check_list.check_list_template
                                       order by last.completed_dt desc, last.id desc
                                       limit 1)
                """;
    }

    /**
     * Включённые шаблоны с пометкой MEDICAL или BRIEFING по порядку: пометки (code, может быть несколько через
     * запятую) и объект проверки. Параметры medical, briefing.
     */
    private static String crewTemplates() {
        return """
                select check_list_template.code, check_list_template.check_object
                from check_list_template
                where not check_list_template.disabled
                  and (""" + TagSql.has("check_list_template.code", "medical") + " or "
               + TagSql.has("check_list_template.code", "briefing") + """
                  )
                order by check_list_template.sort_order, check_list_template.id
                """;
    }

    /**
     * Сотрудники (null - проверка рейса целиком), у которых есть чек-лист по рейсу с шаблоном с пометкой MEDICAL или
     * BRIEFING, пометки шаблона (code, может быть несколько через запятую) и время последнего такого чек-листа.
     * Параметры trips, medical, briefing.
     */
    private static String crewChecks() {
        return """
                select check_list.trip, check_list.usr, check_list_template.code, max(check_list.created_dt) as dt
                from check_list
                join check_list_template on check_list_template.id = check_list.check_list_template
                where check_list.trip = any(:trips)
                  and (""" + TagSql.has("check_list_template.code", "medical") + " or "
               + TagSql.has("check_list_template.code", "briefing") + """
                  )
                group by check_list.trip, check_list.usr, check_list_template.code
                """;
    }

    /** Вагоны, у которых есть хотя бы одна опись экипировки (чек-лист с шаблоном с пометкой code). Параметры wagons, code. */
    private static String listedWagons() {
        return """
                select distinct check_list.wagon
                from check_list
                join check_list_template on check_list_template.id = check_list.check_list_template
                where check_list.wagon = any(:wagons) and """ + TagSql.has("check_list_template.code", "code") + """
                """;
    }

    /** Ожидающие планы поездов с номером вагона; у порядка и нумерации - все вагоны операции. Параметры trains, kind, waiting. */
    private static String waitingPlans() {
        return """
                select train_wagon_change.train, train_wagon_change.trip, train_wagon_change.route_station,
                       train_wagon_change.dt, wagon.number
                from train_wagon_change
                join train_wagon_change_item on train_wagon_change_item.train_wagon_change = train_wagon_change.id
                join wagon on wagon.id = train_wagon_change_item.wagon
                where train_wagon_change.train = any(:trains) and train_wagon_change.kind = :kind
                  and train_wagon_change.plan_status = :waiting
                order by dt, number
                """;
    }

    /** Факты журнала поездов с номером вагона и рейсом; у порядка и нумерации - все вагоны операции. Параметры trains, fact. */
    private static String trainFacts() {
        return """
                select train_wagon_change.train, train_wagon_change.trip, train_wagon_change.dt, wagon.number
                from train_wagon_change
                join train_wagon_change_item on train_wagon_change_item.train_wagon_change = train_wagon_change.id
                join wagon on wagon.id = train_wagon_change_item.wagon
                where train_wagon_change.train = any(:trains) and train_wagon_change.kind = :fact
                order by dt, number
                """;
    }

    /** Неотменённые рейсы поездов: плановое отправление. Параметры trains, cancelled. */
    private static String trainTrips() {
        return """
                select trip.train, trip.planned_dt
                from trip
                where trip.train = any(:trains) and trip.trip_status_type <> :cancelled
                """;
    }

    /** Действующая бригада рейсов: должность и старший ли проводник. Параметры trips, senior. */
    private static String crew() {
        return """
                select trip_crew.trip, trip_crew.usr, trip_crew.crew_duty_type,
                       coalesce(usr.full_name, usr.login) as name,
                       exists (select 1 from usr_category
                               join category_type on category_type.id = usr_category.category_type
                               where usr_category.usr = usr.id and usr_category.dend is null
                                 and""" + TagSql.has("category_type.code", "senior") + """
                               ) as senior
                from trip_crew
                left join usr on usr.id = trip_crew.usr
                where trip_crew.trip = any(:trips) and trip_crew.dend is null
                order by usr.full_name, usr.login
                """;
    }

    /**
     * Ответственные на рейс по рейсам: id рейса, вагон, номер, сотрудник. Параметры trips и TripLayerSql.params.
     */
    private static String crewWagons() {
        return """
                select trip.id, wagon_responsible.wagon, wagon.number, wagon_responsible_usr.usr
                from wagon_responsible
                join wagon_responsible_usr on wagon_responsible_usr.wagon_responsible = wagon_responsible.id
                join wagon on wagon.id = wagon_responsible.wagon
                join usr on usr.id = wagon_responsible_usr.usr
                join trip on trip.id = any(:trips)
                where %s
                order by wagon.number, usr.full_name, usr.login
                """.formatted(TripLayerSql.WHERE);
    }

}
