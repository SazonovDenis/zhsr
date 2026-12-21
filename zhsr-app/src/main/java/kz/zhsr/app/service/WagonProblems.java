package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kiscore.utils.UtCnv;
import kz.kis.kiscore.utils.UtDb;
import kz.kis.kisdbtools.ref.RefResolver;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.constants.ReadinessLevel;
import kz.zhsr.app.constants.TransferKind;
import kz.zhsr.app.constants.TransferPlanStatus;
import kz.zhsr.app.constants.TripRouteWagonChangeType;
import kz.zhsr.app.constants.TripRouteWagonPlanStatus;
import kz.zhsr.app.constants.WagonLocationCause;
import kz.zhsr.app.constants.WagonProblemType;
import kz.zhsr.app.dto.composition.PlanProblem;
import kz.zhsr.app.dto.composition.WagonProblem;
import kz.zhsr.app.dto.ref.TripRouteRef;
import kz.zhsr.app.dto.ref.WagonRef;
import kz.zhsr.app.dto.wagon.TransferChainStep;
import kz.zhsr.app.dto.wagon.TransferPlace;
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
import java.util.stream.Stream;

/**
 * Неготовность вагонов по планам - один расчёт для проверок прицепки и отцепки, предупреждений диалогов, готовности
 * маршрута рейса и списка проблем планов. Планы считаются будущим, которое сбудется: расчёт идёт по ожидаемому составу
 * маршрутов рейса (trip_route_wagon, слой «план»).
 * <p>
 * Занятость - пребывание вагона в другом маршруте рейса, которое пересекается с нужным промежутком времени.
 * Расположение проверяется, только если занятости нет. Расположение в будущем - текущее расположение, к которому по
 * порядку времени применены запланированные отцепки вагона (вагон на станции отцепки), прибытия маршрутов рейса, в
 * которых вагон едет (вагон на станции прибытия), и запланированные передачи вагона (вагон в расположении «куда»).
 * Поезд на расположение не влияет: после прибытия вагон стоит на станции прибытия, хотя остаётся в поезде.
 * <p>
 * Текущее время на планы не влияет: просроченный план действует в свой плановый момент, пока его не отметят или не
 * отменят.
 * <p>
 * Противоречие - пересечение двух пребываний, которое не исправить новой отцепкой: у начавшегося раньше пребывания
 * конец уже задан отцепкой, или оба начинаются в одно время.
 */
@Component
public class WagonProblems {

    private static final List<Long> ACTIVE = List.of(TripStatus.PLANNED, TripStatus.IN_PROGRESS);

    /**
     * Где и когда нужен вагон.
     *
     * @param tripRoute маршрут рейса, в котором вагон нужен: пребывание вагона в нём занятостью не считается; 0 - нет
     * @param station   станция, на которой вагон нужен ко времени from; null - расположение не проверяется
     * @param from      начало промежутка
     * @param to        конец промежутка; null - без конца
     */
    public record Need(long wagon, long tripRoute, Long station, OffsetDateTime from, OffsetDateTime to) {
    }

    /**
     * Прицепка или отцепка на маршруте рейса, которую пользователь собирается сохранить.
     *
     * @param changeType константы TripRouteWagonChangeType
     * @param fact       true - факт, false - план
     * @param time       время прицепки или отцепки
     * @param station    станция остановки
     * @param plan       исправляемый или отмечаемый план (trip_route_wagon_change.id); null - новая запись
     */
    public record Change(long tripRoute, int changeType, boolean fact, OffsetDateTime time, Long station, Long plan) {
    }

    /** Последнее перед нужным временем перемещение вагона по планам: прибытие или отцепка tripRoute, передача. */
    private record Move(OffsetDateTime dt, Long tripRoute, boolean arrival, boolean transfer) {
    }

    /** Где вагон в нужный момент: расположение, станция (null - не станция), участок; moved - null: не перемещался. */
    private record Spot(Long locationType, Long place, Long station, Long section, Move moved) {
    }

    /** Потребность маршрута рейса, в котором вагон едет по ожидаемому составу. */
    private record PlanNeed(Need need, OffsetDateTime dt, long tripRoute) {
    }

    /** Пребывание вагона в маршруте рейса по ожидаемому составу: подряд идущие записи участия одним промежутком. */
    static final class Stay {
        long tripRoute;
        OffsetDateTime beg;
        /** null - конец не известен */
        OffsetDateTime end;

        boolean overlaps(OffsetDateTime from, OffsetDateTime to) {
            return (to == null || beg.isBefore(to)) && (end == null || end.isAfter(from));
        }
    }

    /**
     * Данные расчёта по набору вагонов: загружаются списками, без запросов на каждый вагон. stays, facts,
     * factAttaches, attaches, detaches, transfers - по вагону; routes - маршруты рейса в статусе «план» и «выполняется»
     * по id; attaches, detaches и transfers - ожидающие планы.
     */
    record Data(Map<Long, List<Stay>> stays, Map<Long, List<DbRec>> facts, Map<Long, List<DbRec>> factAttaches,
                Map<Long, DbRec> routes, Map<Long, List<DbRec>> attaches, Map<Long, List<DbRec>> detaches,
                Map<Long, DbRec> places, Map<Long, Long> sections, Map<Long, List<DbRec>> transfers,
                Map<Long, Long> depotSections, Map<Long, Long> yardSections) {
    }

    private final Db db;
    private final RefResolver refResolver;
    private final TripRouteJournalStore journalStore;
    private final SectionService sectionService;

    public WagonProblems(Db db, RefResolver refResolver, TripRouteJournalStore journalStore,
                         SectionService sectionService) {
        this.db = db;
        this.refResolver = refResolver;
        this.journalStore = journalStore;
        this.sectionService = sectionService;
    }

    /**
     * Неготовности по каждой потребности: список того же размера и порядка, что needs; у готового вагона - пустой.
     * Ссылки на вагон и маршрут рейса заполнены.
     */
    public List<List<WagonProblem>> find(List<Need> needs) throws Exception {
        if (needs.isEmpty()) {
            return List.of();
        }
        Data data = load(needs.stream().map(Need::wagon).distinct().toList(),
                needs.stream().map(Need::tripRoute).filter(id -> id != 0).distinct().toList());
        List<List<WagonProblem>> res = needs.stream().map(need -> problems(data, need)).toList();
        refResolver.resolve(res);
        return res;
    }

    /**
     * Занятость вагонов по факту: маршруты рейса, в которых вагоны находятся сейчас, с концом пребывания. Ссылки
     * заполнены.
     */
    public List<WagonProblem> factBusy(List<Long> wagons) throws Exception {
        Data data = load(wagons, List.of());
        OffsetDateTime now = OffsetDateTime.now();
        List<WagonProblem> res = new ArrayList<>();
        for (long wagon : wagons) {
            Need need = new Need(wagon, 0, null, now, now.plusMinutes(1));
            for (DbRec fact : data.facts().getOrDefault(wagon, List.of())) {
                Stay stay = new Stay();
                stay.tripRoute = fact.getLong("trip_route");
                stay.beg = fact.getDateTimeTZ("dbeg");
                stay.end = endAfter(data, wagon, stay.tripRoute, now);
                res.add(busy(data, need, stay));
            }
        }
        refResolver.resolve(res);
        return res;
    }

    /**
     * Неготовности ожидающих планов передачи (записи transfer_wagon): список того же размера и порядка, что plans; у
     * выполнимого плана - пустой. Ссылки заполнены.
     */
    public List<List<WagonProblem>> findTransfers(List<DbRec> plans) throws Exception {
        if (plans.isEmpty()) {
            return List.of();
        }
        Data data = load(plans.stream().map(p -> p.getLong("wagon")).distinct().toList(), List.of());
        List<List<WagonProblem>> res = plans.stream().map(plan -> {
            long wagon = plan.getLong("wagon");
            // запись из загруженных данных: расчёт расположения пропускает сам план по ней
            DbRec loaded = data.transfers().get(wagon).stream()
                    .filter(t -> t.getLong("id").equals(plan.getLong("id")))
                    .findFirst().orElseThrow();
            return transferProblems(data, wagon, loaded);
        }).toList();
        refResolver.resolve(res);
        return res;
    }

    /**
     * Что будет мешать будущим планам вагонов, если сохранить прицепку или отцепку change: операция применяется к
     * загруженным данным в памяти (в БД ничего не пишется), затем считаются неготовности всех маршрутов рейса в статусе
     * «план» и «выполняется», в которых едут эти вагоны, включая сохраняемую операцию. Можно ли сохранить операцию,
     * расчёт не решает. Строка - маршрут рейса или передача, у которых есть неготовности, по времени.
     */
    public List<PlanProblem> preview(Change change, List<Long> wagons) throws Exception {
        return preview(change, wagons, Map.of(), Map.of());
    }

    /**
     * То же, и перед изменением change - формирующие операции пакетной прицепки: отцепка вагона от другого маршрута
     * рейса и план передачи вагона из депо или парка отстоя на станцию прицепки.
     *
     * @param detaches  по id вагона - отцепка перед прицепкой
     * @param transfers по id вагона - план передачи перед прицепкой: поля записи transfer_wagon (dt, from_*, to_*)
     */
    public List<PlanProblem> preview(Change change, List<Long> wagons, Map<Long, Change> detaches,
                                     Map<Long, DbRec> transfers) throws Exception {
        List<Long> tripRoutes = new ArrayList<>();
        tripRoutes.add(change.tripRoute());
        detaches.values().stream().map(Change::tripRoute).distinct()
                .filter(r -> !tripRoutes.contains(r)).forEach(tripRoutes::add);
        return preview(wagons, tripRoutes, (data, wagon) -> {
            Change detach = detaches.get(wagon);
            if (detach != null) {
                apply(data, wagon, detach);
            }
            DbRec transfer = transfers.get(wagon);
            if (transfer != null) {
                List<DbRec> plans = new ArrayList<>(data.transfers().getOrDefault(wagon, List.of()));
                plans.add(transfer);
                data.transfers().put(wagon, plans);
            }
            apply(data, wagon, change);
        });
    }

    /** То же при отмене ожидающего плана прицепки или отцепки (запись trip_route_wagon_change). */
    public List<PlanProblem> previewCancel(DbRec plan) throws Exception {
        if (plan.get("trip_route") == null) {
            return new ArrayList<>();
        }
        boolean attach = plan.getInt("change_type") == TripRouteWagonChangeType.ATTACH;
        long tripRoute = plan.getLong("trip_route");
        return preview(List.of(plan.getLong("wagon")), List.of(tripRoute), (data, wagon) -> {
            List<DbRec> plans = waitingOf(data, wagon, attach);
            if (plans.removeIf(p -> p.getLong("id").equals(plan.getLong("id")))) {
                dropPlan(data, wagon, tripRoute, attach, plan.getDateTimeTZ("dt"));
            }
        });
    }

    /** То же при возврате отменённого плана прицепки или отцепки. */
    public List<PlanProblem> previewRestore(DbRec plan) throws Exception {
        if (plan.get("trip_route") == null) {
            return new ArrayList<>();
        }
        return preview(List.of(plan.getLong("wagon")), List.of(plan.getLong("trip_route")),
                (data, wagon) -> restore(data, wagon, plan));
    }

    /**
     * То же при удалении факта прицепки или отцепки: факта как не было - вагон снова не в маршруте рейса или снова в
     * нём, а отработанный фактом план снова ожидает.
     */
    public List<PlanProblem> previewUndo(DbRec fact) throws Exception {
        if (fact.get("trip_route") == null) {
            return new ArrayList<>();
        }
        Long planId = fact.getLong("trip_route_wagon_change_plan");
        DbRec plan = planId == null ? null : journalStore.load(planId);
        return preview(List.of(fact.getLong("wagon")), List.of(fact.getLong("trip_route")), (data, wagon) -> {
            removeFact(data, wagon, fact);
            if (plan != null) {
                restore(data, wagon, plan);
            }
        });
    }

    /**
     * То же для передач вагонов: планы removed убраны, передачи added добавлены.
     *
     * @param removed планы передачи (transfer_wagon.id), которых не будет
     * @param added   передачи: поля записи transfer_wagon и fact - true: вагон уже в расположении «куда»
     */
    public List<PlanProblem> previewTransfer(List<Long> wagons, Set<Long> removed, List<DbRec> added)
            throws Exception {
        return preview(wagons, List.of(), (data, wagon) -> {
            List<DbRec> plans = new ArrayList<>(data.transfers().getOrDefault(wagon, List.of()));
            plans.removeIf(p -> removed.contains(p.getLong("id")));
            data.transfers().put(wagon, plans);
            for (DbRec t : added) {
                if (t.getLong("wagon") != wagon) {
                    continue;
                }
                if (!t.getBoolean("fact")) {
                    plans.add(t);
                    continue;
                }
                TransferPlace to = new TransferPlace(t.getLong("to_station"), t.getLong("to_depot"),
                        t.getLong("to_yard"));
                DbRec info = data.places().get(wagon);
                info.put("location_type", to.locationType());
                info.put("station", to.station());
                info.put("place", placeId(to));
                info.put("section", sectionOf(data, to));
            }
        }, true);
    }

    /**
     * Цепочка событий вагона до расположения target.
     *
     * @param steps   текущее расположение и запланированные события по времени до последнего, которое приводит вагон в
     *                target; нет такого события - все события вагона
     * @param arrives вагон окажется в target по этим планам, хотя сейчас не там
     */
    public record Chain(List<TransferChainStep> steps, boolean arrives) {
    }

    /**
     * Цепочки событий вагонов до расположения target: текущее расположение, прицепки, прибытия маршрутов рейса,
     * отцепки и передачи по ожидающим планам. Вагон стоит в target и не уходит оттуда - цепочки нет (пустая).
     */
    public Map<Long, Chain> chains(List<Long> wagons, TransferPlace target) throws Exception {
        if (wagons.isEmpty()) {
            return Map.of();
        }
        Data data = load(wagons, List.of());
        Map<Long, Chain> res = new HashMap<>();
        for (long wagon : wagons) {
            res.put(wagon, chain(data, wagon, target));
        }
        return res;
    }

    private static Chain chain(Data data, long wagon, TransferPlace target) {
        DbRec info = data.places().get(wagon);
        TransferChainStep current = new TransferChainStep();
        current.setCause(WagonLocationCause.CURRENT);
        current.setLocationType(info.getLong("location_type"));
        current.setPlace(info.getLong("place"));
        if (UtCnv.toLong(current.getLocationType()) == LocationType.TRIP && current.getPlace() != null) {
            current.setTripRoute(new TripRouteRef(current.getPlace()));
        }
        List<TransferChainStep> events = new ArrayList<>();
        for (DbRec attach : data.attaches().getOrDefault(wagon, List.of())) {
            TransferChainStep step = event(WagonLocationCause.ATTACH, attach.getDateTimeTZ("dt"));
            step.setTripRoute(new TripRouteRef(attach.getLong("trip_route")));
            step.setStation(attach.getLong("place_station"));
            events.add(step);
        }
        Set<Long> arrivals = new HashSet<>();
        for (Stay stay : data.stays().getOrDefault(wagon, List.of())) {
            DbRec route = data.routes().get(stay.tripRoute);
            if (route != null && rides(data, wagon, stay, route) && arrivals.add(stay.tripRoute)) {
                TransferChainStep step = event(WagonLocationCause.ARRIVAL, route.getDateTimeTZ("fin"));
                step.setTripRoute(new TripRouteRef(stay.tripRoute));
                step.setLocationType((long) LocationType.STATION);
                step.setPlace(route.getLong("arrival_station"));
                events.add(step);
            }
        }
        for (DbRec detach : data.detaches().getOrDefault(wagon, List.of())) {
            if (!detaches(data, wagon, detach)) {
                continue;
            }
            TransferChainStep step = event(WagonLocationCause.DETACH, detach.getDateTimeTZ("dt"));
            step.setTripRoute(new TripRouteRef(detach.getLong("trip_route")));
            step.setLocationType((long) LocationType.STATION);
            step.setPlace(detach.getLong("place_station"));
            events.add(step);
        }
        for (DbRec transfer : data.transfers().getOrDefault(wagon, List.of())) {
            TransferPlace to = new TransferPlace(transfer.getLong("to_station"), transfer.getLong("to_depot"),
                    transfer.getLong("to_yard"));
            TransferChainStep step = event(WagonLocationCause.TRANSFER, transfer.getDateTimeTZ("dt"));
            step.setLocationType(to.locationType());
            step.setPlace(placeId(to));
            events.add(step);
        }
        events.sort(Comparator.comparing(TransferChainStep::getDt));
        int last = -1;
        for (int i = 0; i < events.size(); i++) {
            if (isAt(events.get(i), target)) {
                last = i;
            }
        }
        boolean standing = isAt(current, target);
        if (last < 0) {
            return standing ? new Chain(List.of(), false) : new Chain(chainOf(current, events), false);
        }
        return new Chain(chainOf(current, events.subList(0, last + 1)), true);
    }

    private static List<TransferChainStep> chainOf(TransferChainStep current, List<TransferChainStep> events) {
        List<TransferChainStep> res = new ArrayList<>();
        res.add(current);
        res.addAll(events);
        return res;
    }

    private static TransferChainStep event(int cause, OffsetDateTime dt) {
        TransferChainStep step = new TransferChainStep();
        step.setCause(cause);
        step.setDt(dt);
        return step;
    }

    private static boolean isAt(TransferChainStep step, TransferPlace target) {
        return step.getLocationType() != null && step.getLocationType() == target.locationType()
                && Objects.equals(step.getPlace(), placeId(target));
    }

    /** Изменение загруженных данных вагона в памяти. */
    private interface DataChange {
        void apply(Data data, long wagon) throws Exception;
    }

    private List<PlanProblem> preview(List<Long> wagons, List<Long> tripRoutes, DataChange change) throws Exception {
        return preview(wagons, tripRoutes, change, false);
    }

    /**
     * @param onlyNew показать только проблемы, которых до изменения не было: конфликт вводимого плана с другими планами
     *                или фактом, а не прежние неготовности вагонов
     */
    private List<PlanProblem> preview(List<Long> wagons, List<Long> tripRoutes, DataChange change, boolean onlyNew)
            throws Exception {
        if (wagons.isEmpty()) {
            return new ArrayList<>();
        }
        Data data = load(wagons, tripRoutes);
        OffsetDateTime now = OffsetDateTime.now();
        List<Found> res = new ArrayList<>();
        for (long wagon : wagons) {
            Set<String> before = onlyNew
                    ? collect(data, wagon, now).stream().map(Found::id).collect(Collectors.toSet()) : Set.of();
            change.apply(data, wagon);
            collect(data, wagon, now).stream().filter(f -> !before.contains(f.id())).forEach(res::add);
        }
        return rows(res);
    }

    /** Проблема вагона в строке плана: маршрута рейса или передачи. */
    private record Found(String rowKey, OffsetDateTime dt, Long tripRoute, boolean transfer, WagonProblem problem) {

        /** Одна и та же проблема до и после изменения - по строке, виду и месту. */
        String id() {
            WagonProblem p = problem;
            return rowKey + "|" + p.getWagon().getId() + "|" + p.getWagonProblemType() + "|" + p.getLocationType()
                    + "|" + p.getPlace() + "|" + p.getNeedDt().toInstant() + "|"
                    + (p.getTripRoute() == null ? null : p.getTripRoute().getId()) + "|" + p.getDbeg() + "|"
                    + p.getDend();
        }
    }

    /**
     * Все проблемы вагона по будущим планам: маршрутов рейса и передач, - и встречные проблемы планов, которые
     * забирают вагон у этих планов.
     */
    private static List<Found> collect(Data data, long wagon, OffsetDateTime now) {
        List<Found> res = new ArrayList<>();
        for (PlanNeed plan : planNeeds(data, wagon, now)) {
            for (WagonProblem p : problems(data, plan.need())) {
                res.add(new Found(routeKey(plan.tripRoute()), plan.dt(), plan.tripRoute(), false, p));
            }
        }
        for (DbRec transfer : data.transfers().getOrDefault(wagon, List.of())) {
            OffsetDateTime dt = transfer.getDateTimeTZ("dt");
            for (WagonProblem p : transferProblems(data, wagon, transfer)) {
                res.add(new Found("transfer " + dt.toInstant(), dt, null, true, p));
            }
        }
        res.addAll(taken(data, wagon, res));
        return res;
    }

    private static String routeKey(long tripRoute) {
        return "route " + tripRoute;
    }

    /**
     * Встречные проблемы: планы одного вагона, которые не складываются в одну цепочку, равноправны, поэтому проблему
     * получает и план, из-за которого она есть. Факт не конкурент: у выполненного действия проблем нет. У плана-причины -
     * одна запись на вагон, по самому раннему плану, у которого он забирает вагон.
     */
    private static List<Found> taken(Data data, long wagon, List<Found> direct) {
        Map<String, Found> res = new LinkedHashMap<>();
        direct.stream().sorted(Comparator.comparing(Found::dt)).forEach(found -> {
            Found cause = causePlan(data, wagon, found);
            if (cause == null || cause.rowKey().equals(found.rowKey())) {
                return;
            }
            // пересечение пребываний план-причина уже видит сам
            boolean seen = found.tripRoute() != null && direct.stream()
                    .anyMatch(d -> d.rowKey().equals(cause.rowKey()) && d.problem().getTripRoute() != null
                            && d.problem().getTripRoute().getId() == found.tripRoute());
            if (!seen) {
                res.putIfAbsent(cause.rowKey(), cause);
            }
        });
        return new ArrayList<>(res.values());
    }

    /** План, из-за которого есть проблема found, со встречной проблемой; null - причина не план. */
    private static Found causePlan(Data data, long wagon, Found found) {
        WagonProblem p = found.problem();
        WagonProblem back = new WagonProblem();
        back.setWagon(new WagonRef(wagon));
        back.setWagonProblemType(WagonProblemType.TAKEN);
        back.setCompetition(true);
        back.setReadinessLevel(ReadinessLevel.CRITICAL);
        back.setNeedDt(p.getNeedDt());
        back.setNeedStation(p.getNeedStation());
        back.setNeedLocationType(p.getNeedLocationType());
        back.setNeedPlace(p.getNeedPlace());
        back.setTripRoute(found.tripRoute() == null ? null : new TripRouteRef(found.tripRoute()));
        if (p.getWagonProblemType() == WagonProblemType.BUSY) {
            return p.isFact() ? null : routePlan(data, p.getTripRoute().getId(), false, back);
        }
        back.setLocationType(p.getLocationType());
        back.setPlace(p.getPlace());
        back.setStation(p.getStation());
        if (p.getCauseType() == null) {
            return null;
        }
        return switch (p.getCauseType()) {
            case WagonLocationCause.ARRIVAL -> routePlan(data, p.getCauseTripRoute().getId(), true, back);
            case WagonLocationCause.DETACH -> routePlan(data, p.getCauseTripRoute().getId(), false, back);
            case WagonLocationCause.TRANSFER -> new Found("transfer " + p.getCauseDt().toInstant(), p.getCauseDt(),
                    null, true, back);
            default -> null;
        };
    }

    /**
     * Строка маршрута рейса id с проблемой problem; null - маршрута рейса нет среди действующих.
     *
     * @param onlyPlanned только неотмеченный маршрут рейса: отправленный - уже факт
     */
    private static Found routePlan(Data data, long id, boolean onlyPlanned, WagonProblem problem) {
        DbRec route = data.routes().get(id);
        if (route == null || onlyPlanned && route.getLong("trip_status_type") != TripStatus.PLANNED) {
            return null;
        }
        return new Found(routeKey(id), route.getDateTimeTZ("beg"), id, false, problem);
    }

    /**
     * Встречные проблемы планов вагонов wagons: строки планов, которые забирают вагоны у других планов. Ссылки заполнены.
     */
    public List<PlanProblem> taken(List<Long> wagons) throws Exception {
        if (wagons.isEmpty()) {
            return new ArrayList<>();
        }
        Data data = load(wagons, List.of());
        OffsetDateTime now = OffsetDateTime.now();
        List<Found> found = new ArrayList<>();
        for (long wagon : wagons) {
            collect(data, wagon, now).stream()
                    .filter(f -> f.problem().getWagonProblemType() == WagonProblemType.TAKEN)
                    .forEach(found::add);
        }
        return rows(found);
    }

    private List<PlanProblem> rows(List<Found> found) throws Exception {
        Map<String, PlanProblem> rows = new LinkedHashMap<>();
        for (Found f : found) {
            rows.computeIfAbsent(f.rowKey(), k -> {
                PlanProblem row = new PlanProblem();
                row.setDt(f.dt());
                row.setTripRoute(f.tripRoute() == null ? null : new TripRouteRef(f.tripRoute()));
                row.setTransfer(f.transfer());
                row.setProblems(new ArrayList<>());
                return row;
            }).getProblems().add(f.problem());
        }
        List<PlanProblem> res = new ArrayList<>(rows.values());
        res.sort(Comparator.comparing(PlanProblem::getDt));
        refResolver.resolve(res);
        return res;
    }

    private static List<WagonProblem> problems(Data data, Need need) {
        List<WagonProblem> problems = new ArrayList<>();
        for (Stay stay : data.stays().getOrDefault(need.wagon(), List.of())) {
            if (stay.tripRoute != need.tripRoute() && stay.overlaps(need.from(), need.to())) {
                problems.add(busy(data, need, stay));
            }
        }
        if (problems.isEmpty() && need.station() != null) {
            WagonProblem place = location(data, need);
            if (place != null) {
                problems.add(place);
            }
        }
        return problems;
    }

    // --- операция в памяти

    /**
     * Изменить загруженные данные вагона так, как их изменит сохранение change: убрать исправляемый или отрабатываемый
     * план, добавить пребывание вагона в маршруте рейса или закончить пребывание.
     */
    private static void apply(Data data, long wagon, Change change) {
        List<Stay> stays = data.stays().computeIfAbsent(wagon, k -> new ArrayList<>());
        boolean attach = change.changeType() == TripRouteWagonChangeType.ATTACH;
        List<DbRec> plans = waitingOf(data, wagon, attach);
        // исправляемый или отмечаемый план; факт без плана отрабатывает план вагона этого маршрута рейса
        DbRec old = plans.stream()
                .filter(p -> change.plan() != null ? p.getLong("id").longValue() == change.plan()
                        : change.fact() && p.getLong("trip_route") == change.tripRoute())
                .findFirst().orElse(null);
        if (old != null) {
            plans.remove(old);
            dropPlan(data, wagon, change.tripRoute(), attach, old.getDateTimeTZ("dt"));
        }
        // журналы вагона меняет только факт на маршруте рейса, который выполняется
        DbRec route = data.routes().get(change.tripRoute());
        boolean inProgress = route != null && route.getLong("trip_status_type") == TripStatus.IN_PROGRESS;
        DbRec place = data.places().get(wagon);
        if (attach) {
            Stay stay = new Stay();
            stay.tripRoute = change.tripRoute();
            stay.beg = change.time();
            stay.end = endAfter(data, wagon, change.tripRoute(), change.time());
            // прибытие маршрута рейса по плану уже прошло к прицепке: когда рейс прибудет, неизвестно - вагон в нём без
            // конца, как на схеме, а не пребывание, которое кончается раньше начала
            if (stay.end != null && !stay.end.isAfter(stay.beg)) {
                stay.end = null;
            }
            stays.add(stay);
            DbRec rec = rec(wagon, change);
            if (!change.fact()) {
                plans.add(rec);
                return;
            }
            rec.put("dbeg", change.time());
            List<DbRec> facts = new ArrayList<>(data.facts().getOrDefault(wagon, List.of()));
            facts.add(rec);
            data.facts().put(wagon, facts);
            List<DbRec> factAttaches = new ArrayList<>(data.factAttaches().getOrDefault(wagon, List.of()));
            factAttaches.removeIf(r -> r.getLong("trip_route") == change.tripRoute());
            factAttaches.add(rec);
            data.factAttaches().put(wagon, factAttaches);
            // расположение - «сейчас»: прицепка фактом позже текущего времени его не меняет, до неё вагон там, где
            // есть; после неё вагон занят пребыванием в маршруте рейса
            if (inProgress && !change.time().isAfter(OffsetDateTime.now())) {
                place.put("location_type", LocationType.TRIP);
                place.put("station", null);
                place.put("place", change.tripRoute());
            }
            return;
        }
        Stay own = stays.stream()
                .filter(s -> s.tripRoute == change.tripRoute() && !s.beg.isAfter(change.time())
                        && (s.end == null || !s.end.isBefore(change.time())))
                .max(Comparator.comparing(s -> s.beg)).orElse(null);
        // пребывания может не быть у вагона в маршруте рейса по факту: его закончила просроченная отцепка
        if (own != null) {
            own.end = change.time();
        } else if (!inRouteByFact(data, wagon, change.tripRoute())) {
            return;
        }
        if (!change.fact()) {
            plans.add(rec(wagon, change));
            return;
        }
        List<DbRec> facts = new ArrayList<>(data.facts().getOrDefault(wagon, List.of()));
        facts.removeIf(r -> r.getLong("trip_route") == change.tripRoute());
        data.facts().put(wagon, facts);
        if (inProgress) {
            place.put("location_type", LocationType.STATION);
            place.put("station", change.station());
            place.put("place", change.station());
        }
    }

    /** Ожидающие планы прицепки или отцепки вагона - списком, который можно менять. */
    private static List<DbRec> waitingOf(Data data, long wagon, boolean attach) {
        Map<Long, List<DbRec>> map = attach ? data.attaches() : data.detaches();
        List<DbRec> res = new ArrayList<>(map.getOrDefault(wagon, List.of()));
        map.put(wagon, res);
        return res;
    }

    /**
     * Убрать действие плана со временем dt из пребываний: у прицепки - пребывание, которое план начинает, у отцепки -
     * конец пребывания: вагон едет до следующей отцепки или прибытия.
     */
    private static void dropPlan(Data data, long wagon, long tripRoute, boolean attach, OffsetDateTime dt) {
        List<Stay> stays = data.stays().computeIfAbsent(wagon, k -> new ArrayList<>());
        if (attach) {
            stays.stream()
                    .filter(s -> s.tripRoute == tripRoute && !inRouteByFact(data, wagon, tripRoute)
                            && (s.end == null || s.end.isAfter(dt)))
                    .min(Comparator.comparing(s -> s.beg))
                    .ifPresent(stays::remove);
        } else {
            stays.stream()
                    .filter(s -> s.tripRoute == tripRoute && s.end != null && !s.end.isBefore(dt))
                    .min(Comparator.comparing(s -> s.end))
                    .ifPresent(s -> s.end = endAfter(data, wagon, tripRoute, dt));
        }
    }

    /** Снова ожидающий план. */
    private static void restore(Data data, long wagon, DbRec plan) {
        Change change = new Change(plan.getLong("trip_route"), plan.getInt("change_type"), false,
                plan.getDateTimeTZ("dt"), plan.getLong("place_station"), plan.getLong("id"));
        apply(data, wagon, change);
    }

    /** Убрать факт прицепки или отцепки из загруженных данных вагона. */
    private static void removeFact(Data data, long wagon, DbRec fact) {
        long tripRoute = fact.getLong("trip_route");
        OffsetDateTime dt = fact.getDateTimeTZ("dt");
        List<Stay> stays = data.stays().computeIfAbsent(wagon, k -> new ArrayList<>());
        List<DbRec> facts = new ArrayList<>(data.facts().getOrDefault(wagon, List.of()));
        data.facts().put(wagon, facts);
        boolean attach = fact.getInt("change_type") == TripRouteWagonChangeType.ATTACH;
        if (attach) {
            stays.removeIf(s -> s.tripRoute == tripRoute && !s.beg.isAfter(dt) && (s.end == null || s.end.isAfter(dt)));
            facts.removeIf(r -> r.getLong("trip_route") == tripRoute);
        } else {
            // вагон снова в маршруте рейса с прицепки, участие которой закончила отцепка
            Stay stay = new Stay();
            stay.tripRoute = tripRoute;
            stay.beg = data.factAttaches().getOrDefault(wagon, List.of()).stream()
                    .filter(r -> r.getLong("trip_route") == tripRoute)
                    .map(r -> r.getDateTimeTZ("dt"))
                    .findFirst().orElse(dt);
            stay.end = endAfter(data, wagon, tripRoute, stay.beg);
            stays.add(stay);
            DbRec rec = new DbRec();
            rec.put("wagon", wagon);
            rec.put("trip_route", tripRoute);
            rec.put("dbeg", stay.beg);
            facts.add(rec);
        }
        // факт менял журналы вагона: расположение возвращается к прежнему - прицепка в пути берёт вагон со станции
        if (fact.get("wagon_location") != null) {
            DbRec place = data.places().get(wagon);
            Long station = attach ? fact.getLong("place_station") : null;
            place.put("location_type", attach ? LocationType.STATION : LocationType.TRIP);
            place.put("station", station);
            place.put("place", attach ? station : tripRoute);
        }
    }

    /** Запись сохраняемой прицепки или отцепки с полями записи журнала. */
    private static DbRec rec(long wagon, Change change) {
        DbRec rec = new DbRec();
        rec.put("id", change.plan());
        rec.put("wagon", wagon);
        rec.put("trip_route", change.tripRoute());
        rec.put("dt", change.time());
        rec.put("place_station", change.station());
        return rec;
    }

    /** Вагон по ожидаемому составу в маршруте рейса в момент time: отцепка имеет смысл, только если вагон там. */
    private static boolean inRoute(Data data, long wagon, long tripRoute, OffsetDateTime time) {
        return data.stays().getOrDefault(wagon, List.of()).stream()
                .anyMatch(s -> s.tripRoute == tripRoute && !s.beg.isAfter(time)
                        && (s.end == null || !s.end.isBefore(time)));
    }

    private static boolean inRouteByFact(Data data, long wagon, long tripRoute) {
        return data.facts().getOrDefault(wagon, List.of()).stream()
                .anyMatch(r -> r.getLong("trip_route") == tripRoute);
    }

    /** Запланированная отцепка отцепляет вагон: он к её времени в маршруте рейса по ожидаемому составу или по факту. */
    private static boolean detaches(Data data, long wagon, DbRec detach) {
        long tripRoute = detach.getLong("trip_route");
        return inRoute(data, wagon, tripRoute, detach.getDateTimeTZ("dt")) || inRouteByFact(data, wagon, tripRoute);
    }

    /**
     * Конец пребывания вагона в маршруте рейса после time: первая запланированная отцепка, а если её нет - прибытие
     * маршрута рейса; null - маршрут рейса не среди действующих.
     */
    private static OffsetDateTime endAfter(Data data, long wagon, long tripRoute, OffsetDateTime time) {
        OffsetDateTime detach = data.detaches().getOrDefault(wagon, List.of()).stream()
                .filter(r -> r.getLong("trip_route") == tripRoute)
                .map(r -> r.getDateTimeTZ("dt"))
                .filter(dt -> dt.isAfter(time))
                .min(Comparator.naturalOrder()).orElse(null);
        if (detach != null) {
            return detach;
        }
        DbRec route = data.routes().get(tripRoute);
        return route == null ? null : route.getDateTimeTZ("fin");
    }

    /**
     * Потребности будущих планов вагона - как в готовности маршрута рейса: маршрут рейса, на отправлении которого вагон
     * едет (у выполняющегося - сейчас), и маршрут рейса, который прицепляет вагон планом на остановке.
     */
    private static List<PlanNeed> planNeeds(Data data, long wagon, OffsetDateTime now) {
        List<PlanNeed> res = new ArrayList<>();
        // пребывания вагона в одном маршруте рейса могут быть разделены отцепкой: маршрут рейса - один раз
        Set<Long> seen = new HashSet<>();
        for (Stay stay : data.stays().getOrDefault(wagon, List.of())) {
            DbRec route = data.routes().get(stay.tripRoute);
            if (route == null || seen.contains(stay.tripRoute)) {
                continue;
            }
            boolean inProgress = route.getLong("trip_status_type") == TripStatus.IN_PROGRESS;
            OffsetDateTime beg = route.getDateTimeTZ("beg");
            OffsetDateTime fin = route.getDateTimeTZ("fin");
            // у выполняющегося - сейчас; вагон, который по факту прицепили после планового отправления неотмеченного
            // маршрута рейса, едет этим маршрутом
            OffsetDateTime joined = factDt(data, wagon, stay);
            OffsetDateTime departure = inProgress ? now : joined != null && joined.isAfter(beg) ? joined : beg;
            // отцепка в пути (плановая отцепка до прибытия) - штатно: дальше вагон маршруту рейса не нужен
            OffsetDateTime last = stay.end != null && stay.end.isBefore(fin) ? stay.end : fin;
            OffsetDateTime to = last.isAfter(departure) ? last : departure.plusMinutes(1);
            if (!stay.beg.isAfter(departure) && (stay.end == null || stay.end.isAfter(departure))) {
                Long station = inProgress ? null : route.getLong("departure_station");
                seen.add(stay.tripRoute);
                res.add(new PlanNeed(new Need(wagon, stay.tripRoute, station, departure, to), beg, stay.tripRoute));
            } else if (stay.beg.isAfter(departure)) {
                // прицепка на остановке в пути, а также после прибытия по расписанию (к поезду маршрута рейса на станции
                // прибытия): вагон нужен на станции прицепки к её времени
                OffsetDateTime attachTo = to.isAfter(stay.beg) ? to : stay.beg.plusMinutes(1);
                data.attaches().getOrDefault(wagon, List.of()).stream()
                        .filter(a -> a.getLong("trip_route") == stay.tripRoute
                                && a.getDateTimeTZ("dt").isEqual(stay.beg))
                        .findFirst()
                        .ifPresent(a -> {
                            seen.add(stay.tripRoute);
                            res.add(new PlanNeed(new Need(wagon, stay.tripRoute, a.getLong("place_station"),
                                    stay.beg, attachTo), beg, stay.tripRoute));
                        });
            }
        }
        return res;
    }

    /**
     * Вагон доезжает маршрутом рейса до прибытия: он в составе к прибытию по расписанию, а у неотмеченного - и тогда,
     * когда его по факту прицепили позже: отметить отправление можно только после прицепки.
     */
    private static boolean rides(Data data, long wagon, Stay stay, DbRec route) {
        OffsetDateTime fin = route.getDateTimeTZ("fin");
        if (stay.end != null && stay.end.isBefore(fin)) {
            return false;
        }
        return stay.beg.isBefore(fin)
                || route.getLong("trip_status_type") == TripStatus.PLANNED && factDt(data, wagon, stay) != null;
    }

    /** Неотмеченные маршруты рейса, которыми по ожидаемому составу едет вагон, по отправлению. */
    static List<DbRec> plannedRoutes(Data data, long wagon) {
        Map<Long, DbRec> res = new LinkedHashMap<>();
        for (Stay stay : data.stays().getOrDefault(wagon, List.of())) {
            DbRec route = data.routes().get(stay.tripRoute);
            if (route == null) {
                continue;
            }
            OffsetDateTime beg = route.getDateTimeTZ("beg");
            if (route.getLong("trip_status_type") == TripStatus.PLANNED
                    && (stay.end == null || stay.end.isAfter(beg))
                    && (!stay.beg.isAfter(beg) || factDt(data, wagon, stay) != null)) {
                res.put(stay.tripRoute, route);
            }
        }
        return res.values().stream()
                .sorted(Comparator.<DbRec, OffsetDateTime>comparing(t -> t.getDateTimeTZ("beg")))
                .toList();
    }

    /** Время записи участия по факту, если stay - нынешнее пребывание вагона в маршруте рейса; иначе null. */
    private static OffsetDateTime factDt(Data data, long wagon, Stay stay) {
        return data.facts().getOrDefault(wagon, List.of()).stream()
                .filter(r -> r.getLong("trip_route") == stay.tripRoute)
                .map(r -> r.getDateTimeTZ("dbeg"))
                .filter(dt -> dt != null && !stay.beg.isAfter(dt) && (stay.end == null || stay.end.isAfter(dt)))
                .findFirst().orElse(null);
    }

    // --- загрузка

    private Map<Long, List<Stay>> stays(List<Long> wagons) throws Exception {
        List<DbRec> records = db.loadList("trip_route_wagon", Map.of("wagon", wagons, "kind", TripRouteWagonKind.PLAN))
                .stream()
                .sorted(Comparator.<DbRec, OffsetDateTime>comparing(r -> r.getDateTimeTZ("dbeg")))
                .toList();
        Map<Long, List<Stay>> res = new LinkedHashMap<>();
        for (DbRec r : records) {
            List<Stay> list = res.computeIfAbsent(r.getLong("wagon"), k -> new ArrayList<>());
            long tripRoute = r.getLong("trip_route");
            OffsetDateTime beg = r.getDateTimeTZ("dbeg");
            OffsetDateTime end = r.get("dend") == null ? null : r.getDateTimeTZ("dend");
            // смена позиции в том же маршруте рейса продолжает пребывание
            Stay prev = list.stream()
                    .filter(s -> s.tripRoute == tripRoute && s.end != null && s.end.isEqual(beg))
                    .findFirst().orElse(null);
            if (prev != null) {
                prev.end = end;
                continue;
            }
            Stay stay = new Stay();
            stay.tripRoute = tripRoute;
            stay.beg = beg;
            stay.end = end;
            list.add(stay);
        }
        return res;
    }

    /** Открытые записи участия вагонов по факту: в каких маршрутах рейса вагоны сейчас. */
    private List<DbRec> facts(List<Long> wagons) throws Exception {
        Map<String, Object> params = new HashMap<>();
        params.put("wagon", wagons);
        params.put("kind", TripRouteWagonKind.FACT);
        params.put("dend", null);
        return db.loadList("trip_route_wagon", params);
    }

    /** @param extraRoutes маршруты рейса, которые нужны, даже если вагонов в них нет */
    Data load(List<Long> wagons, List<Long> extraRoutes) throws Exception {
        Map<Long, List<Stay>> stays = stays(wagons);
        List<DbRec> factList = facts(wagons);
        Map<Long, List<DbRec>> facts = UtDb.collectGroupBy_records(factList, "wagon");
        Map<Long, List<DbRec>> factAttaches = UtDb.collectGroupBy_records(db.loadSql(WagonProblemSql.lastAttaches(),
                Map.of("wagons", wagons, "fact", TripRouteWagonKind.FACT, "attach", TripRouteWagonChangeType.ATTACH)),
                "wagon");
        Map<Long, List<DbRec>> attaches = waiting(wagons, TripRouteWagonChangeType.ATTACH);
        Map<Long, List<DbRec>> detaches = waiting(wagons, TripRouteWagonChangeType.DETACH);
        List<Long> ids = Stream.of(
                        stays.values().stream().flatMap(List::stream).map(s -> s.tripRoute),
                        factList.stream().map(r -> r.getLong("trip_route")),
                        attaches.values().stream().flatMap(List::stream).map(r -> r.getLong("trip_route")),
                        detaches.values().stream().flatMap(List::stream).map(r -> r.getLong("trip_route")),
                        extraRoutes.stream())
                .flatMap(s -> s).distinct().toList();
        Map<Long, DbRec> routes = new HashMap<>();
        if (!ids.isEmpty()) {
            for (DbRec r : db.loadSql(WagonProblemSql.routes(), Map.of("ids", ids, "states", ACTIVE))) {
                routes.put(r.getLong("id"), r);
            }
        }
        Map<Long, DbRec> place = new HashMap<>();
        for (DbRec r : db.loadSql(CompositionSql.wagons(), Map.of("wagons", wagons))) {
            place.put(r.getLong("wagon"), r);
        }
        Map<Long, List<DbRec>> transfers = UtDb.collectGroupBy_records(db.loadList("transfer_wagon",
                        Map.of("wagon", wagons, "kind", TransferKind.PLAN, "plan_status", TransferPlanStatus.WAITING)),
                "wagon");
        return new Data(stays, facts, factAttaches, routes, attaches, detaches, place, sectionService.sections(),
                transfers, placeSections("depot"), placeSections("yard"));
    }

    /** Участки депо или парков отстоя. */
    private Map<Long, Long> placeSections(String table) throws Exception {
        Map<Long, Long> res = new HashMap<>();
        for (DbRec r : db.loadList(table, Map.of())) {
            res.put(r.getLong("id"), r.getLong("section"));
        }
        return res;
    }

    /**
     * Ожидающие планы прицепки или отцепки вагонов на маршрутах рейса по вагонам. Отцепка от поезда вне рейса
     * расположение не меняет и в расчёт не входит.
     */
    private Map<Long, List<DbRec>> waiting(List<Long> wagons, int changeType) throws Exception {
        List<DbRec> list = journalStore.wagonChanges(Map.of("wagon", wagons, "kind", TripRouteWagonKind.PLAN,
                        "plan_status", TripRouteWagonPlanStatus.WAITING, "change_type", changeType)).stream()
                .filter(r -> r.get("trip_route") != null)
                .toList();
        return UtDb.collectGroupBy_records(list, "wagon");
    }

    // --- занятость

    private static WagonProblem busy(Data data, Need need, Stay stay) {
        WagonProblem p = problem(need, WagonProblemType.BUSY);
        p.setCompetition(true);
        p.setTripRoute(new TripRouteRef(stay.tripRoute));
        p.setDbeg(stay.beg);
        p.setDend(stay.end);
        if (stay.end != null) {
            DbRec route = data.routes().get(stay.tripRoute);
            p.setDendStation(data.detaches().getOrDefault(need.wagon(), List.of()).stream()
                    .filter(r -> r.getLong("trip_route") == stay.tripRoute && r.getDateTimeTZ("dt").isEqual(stay.end))
                    .map(r -> r.getLong("place_station"))
                    .findFirst()
                    .orElse(route == null ? null : route.getLong("arrival_station")));
        }
        // вагон в этом маршруте рейса по факту: прицепка выполнена, её время - из журнала
        if (inRouteByFact(data, need.wagon(), stay.tripRoute)) {
            p.setFact(true);
            p.setCompetition(false);
            data.factAttaches().getOrDefault(need.wagon(), List.of()).stream()
                    .filter(r -> r.getLong("trip_route") == stay.tripRoute)
                    .findFirst()
                    .ifPresent(r -> p.setDbeg(r.getDateTimeTZ("dt")));
        }
        return p;
    }

    // --- расположение

    private static WagonProblem location(Data data, Need need) {
        Spot spot = spot(data, need.wagon(), need.from(), null);
        boolean onStation = spot.locationType() != null && spot.locationType() == LocationType.STATION;
        if (onStation && Objects.equals(spot.station(), need.station())) {
            return null;
        }
        Long needSection = data.sections().get(need.station());
        // место того же участка - достаточно передачи (с другой станции участка, из депо или парка отстоя), другой
        // участок - нужен перегоночный рейс
        int type = spot.section() != null && spot.section().equals(needSection)
                ? (onStation ? WagonProblemType.STATION : WagonProblemType.YARD) : WagonProblemType.SECTION;
        WagonProblem p = problem(need, type);
        p.setLocationType(spot.locationType());
        p.setPlace(spot.place());
        p.setStation(spot.station());
        p.setNeedStation(need.station());
        p.setCompetition(byPlan(data, spot.moved()));
        setCause(p, data, spot.moved());
        return p;
    }

    /** Что мешает плану передачи transfer: вагон в это время в маршруте рейса или не в расположении «откуда». */
    private static List<WagonProblem> transferProblems(Data data, long wagon, DbRec transfer) {
        OffsetDateTime dt = transfer.getDateTimeTZ("dt");
        Need need = new Need(wagon, 0, null, dt, dt.plusMinutes(1));
        List<WagonProblem> res = new ArrayList<>(problems(data, need));
        // вагон по факту прицепили после планового времени неотмеченной передачи: он в маршруте рейса, пока отцепка не
        // запланирована раньше передачи
        for (DbRec fact : data.facts().getOrDefault(wagon, List.of())) {
            long tripRoute = fact.getLong("trip_route");
            OffsetDateTime joined = fact.getDateTimeTZ("dbeg");
            boolean detached = data.detaches().getOrDefault(wagon, List.of()).stream()
                    .anyMatch(r -> r.getLong("trip_route") == tripRoute && !r.getDateTimeTZ("dt").isAfter(dt));
            if (!joined.isBefore(need.to()) && !detached) {
                Stay stay = new Stay();
                stay.tripRoute = tripRoute;
                stay.beg = joined;
                res.add(busy(data, need, stay));
            }
        }
        TransferPlace from = new TransferPlace(transfer.getLong("from_station"), transfer.getLong("from_depot"),
                transfer.getLong("from_yard"));
        if (!res.isEmpty()) {
            // вагон в рейсе: сообщение называет и то место, где по плану передачи он должен быть
            for (WagonProblem p : res) {
                p.setNeedLocationType(from.locationType());
                p.setNeedPlace(placeId(from));
            }
            return res;
        }
        Spot spot = spot(data, wagon, dt, transfer);
        if (spot.locationType() != null && spot.locationType() == from.locationType()
                && Objects.equals(spot.place(), placeId(from))) {
            return res;
        }
        WagonProblem p = problem(need, WagonProblemType.PLACE);
        p.setLocationType(spot.locationType());
        p.setPlace(spot.place());
        p.setStation(spot.station());
        p.setNeedLocationType(from.locationType());
        p.setNeedPlace(placeId(from));
        p.setCompetition(byPlan(data, spot.moved()));
        setCause(p, data, spot.moved());
        res.add(p);
        return res;
    }

    /**
     * Где вагон в момент at по планам: по последнему событию планов не позже at, нет такого - где сейчас.
     *
     * @param except план передачи, который не учитывается; null - учитываются все
     */
    private static Spot spot(Data data, long wagon, OffsetDateTime at, DbRec except) {
        DbRec info = data.places().get(wagon);
        Spot current = new Spot(info.getLong("location_type"), info.getLong("place"), info.getLong("station"),
                info.getLong("section"), null);
        OffsetDateTime last = null;
        Long planned = null;
        Long route = null;
        boolean arrival = false;
        DbRec transferred = null;
        for (Stay stay : data.stays().getOrDefault(wagon, List.of())) {
            DbRec r = data.routes().get(stay.tripRoute);
            if (r == null) {
                continue;
            }
            OffsetDateTime fin = r.getDateTimeTZ("fin");
            if (rides(data, wagon, stay, r) && !fin.isAfter(at) && (last == null || fin.isAfter(last))) {
                last = fin;
                planned = r.getLong("arrival_station");
                route = stay.tripRoute;
                arrival = true;
            }
        }
        for (DbRec detach : data.detaches().getOrDefault(wagon, List.of())) {
            OffsetDateTime dt = detach.getDateTimeTZ("dt");
            if (detaches(data, wagon, detach) && !dt.isAfter(at) && (last == null || !dt.isBefore(last))) {
                last = dt;
                planned = detach.getLong("place_station");
                route = detach.getLong("trip_route");
                arrival = false;
            }
        }
        for (DbRec transfer : data.transfers().getOrDefault(wagon, List.of())) {
            OffsetDateTime dt = transfer.getDateTimeTZ("dt");
            if (transfer != except && !dt.isAfter(at) && (last == null || !dt.isBefore(last))) {
                last = dt;
                transferred = transfer;
            }
        }
        if (last == null) {
            return current;
        }
        if (transferred != null) {
            TransferPlace to = new TransferPlace(transferred.getLong("to_station"), transferred.getLong("to_depot"),
                    transferred.getLong("to_yard"));
            return new Spot(to.locationType(), placeId(to), to.station(), sectionOf(data, to),
                    new Move(last, null, false, true));
        }
        return new Spot((long) LocationType.STATION, planned, planned, data.sections().get(planned),
                new Move(last, route, arrival, false));
    }

    static Long placeId(TransferPlace place) {
        return place.station() != null ? place.station() : place.depot() != null ? place.depot() : place.yard();
    }

    private static Long sectionOf(Data data, TransferPlace place) {
        if (place.station() != null) {
            return data.sections().get(place.station());
        }
        return place.depot() != null ? data.depotSections().get(place.depot())
                : data.yardSections().get(place.yard());
    }

    /** Вагон переместил план: отцепка, передача или прибытие неотмеченного маршрута рейса; отправленный - уже факт. */
    private static boolean byPlan(Data data, Move moved) {
        if (moved == null) {
            return false;
        }
        if (!moved.arrival()) {
            return true;
        }
        DbRec route = data.routes().get(moved.tripRoute());
        return route != null && route.getLong("trip_status_type") == TripStatus.PLANNED;
    }

    /** Почему вагон окажется в расположении неготовности p: событие планов moved или текущее расположение. */
    private static void setCause(WagonProblem p, Data data, Move moved) {
        if (moved != null) {
            p.setCauseDt(moved.dt());
            if (moved.transfer()) {
                p.setCauseType(WagonLocationCause.TRANSFER);
                return;
            }
            p.setCauseType(moved.arrival() ? WagonLocationCause.ARRIVAL : WagonLocationCause.DETACH);
            p.setCauseTripRoute(new TripRouteRef(moved.tripRoute()));
            return;
        }
        p.setCauseType(WagonLocationCause.CURRENT);
        if (UtCnv.toLong(p.getLocationType()) != LocationType.TRIP || p.getPlace() == null) {
            return;
        }
        p.setCauseTripRoute(new TripRouteRef(p.getPlace()));
        DbRec route = data.routes().get(p.getPlace());
        if (route != null) {
            p.setCauseDt(route.getDateTimeTZ("fin"));
            p.setCauseStation(route.getLong("arrival_station"));
        }
    }

    private static WagonProblem problem(Need need, int type) {
        WagonProblem p = new WagonProblem();
        p.setWagon(new WagonRef(need.wagon()));
        p.setWagonProblemType(type);
        // любая неготовность вагона мешает маршруту рейса отправиться: красный уровень
        p.setReadinessLevel(ReadinessLevel.CRITICAL);
        p.setNeedDt(need.from());
        return p;
    }

}
