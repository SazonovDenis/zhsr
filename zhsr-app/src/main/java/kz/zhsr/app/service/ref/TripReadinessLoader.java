package kz.zhsr.app.service.ref;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kiscore.utils.UtCnv;
import kz.kis.kiscore.utils.UtDb;
import kz.kis.kisdbtools.ref.RefLoader;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.constants.CategoryCode;
import kz.zhsr.app.constants.CheckObject;
import kz.zhsr.app.constants.CheckTemplateCode;
import kz.zhsr.app.constants.TripRouteWagonChangeType;
import kz.zhsr.app.constants.TripRouteWagonPlanStatus;
import kz.zhsr.app.dto.ref.UserRef;
import kz.zhsr.app.dto.request.WagonRequestCount;
import kz.zhsr.app.dto.composition.PlanProblem;
import kz.zhsr.app.dto.composition.WagonProblem;
import kz.zhsr.app.dto.trip.TripCrew;
import kz.zhsr.app.dto.trip.TripReadiness;
import kz.zhsr.app.service.RouteService;
import kz.zhsr.app.service.TagSql;
import kz.zhsr.app.service.TripRouteJournalStore;
import kz.zhsr.app.service.TripLayerSql;
import kz.zhsr.app.service.TripNorm;
import kz.zhsr.app.service.TripReadyService;
import kz.zhsr.app.service.TripService;
import kz.zhsr.app.service.WagonConflicts;
import kz.zhsr.app.service.WagonPlans;
import kz.zhsr.app.service.request.WagonRequests;
import kz.zhsr.core.constants.CrewDuty;
import kz.zhsr.core.constants.LocationType;
import kz.zhsr.core.constants.TripRouteWagonKind;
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
 * Готовность маршрутов рейса к отправлению (Ф-РЕЙ-02): ожидающие планы до отправления отмечены, вагоны на станции
 * отправления, ЛНП и ПЭМ рейса назначены, норма проводников и норма вагонов маршрута выполнены (информационные
 * пункты: отправление не блокируют), недостачи экипировки нет, опись проведена. У маршрута рейса в статусе
 * «Выполняется» - те же пункты по текущему состоянию: состав - текущий по факту, вагоны должны быть в этом маршруте
 * рейса, планов до отправления нет.
 * <p>
 * Данные блока маршрутов рейса загружаются списками, без запросов на каждый маршрут рейса: маршруты рейса, станции
 * маршрутов, последний факт маршрутов рейса, их состав, места вагонов, ожидающие планы, бригады рейсов и
 * ответственные на маршрут рейса. Состав на отправлении - записи слоя «план», действующие на момент отправления:
 * плановое отправление, но не раньше последнего факта маршрута рейса; у выполняющегося - открытые записи слоя «факт».
 */
@Component
class TripReadinessLoader extends RefLoader<TripReadiness> {

    /** Проверки члена бригады по пометкам шаблонов: пройденной считается проверка по этому рейсу. */
    private static final List<String> CREW_CODES = List.of(CheckTemplateCode.MEDICAL, CheckTemplateCode.BRIEFING);

    private final Db db;
    private final RouteService routeService;
    private final WagonPlans wagonPlans;
    private final TripRouteJournalStore journalStore;
    private final WagonRequests wagonRequests;
    private final TripReadyService tripReadyService;

    TripReadinessLoader(Db db, RouteService routeService, WagonPlans wagonPlans,
                        TripRouteJournalStore journalStore, WagonRequests wagonRequests,
                        TripReadyService tripReadyService) {
        this.tripReadyService = tripReadyService;
        this.journalStore = journalStore;
        this.wagonRequests = wagonRequests;
        this.db = db;
        this.routeService = routeService;
        this.wagonPlans = wagonPlans;
    }

    @Override
    public Class<TripReadiness> refClass() {
        return TripReadiness.class;
    }

    @Override
    protected List<DbRec> loadBlock(List<Long> ids) throws Exception {
        List<DbRec> routes = db.loadList("trip_route", Map.of("id", ids));
        List<Long> trips = UtDb.<Long>uniqueValues(routes, "trip").stream().toList();
        Map<Long, Set<Long>> readyRoles = tripReadyService.readyRoles(ids);
        Map<Long, List<DbRec>> stations = routeService.stations(UtDb.<Long>uniqueValues(routes, "route"));

        // момент состава на отправлении: плановое отправление, но не раньше последнего факта маршрута рейса
        Map<Long, OffsetDateTime> lastFact = new HashMap<>();
        for (DbRec r : db.loadSql(lastFacts(), Map.of("tripRoutes", ids, "fact", TripRouteWagonKind.FACT))) {
            lastFact.put(r.getLong("trip_route"), r.getDateTimeTZ("dt"));
        }
        Map<Long, OffsetDateTime> moments = new HashMap<>();
        for (DbRec t : routes) {
            if (inTrip(t)) {
                continue;
            }
            OffsetDateTime planned = t.getDateTimeTZ("planned_dt");
            OffsetDateTime last = lastFact.get(t.getLong("id"));
            moments.put(t.getLong("id"), last != null && last.isAfter(planned) ? last : planned);
        }
        Map<Long, List<DbRec>> facts = UtDb.collectGroupBy_records(db.loadSql(openStates(),
                Map.of("tripRoutes", ids, "kind", TripRouteWagonKind.FACT)), "trip_route");
        Map<Long, List<DbRec>> states = UtDb.collectGroupBy_records(db.loadSql(planStates(),
                Map.of("tripRoutes", ids, "kind", TripRouteWagonKind.PLAN)), "trip_route");

        // едущие вагоны маршрутов рейса на отправлении (у выполняющегося - сейчас), по позиции
        Map<Long, List<DbRec>> riding = new HashMap<>();
        for (DbRec t : routes) {
            long id = t.getLong("id");
            if (inTrip(t)) {
                riding.put(id, facts.getOrDefault(id, List.of()).stream()
                        .sorted(Comparator.comparingInt(r -> r.getInt("seq")))
                        .toList());
                continue;
            }
            OffsetDateTime moment = moments.get(id);
            riding.put(id, states.getOrDefault(id, List.of()).stream()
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

        // ожидающие планы: своего маршрута рейса и планы других маршрутов рейса и вне рейса с едущими вагонами
        Map<Long, List<DbRec>> ownWaiting = UtDb.collectGroupBy_records(db.loadSql(waitingPlans(),
                Map.of("tripRoutes", ids, "kind", TripRouteWagonKind.PLAN,
                        "waiting", TripRouteWagonPlanStatus.WAITING)), "trip_route");
        Map<Long, List<DbRec>> wagonWaiting = wagonIds.isEmpty() ? Map.of()
                : UtDb.collectGroupBy_records(db.loadSql(wagonWaitingPlans(), Map.of("wagons", wagonIds,
                "kind", TripRouteWagonKind.PLAN, "waiting", TripRouteWagonPlanStatus.WAITING)), "wagon");
        Map<Long, List<DbRec>> ownFacts = UtDb.collectGroupBy_records(db.loadSql(routeFacts(),
                Map.of("tripRoutes", ids, "fact", TripRouteWagonKind.FACT)), "trip_route");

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

        // проверки бригады: рейс -> пометка -> сотрудники с чек-листом по этому рейсу (на любом его маршруте рейса);
        // чек-лист без сотрудника - проверка рейса целиком (null среди сотрудников)
        Map<Long, Map<String, Set<Long>>> crewChecked = new HashMap<>();
        Map<Long, Map<String, OffsetDateTime>> crewCheckedDt = new HashMap<>();
        for (DbRec r : db.loadSql(crewChecks(), Map.of("trips", trips, "medical", CheckTemplateCode.MEDICAL,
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

        // норма вагонов маршрутов
        Map<Long, List<DbRec>> norms = UtDb.collectGroupBy_records(db.loadList("route_wagon_norm",
                Map.of("route", UtDb.<Long>uniqueValues(routes, "route").stream().toList())), "route");

        Map<Long, List<DbRec>> crew = UtDb.collectGroupBy_records(db.loadSql(crew(),
                Map.of("trips", trips, "senior", CategoryCode.SENIOR)), "trip");
        Map<String, Object> params = TripLayerSql.params();
        params.put("tripRoutes", ids);
        Map<Long, List<DbRec>> responsibles = UtDb.collectGroupBy_records(db.loadSql(crewWagons(), params), "id");

        Map<Long, List<WagonProblem>> problems = problems(routes, stations, moments, riding);

        List<DbRec> res = new ArrayList<>();
        for (DbRec t : routes) {
            long id = t.getLong("id");
            long trip = t.getLong("trip");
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

            // вагоны сотрудников - ответственные на маршрут рейса у вагонов, которые едут в составе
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
            for (DbRec r : crew.getOrDefault(trip, List.of())) {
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

            // ожидающие планы до отправления: свои - на остановке отправления; чужие с едущими вагонами - не позже
            // планового отправления (вагон ещё не отцеплен от другого маршрута рейса)
            List<String> pending = new ArrayList<>();
            if (departure != null && !inTrip(t)) {
                OffsetDateTime planned = t.getDateTimeTZ("planned_dt");
                for (DbRec c : ownWaiting.getOrDefault(id, List.of())) {
                    if (c.getLong("route_station").longValue() == departure.getLong("id")
                            && !pending.contains(c.getString("number"))) {
                        pending.add(c.getString("number"));
                    }
                }
                for (Long wagon : ridingIds) {
                    for (DbRec c : wagonWaiting.getOrDefault(wagon, List.of())) {
                        Long changeRoute = c.getLong("trip_route");
                        if ((changeRoute == null || changeRoute != id) && !c.getDateTimeTZ("dt").isAfter(planned)
                                && !pending.contains(c.getString("number"))) {
                            pending.add(c.getString("number"));
                        }
                    }
                }
            }

            // где должны быть вагоны: до отправления - на станции отправления, в пути - в этом маршруте рейса
            long placeType = inTrip(t) ? LocationType.TRIP : LocationType.STATION;
            Long place = inTrip(t) ? Long.valueOf(id) : departure == null ? null : departure.getLong("station");
            DbRec rec = new DbRec();
            rec.put("id", id);
            rec.put("pending", pending);
            // выполнено до отправления: факты маршрута рейса не позже отправления (у выполняющегося - фактического,
            // иначе планового)
            OffsetDateTime until = inTrip(t) && t.get("departed_dt") != null ? t.getDateTimeTZ("departed_dt")
                    : t.getDateTimeTZ("planned_dt");
            List<String> done = new ArrayList<>();
            for (DbRec c : ownFacts.getOrDefault(id, List.of())) {
                if (!c.getDateTimeTZ("dt").isAfter(until) && !done.contains(c.getString("number"))) {
                    done.add(c.getString("number"));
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
            // заявки: по всем едущим вагонам маршрута рейса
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
                    Set<Long> checked = crewChecked.getOrDefault(trip, Map.of()).getOrDefault(code, Set.of());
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
            rec.put("crew_checked_dt", members.isEmpty() ? Map.of() : crewCheckedDt.getOrDefault(trip, Map.of()));
            rec.put("equip_no_list", composition.stream().filter(w -> !listed.contains(w.getWagon()))
                    .map(TripCrew.Wagon::getNumber).toList());
            rec.put("norm_not_ok", TripNorm.notOk(composition, new ArrayList<>(members.values())));
            List<DbRec> routeNorms = norms.getOrDefault(t.getLong("route"), List.of());
            rec.put("wagon_norm", !routeNorms.isEmpty());
            rec.put("wagon_norm_short", wagonNormShort(routeNorms, composition, wagons));
            rec.put("ready_roles", List.copyOf(readyRoles.getOrDefault(id, Set.of())));
            res.add(rec);
        }
        return res;
    }

    /** Строки нормы вагонов маршрута, которые состав не выполняет: вагонов этого типа и класса меньше нормы. */
    private static List<TripReadiness.WagonNormShort> wagonNormShort(List<DbRec> norms,
                                                                     List<TripCrew.Wagon> composition,
                                                                     Map<Long, DbRec> wagons) {
        List<TripReadiness.WagonNormShort> res = new ArrayList<>();
        for (DbRec n : norms) {
            long type = n.getLong("wagon_type");
            int wagonClass = n.getInt("wagon_class");
            int quantity = n.getInt("quantity");
            int actual = (int) composition.stream().map(w -> wagons.get(w.getWagon()))
                    .filter(w -> w.getLong("wagon_type") == type && w.getInt("wagon_class") == wagonClass)
                    .count();
            if (actual < quantity) {
                res.add(new TripReadiness.WagonNormShort(type, wagonClass, quantity, actual));
            }
        }
        return res;
    }

    @Override
    @SuppressWarnings("unchecked")
    protected void fill(TripReadiness ref, DbRec rec) {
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
        ref.setWagonNorm(rec.getBoolean("wagon_norm"));
        ref.setWagonNormShort((List<TripReadiness.WagonNormShort>) rec.get("wagon_norm_short"));
        ref.setReadyRoles((List<Long>) rec.get("ready_roles"));
    }

    /** Конец потребности вагона: прибытие маршрута рейса или плановая отцепка вагона после from, если она раньше. */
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
     * Неготовность вагонов маршрутов рейса. Вагон нужен от отправления (у выполняющегося маршрута рейса - с этого
     * момента) до прибытия по расписанию или до плановой отцепки в пути: едущий на отправлении - на станции
     * отправления (в пути расположение не проверяется), прицепляемый планом на остановке - с планового времени
     * прицепки на станции остановки.
     */
    private Map<Long, List<WagonProblem>> problems(List<DbRec> routes, Map<Long, List<DbRec>> stations,
                                                   Map<Long, OffsetDateTime> moments,
                                                   Map<Long, List<DbRec>> riding) throws Exception {
        List<Long> ids = routes.stream().map(t -> t.getLong("id")).toList();
        Map<Long, List<DbRec>> attaches = UtDb.collectGroupBy_records(
                journalStore.wagonChanges(Map.of("trip_route", ids, "kind", TripRouteWagonKind.PLAN,
                        "plan_status", TripRouteWagonPlanStatus.WAITING, "change_type", TripRouteWagonChangeType.ATTACH)),
                "trip_route");
        // плановые отцепки: отцепка в пути - штатно, дальше вагон маршруту рейса не нужен
        Map<Long, List<DbRec>> detaches = UtDb.collectGroupBy_records(
                journalStore.wagonChanges(Map.of("trip_route", ids, "kind", TripRouteWagonKind.PLAN,
                        "plan_status", TripRouteWagonPlanStatus.WAITING, "change_type", TripRouteWagonChangeType.DETACH)),
                "trip_route");
        OffsetDateTime now = OffsetDateTime.now();
        List<WagonConflicts.Need> needs = new ArrayList<>();
        List<Long> needRoutes = new ArrayList<>();
        for (DbRec t : routes) {
            long id = t.getLong("id");
            List<DbRec> route = stations.getOrDefault(t.getLong("route"), List.of());
            List<DbRec> points = route.stream().filter(rs -> rs.getBoolean("have_stop")).toList();
            if (points.isEmpty()) {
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
            List<DbRec> ownDetaches = detaches.getOrDefault(id, List.of());
            for (DbRec r : riding.getOrDefault(id, List.of())) {
                needs.add(new WagonConflicts.Need(r.getLong("wagon"), id, departure, from,
                        untilDetach(ownDetaches, r.getLong("wagon"), from, to)));
                needRoutes.add(id);
            }
            for (DbRec c : attaches.getOrDefault(id, List.of())) {
                if (!inTrip && c.getLong("route_station").longValue() == first.getLong("id")) {
                    continue;
                }
                OffsetDateTime dt = c.getDateTimeTZ("dt");
                needs.add(new WagonConflicts.Need(c.getLong("wagon"), id, c.getLong("place_station"), dt,
                        untilDetach(ownDetaches, c.getLong("wagon"), dt, to.isAfter(dt) ? to : dt.plusMinutes(1))));
                needRoutes.add(id);
            }
        }
        Map<Long, List<WagonProblem>> res = new HashMap<>();
        List<List<WagonProblem>> found = wagonPlans.find(needs);
        for (int i = 0; i < needs.size(); i++) {
            if (!found.get(i).isEmpty()) {
                res.computeIfAbsent(needRoutes.get(i), k -> new ArrayList<>()).addAll(found.get(i));
            }
        }
        // встречные проблемы: неотмеченный маршрут рейса забирает вагон у другого плана
        Set<Long> own = new HashSet<>(ids);
        for (PlanProblem row : wagonPlans.taken(needs.stream().map(WagonConflicts.Need::wagon).distinct().toList())) {
            if (row.getTripRoute() != null && own.contains(row.getTripRoute().getId())) {
                res.computeIfAbsent(row.getTripRoute().getId(), k -> new ArrayList<>()).addAll(row.getProblems());
            }
        }
        return res;
    }

    private static boolean inTrip(DbRec tripRoute) {
        return tripRoute.getLong("trip_status_type") == TripStatus.IN_PROGRESS;
    }

    /** Последний факт журнала состава маршрутов рейса. Параметры tripRoutes, fact. */
    private static String lastFacts() {
        return """
                select trip_route_wagon_change.trip_route, max(trip_route_wagon_change.dt) as dt
                from trip_route_wagon_change
                where trip_route_wagon_change.trip_route = any(:tripRoutes) and trip_route_wagon_change.kind = :fact
                group by trip_route_wagon_change.trip_route
                """;
    }

    /** Записи участия в составе маршрутов рейса слоя kind. Параметры tripRoutes, kind. */
    private static String planStates() {
        return """
                select trip_route_wagon.trip_route, trip_route_wagon.wagon, trip_route_wagon.seq,
                       trip_route_wagon.dbeg, trip_route_wagon.dend
                from trip_route_wagon
                where trip_route_wagon.trip_route = any(:tripRoutes) and trip_route_wagon.kind = :kind
                """;
    }

    /** Открытые записи участия в составе маршрутов рейса слоя kind - текущий состав. Параметры tripRoutes, kind. */
    private static String openStates() {
        return """
                select trip_route_wagon.trip_route, trip_route_wagon.wagon, trip_route_wagon.seq
                from trip_route_wagon
                where trip_route_wagon.trip_route = any(:tripRoutes) and trip_route_wagon.kind = :kind
                  and trip_route_wagon.dend is null
                """;
    }

    /**
     * Место вагонов: вид места и id станции, депо, парка или маршрута рейса; тип вагона - для признака «пассажирский»
     * и нормы вагонов; класс - для нормы вагонов.
     */
    private static String wagonPlaces() {
        return """
                select wagon_info.wagon, wagon.number, wagon.wagon_type, wagon.wagon_class, wagon_type.code,
                       wagon_info.location_type,
                       coalesce(wagon_info.station, wagon_info.depot, wagon_info.yard, wagon_info.trip_route) as place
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
     * Сотрудники (null - проверка рейса целиком), у которых есть чек-лист по рейсу (на любом его маршруте рейса) с
     * шаблоном с пометкой MEDICAL или BRIEFING, пометки шаблона (code, может быть несколько через запятую) и время
     * последнего такого чек-листа. Параметры trips, medical, briefing.
     */
    private static String crewChecks() {
        return """
                select trip_route.trip, check_list.usr, check_list_template.code, max(check_list.created_dt) as dt
                from check_list
                join trip_route on trip_route.id = check_list.trip_route
                join check_list_template on check_list_template.id = check_list.check_list_template
                where trip_route.trip = any(:trips)
                  and (""" + TagSql.has("check_list_template.code", "medical") + " or "
               + TagSql.has("check_list_template.code", "briefing") + """
                  )
                group by trip_route.trip, check_list.usr, check_list_template.code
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

    /**
     * Ожидающие планы маршрутов рейса с номером вагона; у порядка и нумерации - все вагоны операции. Параметры
     * tripRoutes, kind, waiting.
     */
    private static String waitingPlans() {
        return """
                select trip_route_wagon_change.trip_route, trip_route_wagon_change.route_station,
                       trip_route_wagon_change.dt, wagon.number
                from trip_route_wagon_change
                join trip_route_wagon_change_item
                    on trip_route_wagon_change_item.trip_route_wagon_change = trip_route_wagon_change.id
                join wagon on wagon.id = trip_route_wagon_change_item.wagon
                where trip_route_wagon_change.trip_route = any(:tripRoutes) and trip_route_wagon_change.kind = :kind
                  and trip_route_wagon_change.plan_status = :waiting
                order by dt, number
                """;
    }

    /**
     * Ожидающие планы с вагонами wagons на любом маршруте рейса и вне рейса: вагон, маршрут рейса операции (null - вне
     * рейса), время, номер вагона. Параметры wagons, kind, waiting.
     */
    private static String wagonWaitingPlans() {
        return """
                select trip_route_wagon_change_item.wagon, trip_route_wagon_change.trip_route,
                       trip_route_wagon_change.dt, wagon.number
                from trip_route_wagon_change
                join trip_route_wagon_change_item
                    on trip_route_wagon_change_item.trip_route_wagon_change = trip_route_wagon_change.id
                join wagon on wagon.id = trip_route_wagon_change_item.wagon
                where trip_route_wagon_change_item.wagon = any(:wagons) and trip_route_wagon_change.kind = :kind
                  and trip_route_wagon_change.plan_status = :waiting
                order by dt, number
                """;
    }

    /**
     * Факты журнала состава маршрутов рейса с номером вагона; у порядка и нумерации - все вагоны операции. Параметры
     * tripRoutes, fact.
     */
    private static String routeFacts() {
        return """
                select trip_route_wagon_change.trip_route, trip_route_wagon_change.dt, wagon.number
                from trip_route_wagon_change
                join trip_route_wagon_change_item
                    on trip_route_wagon_change_item.trip_route_wagon_change = trip_route_wagon_change.id
                join wagon on wagon.id = trip_route_wagon_change_item.wagon
                where trip_route_wagon_change.trip_route = any(:tripRoutes) and trip_route_wagon_change.kind = :fact
                order by dt, number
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
     * Ответственные на маршрут рейса по маршрутам рейса: id маршрута рейса, вагон, номер, сотрудник. Параметры
     * tripRoutes и TripLayerSql.params.
     */
    private static String crewWagons() {
        return """
                select trip_route.id, wagon_responsible.wagon, wagon.number, wagon_responsible_usr.usr
                from wagon_responsible
                join wagon_responsible_usr on wagon_responsible_usr.wagon_responsible = wagon_responsible.id
                join wagon on wagon.id = wagon_responsible.wagon
                join usr on usr.id = wagon_responsible_usr.usr
                join trip_route on trip_route.id = any(:tripRoutes)
                where %s
                order by wagon.number, usr.full_name, usr.login
                """.formatted(TripLayerSql.WHERE);
    }

}
