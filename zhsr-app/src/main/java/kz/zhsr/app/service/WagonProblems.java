package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kiscore.utils.UtCnv;
import kz.kis.kiscore.utils.UtDb;
import kz.kis.kisdbtools.ref.RefResolver;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.constants.ReadinessLevel;
import kz.zhsr.app.constants.TrainWagonChangeType;
import kz.zhsr.app.constants.TrainWagonPlanStatus;
import kz.zhsr.app.constants.TransferKind;
import kz.zhsr.app.constants.TransferPlanStatus;
import kz.zhsr.app.constants.WagonLocationCause;
import kz.zhsr.app.constants.WagonProblemType;
import kz.zhsr.app.dto.ref.TrainRef;
import kz.zhsr.app.dto.ref.TripRef;
import kz.zhsr.app.dto.ref.WagonRef;
import kz.zhsr.app.dto.train.PlanProblem;
import kz.zhsr.app.dto.train.WagonProblem;
import kz.zhsr.app.dto.wagon.TransferChainStep;
import kz.zhsr.app.dto.wagon.TransferPlace;
import kz.zhsr.core.constants.LocationType;
import kz.zhsr.core.constants.TrainWagonKind;
import kz.zhsr.core.constants.TripStatus;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Неготовность вагонов по планам - один расчёт для проверок прицепки и отцепки, предупреждений диалогов, готовности
 * рейса и списка проблем планов. Планы считаются будущим, которое сбудется: расчёт идёт по ожидаемому составу поездов (train_wagon,
 * слой «план»).
 * <p>
 * Занятость - пребывание вагона в другом поезде, которое пересекается с нужным промежутком времени. Расположение
 * проверяется, только если занятости нет. Расположение в будущем - текущее расположение, к которому по порядку времени
 * применены запланированные отцепки вагона (вагон на станции отцепки), прибытия рейсов поездов, в которых вагон едет
 * (вагон на станции прибытия), и запланированные передачи вагона (вагон в расположении «куда»).
 * <p>
 * Текущее время на планы не влияет: просроченный план действует в свой плановый момент, пока его не отметят или не
 * отменят.
 * <p>
 * Противоречие - пересечение двух пребываний, которое не исправить новой отцепкой: у начавшегося раньше пребывания
 * конец уже известен, или оба начинаются в одно время. Если у начавшегося раньше пребывания конца нет, план
 * незавершён - не хватает отцепки: это неготовность, а не отказ.
 */
@Component
public class WagonProblems {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd.MM HH:mm");

    private static final List<Long> TRIPS = List.of(TripStatus.PLANNED, TripStatus.IN_PROGRESS);

    /**
     * Где и когда нужен вагон.
     *
     * @param train   поезд, в котором вагон нужен: пребывание вагона в этом поезде занятостью не считается
     * @param station станция, на которой вагон нужен ко времени from; null - расположение не проверяется
     * @param from    начало промежутка
     * @param to      конец промежутка; null - без конца
     */
    public record Need(long wagon, long train, Long station, OffsetDateTime from, OffsetDateTime to) {
    }

    /**
     * Прицепка или отцепка, которую пользователь собирается сохранить.
     *
     * @param changeType   константы TrainWagonChangeType
     * @param fact         true - факт, false - план
     * @param time         время прицепки или отцепки
     * @param station      станция; null - у отцепки: станция, на которой вагон сейчас
     * @param routeStation остановка маршрута рейса; null - вне рейса
     * @param plan         исправляемый или отмечаемый план (train_wagon_change.id); null - новая запись
     */
    public record Change(long train, int changeType, boolean fact, OffsetDateTime time, Long station,
                         Long routeStation, Long plan) {
    }

    /**
     * Последнее перед нужным временем перемещение вагона по планам: прибытие рейса trip, отцепка от train или передача
     * (transfer).
     */
    private record Move(OffsetDateTime dt, Long trip, Long train, boolean transfer) {
    }

    /** Где вагон в нужный момент: расположение, станция (null - не станция), участок; moved - null: не перемещался. */
    private record Spot(Long locationType, Long place, Long station, Long section, Move moved) {
    }

    /** Потребность одного из будущих планов вагона: рейса или плановой прицепки вне рейса. */
    private record PlanNeed(Need need, OffsetDateTime dt, Long trip, Long trainWagonChange) {
    }

    /** Пребывание вагона в поезде по ожидаемому составу: подряд идущие записи участия одним промежутком. */
    static final class Stay {
        long train;
        OffsetDateTime beg;
        /** null - отцепка не запланирована */
        OffsetDateTime end;

        boolean overlaps(OffsetDateTime from, OffsetDateTime to) {
            return (to == null || beg.isBefore(to)) && (end == null || end.isAfter(from));
        }
    }

    /**
     * Данные расчёта по набору вагонов: загружаются списками, без запросов на каждый вагон. facts, factAttaches,
     * attaches, trips и detaches - записи по вагону (trips - по поезду); attaches, detaches и transfers - ожидающие планы.
     */
    record Data(Map<Long, List<Stay>> stays, Map<Long, List<DbRec>> facts,
                        Map<Long, List<DbRec>> factAttaches, Map<Long, List<DbRec>> trips,
                        Map<Long, List<DbRec>> attaches, Map<Long, List<DbRec>> detaches, Map<Long, DbRec> places,
                        Map<Long, Long> sections, Map<Long, List<DbRec>> transfers, Map<Long, Long> depotSections,
                        Map<Long, Long> yardSections) {
    }

    private final Db db;
    private final RefResolver refResolver;

    private final TrainJournalStore journalStore;
    private final SectionService sectionService;

    public WagonProblems(Db db, RefResolver refResolver, TrainJournalStore journalStore,
                         SectionService sectionService) {
        this.sectionService = sectionService;
        this.journalStore = journalStore;
        this.db = db;
        this.refResolver = refResolver;
    }

    /**
     * Неготовности по каждой потребности: список того же размера и порядка, что needs; у готового вагона - пустой.
     * Ссылки на вагон, поезд и рейс заполнены.
     */
    public List<List<WagonProblem>> find(List<Need> needs) throws Exception {
        if (needs.isEmpty()) {
            return List.of();
        }
        Data data = load(needs.stream().map(Need::wagon).distinct().toList(), null);
        List<List<WagonProblem>> res = needs.stream().map(need -> problems(data, need)).toList();
        refResolver.resolve(res);
        return res;
    }

    /**
     * Занятость вагонов по факту: поезда, в которых вагоны находятся сейчас, с запланированной после настоящего момента
     * отцепкой. Ссылки заполнены.
     */
    public List<WagonProblem> factBusy(List<Long> wagons) throws Exception {
        Data data = load(wagons, null);
        OffsetDateTime now = OffsetDateTime.now();
        List<WagonProblem> res = new ArrayList<>();
        for (long wagon : wagons) {
            Need need = new Need(wagon, 0, null, now, now.plusMinutes(1));
            for (DbRec fact : data.facts().getOrDefault(wagon, List.of())) {
                Stay stay = new Stay();
                stay.train = fact.getLong("train");
                stay.beg = fact.getDateTimeTZ("dbeg");
                stay.end = detachAfter(data, wagon, stay.train, now);
                res.add(busy(data, need, stay));
            }
        }
        refResolver.resolve(res);
        return res;
    }

    /**
     * Неготовности ожидающих планов передачи (записи transfer_wagon): список того же размера и порядка, что plans; у
     * выполнимого плана - пустой. Ссылки на вагон, поезд и рейс заполнены.
     */
    public List<List<WagonProblem>> findTransfers(List<DbRec> plans) throws Exception {
        if (plans.isEmpty()) {
            return List.of();
        }
        Data data = load(plans.stream().map(p -> p.getLong("wagon")).distinct().toList(), null);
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
     * загруженным данным в памяти (в БД ничего не пишется), затем считаются неготовности всех рейсов в статусе «план» и
     * «выполняется» и плановых прицепок вне рейса этих вагонов, включая сохраняемую. Можно ли сохранить операцию, расчёт
     * не решает. Строка - рейс или плановая прицепка вне рейса, у которых есть неготовности, по времени.
     */
    public List<PlanProblem> preview(Change change, List<Long> wagons) throws Exception {
        return preview(wagons, change.train(), (data, wagon) -> apply(data, wagon, change, factTrip(data, change)));
    }

    /** То же при отмене ожидающего плана прицепки или отцепки (запись train_wagon_change). */
    public List<PlanProblem> previewCancel(DbRec plan) throws Exception {
        boolean attach = plan.getInt("change_type") == TrainWagonChangeType.ATTACH;
        long train = plan.getLong("train");
        return preview(List.of(plan.getLong("wagon")), train, (data, wagon) -> {
            List<DbRec> plans = waitingOf(data, wagon, attach);
            if (plans.removeIf(p -> p.getLong("id").equals(plan.getLong("id")))) {
                dropPlan(data, wagon, train, attach, plan.getDateTimeTZ("dt"));
            }
        });
    }

    /** То же при возврате отменённого плана прицепки или отцепки. */
    public List<PlanProblem> previewRestore(DbRec plan) throws Exception {
        return preview(List.of(plan.getLong("wagon")), plan.getLong("train"),
                (data, wagon) -> restore(data, wagon, plan));
    }

    /**
     * То же при удалении факта прицепки или отцепки: факта как не было - вагон снова не в поезде или снова в поезде, а
     * отработанный фактом план снова ожидает.
     */
    public List<PlanProblem> previewUndo(DbRec fact) throws Exception {
        long train = fact.getLong("train");
        Long planId = fact.getLong("plan");
        DbRec plan = planId == null || planId == 0 ? null : journalStore.load(planId);
        return preview(List.of(fact.getLong("wagon")), train, (data, wagon) -> {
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
        return preview(wagons, null, (data, wagon) -> {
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
     * Цепочки событий вагонов до расположения target: текущее расположение, прицепки, прибытия рейсов, отцепки и
     * передачи по ожидающим планам. Вагон стоит в target и не уходит оттуда - цепочки нет (пустая).
     */
    public Map<Long, Chain> chains(List<Long> wagons, TransferPlace target) throws Exception {
        if (wagons.isEmpty()) {
            return Map.of();
        }
        Data data = load(wagons, null);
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
            current.setTrip(new TripRef(current.getPlace()));
        }
        List<TransferChainStep> events = new ArrayList<>();
        for (DbRec attach : data.attaches().getOrDefault(wagon, List.of())) {
            TransferChainStep step = event(WagonLocationCause.ATTACH, attach.getDateTimeTZ("dt"));
            step.setTrain(new TrainRef(attach.getLong("train")));
            step.setStation(attach.getLong("station"));
            events.add(step);
        }
        Set<Long> arrivals = new HashSet<>();
        for (Stay stay : data.stays().getOrDefault(wagon, List.of())) {
            for (DbRec trip : data.trips().getOrDefault(stay.train, List.of())) {
                OffsetDateTime fin = trip.getDateTimeTZ("fin");
                if (rides(data, wagon, stay, trip) && arrivals.add(trip.getLong("id"))) {
                    TransferChainStep step = event(WagonLocationCause.ARRIVAL, fin);
                    step.setTrain(new TrainRef(stay.train));
                    step.setTrip(new TripRef(trip.getLong("id")));
                    step.setLocationType((long) LocationType.STATION);
                    step.setPlace(trip.getLong("arrival_station"));
                    events.add(step);
                }
            }
        }
        for (DbRec detach : data.detaches().getOrDefault(wagon, List.of())) {
            if (!detaches(data, wagon, detach)) {
                continue;
            }
            TransferChainStep step = event(WagonLocationCause.DETACH, detach.getDateTimeTZ("dt"));
            step.setTrain(new TrainRef(detach.getLong("train")));
            step.setLocationType((long) LocationType.STATION);
            step.setPlace(detach.getLong("station"));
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

    private List<PlanProblem> preview(List<Long> wagons, Long train, DataChange change) throws Exception {
        return preview(wagons, train, change, false);
    }

    /**
     * @param onlyNew показать только проблемы, которых до изменения не было: конфликт вводимого плана с другими планами
     *                или фактом, а не прежние неготовности вагонов
     */
    private List<PlanProblem> preview(List<Long> wagons, Long train, DataChange change, boolean onlyNew)
            throws Exception {
        if (wagons.isEmpty()) {
            return new ArrayList<>();
        }
        Data data = load(wagons, train);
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

    /** Проблема вагона в строке плана: рейса, прицепки вне рейса или передачи. */
    private record Found(String rowKey, OffsetDateTime dt, Long train, Long trip, Long change, boolean transfer,
                         WagonProblem problem) {

        /** Одна и та же проблема до и после изменения - по строке, виду и месту. */
        String id() {
            WagonProblem p = problem;
            return rowKey + "|" + p.getWagon().getId() + "|" + p.getWagonProblemType() + "|" + p.getLocationType()
                    + "|" + p.getPlace() + "|" + p.getNeedDt().toInstant() + "|"
                    + (p.getTrain() == null ? null : p.getTrain().getId()) + "|" + p.getDbeg() + "|" + p.getDend();
        }
    }

    /**
     * Все проблемы вагона по будущим планам: рейсов, прицепок вне рейса и передач, - и встречные проблемы планов,
     * которые забирают вагон у этих планов.
     */
    private static List<Found> collect(Data data, long wagon, OffsetDateTime now) {
        List<Found> res = new ArrayList<>();
        for (PlanNeed plan : planNeeds(data, wagon, now)) {
            String key = plan.trip() != null ? "trip " + plan.trip()
                    : plan.need().train() + " " + plan.trainWagonChange() + " " + plan.dt().toInstant();
            for (WagonProblem p : problems(data, plan.need())) {
                res.add(new Found(key, plan.dt(), plan.need().train(), plan.trip(), plan.trainWagonChange(), false, p));
            }
        }
        for (DbRec transfer : data.transfers().getOrDefault(wagon, List.of())) {
            OffsetDateTime dt = transfer.getDateTimeTZ("dt");
            for (WagonProblem p : transferProblems(data, wagon, transfer)) {
                res.add(new Found("transfer " + dt.toInstant(), dt, null, null, null, true, p));
            }
        }
        res.addAll(taken(data, wagon, res));
        return res;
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
            boolean seen = found.train() != null && direct.stream().anyMatch(d -> d.rowKey().equals(cause.rowKey())
                    && d.problem().getTrain() != null && d.problem().getTrain().getId() == found.train());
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
        back.setTrip(found.trip() == null ? null : new TripRef(found.trip()));
        back.setTrain(found.train() == null ? null : new TrainRef(found.train()));
        if (p.getWagonProblemType() == WagonProblemType.BUSY) {
            if (p.isFact()) {
                return null;
            }
            long train = p.getTrain().getId();
            if (p.getTrip() != null) {
                return tripPlan(data, p.getTrip().getId(), back);
            }
            return journalPlan(data.attaches(), wagon, train, p.getDbeg(), back);
        }
        back.setLocationType(p.getLocationType());
        back.setPlace(p.getPlace());
        back.setStation(p.getStation());
        if (p.getCauseType() == null) {
            return null;
        }
        return switch (p.getCauseType()) {
            case WagonLocationCause.ARRIVAL -> tripPlan(data, p.getCauseTrip().getId(), back);
            case WagonLocationCause.DETACH -> journalPlan(data.detaches(), wagon, p.getCauseTrain().getId(),
                    p.getCauseDt(), back);
            case WagonLocationCause.TRANSFER -> new Found("transfer " + p.getCauseDt().toInstant(), p.getCauseDt(),
                    null, null, null, true, back);
            default -> null;
        };
    }

    /** Строка неотмеченного рейса; отправленный рейс - уже факт. */
    private static Found tripPlan(Data data, long id, WagonProblem problem) {
        return data.trips().values().stream().flatMap(List::stream)
                .filter(t -> t.getLong("id") == id && t.getLong("trip_status_type") == TripStatus.PLANNED)
                .findFirst()
                .map(t -> new Found("trip " + id, t.getDateTimeTZ("beg"), t.getLong("train"), id, null, false,
                        problem))
                .orElse(null);
    }

    /** Строка плана прицепки или отцепки вагона от поезда train со временем dt. */
    private static Found journalPlan(Map<Long, List<DbRec>> plans, long wagon, long train, OffsetDateTime dt,
                                     WagonProblem problem) {
        return plans.getOrDefault(wagon, List.of()).stream()
                .filter(r -> r.getLong("train") == train && r.getDateTimeTZ("dt").isEqual(dt))
                .findFirst()
                .map(r -> new Found(train + " " + r.getLong("id") + " " + dt.toInstant(), dt, train, null,
                        r.getLong("id"), false, problem))
                .orElse(null);
    }

    /**
     * Встречные проблемы планов вагонов wagons: строки планов, которые забирают вагоны у других планов. Ссылки заполнены.
     */
    public List<PlanProblem> taken(List<Long> wagons) throws Exception {
        if (wagons.isEmpty()) {
            return new ArrayList<>();
        }
        Data data = load(wagons, null);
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
                row.setTrain(f.train() == null ? null : new TrainRef(f.train()));
                row.setTrip(f.trip() == null ? null : new TripRef(f.trip()));
                row.setTrainWagonChange(f.change());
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
            if (stay.train != need.train() && stay.overlaps(need.from(), need.to())) {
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
     * план, добавить пребывание вагона в поезде или закончить пребывание.
     */
    private static void apply(Data data, long wagon, Change change, Long factTrip) {
        List<Stay> stays = data.stays().computeIfAbsent(wagon, k -> new ArrayList<>());
        boolean attach = change.changeType() == TrainWagonChangeType.ATTACH;
        List<DbRec> plans = waitingOf(data, wagon, attach);
        // исправляемый или отмечаемый план; факт без плана отрабатывает план вагона в этом поезде - того же рейса или
        // наступивший
        DbRec old = plans.stream()
                .filter(p -> change.plan() != null ? p.getLong("id").longValue() == change.plan()
                        : change.fact() && p.getLong("train") == change.train()
                        && (factTrip != null && factTrip.equals(p.getLong("trip"))
                        || !p.getDateTimeTZ("dt").isAfter(change.time())))
                .findFirst().orElse(null);
        if (old != null) {
            plans.remove(old);
            dropPlan(data, wagon, change.train(), attach, old.getDateTimeTZ("dt"));
        }
        // журналы вагона меняет только факт на остановке рейса, который выполняется
        boolean inProgress = change.routeStation() != null && data.trips().getOrDefault(change.train(), List.of())
                .stream().anyMatch(t -> t.getLong("trip_status_type") == TripStatus.IN_PROGRESS);
        DbRec place = data.places().get(wagon);
        if (attach) {
            Stay stay = new Stay();
            stay.train = change.train();
            stay.beg = change.time();
            stay.end = detachAfter(data, wagon, change.train(), change.time());
            stays.add(stay);
            if (!change.fact()) {
                DbRec plan = plan(wagon, change, change.station());
                // trip: признак «в рейсе» - такую прицепку показывает строка рейса
                plan.put("trip", change.routeStation());
                plans.add(plan);
                return;
            }
            DbRec fact = plan(wagon, change, change.station());
            fact.put("dbeg", change.time());
            List<DbRec> facts = new ArrayList<>(data.facts().getOrDefault(wagon, List.of()));
            facts.add(fact);
            data.facts().put(wagon, facts);
            List<DbRec> factAttaches = new ArrayList<>(data.factAttaches().getOrDefault(wagon, List.of()));
            factAttaches.removeIf(r -> r.getLong("train") == change.train());
            factAttaches.add(fact);
            data.factAttaches().put(wagon, factAttaches);
            if (inProgress) {
                place.put("location_type", LocationType.TRIP);
                place.put("station", null);
                place.put("place", null);
            }
            return;
        }
        Stay own = stays.stream()
                .filter(s -> s.train == change.train() && !s.beg.isAfter(change.time())
                        && (s.end == null || !s.end.isBefore(change.time())))
                .max(Comparator.comparing(s -> s.beg)).orElse(null);
        // пребывания может не быть у вагона в поезде по факту: его закончила просроченная отцепка
        if (own != null) {
            own.end = change.time();
        } else if (!inTrainByFact(data, wagon, change.train())) {
            return;
        }
        Long station = change.station() != null ? change.station() : place.getLong("station");
        if (!change.fact()) {
            plans.add(plan(wagon, change, station));
            return;
        }
        List<DbRec> facts = new ArrayList<>(data.facts().getOrDefault(wagon, List.of()));
        facts.removeIf(r -> r.getLong("train") == change.train());
        data.facts().put(wagon, facts);
        if (inProgress) {
            place.put("location_type", LocationType.STATION);
            place.put("station", station);
            place.put("place", station);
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
     * конец пребывания.
     */
    private static void dropPlan(Data data, long wagon, long train, boolean attach, OffsetDateTime dt) {
        List<Stay> stays = data.stays().computeIfAbsent(wagon, k -> new ArrayList<>());
        if (attach) {
            stays.stream()
                    .filter(s -> s.train == train && !inTrainByFact(data, wagon, train)
                            && (s.end == null || s.end.isAfter(dt)))
                    .min(Comparator.comparing(s -> s.beg))
                    .ifPresent(stays::remove);
        } else {
            stays.stream()
                    .filter(s -> s.train == train && s.end != null && !s.end.isBefore(dt))
                    .min(Comparator.comparing(s -> s.end))
                    .ifPresent(s -> s.end = null);
        }
    }

    /** Снова ожидающий план. */
    private static void restore(Data data, long wagon, DbRec plan) {
        Change change = new Change(plan.getLong("train"), plan.getInt("change_type"), false,
                plan.getDateTimeTZ("dt"), plan.getLong("station"), plan.getLong("route_station"), plan.getLong("id"));
        apply(data, wagon, change, null);
    }

    /** Убрать факт прицепки или отцепки из загруженных данных вагона. */
    private static void removeFact(Data data, long wagon, DbRec fact) {
        long train = fact.getLong("train");
        OffsetDateTime dt = fact.getDateTimeTZ("dt");
        List<Stay> stays = data.stays().computeIfAbsent(wagon, k -> new ArrayList<>());
        List<DbRec> facts = new ArrayList<>(data.facts().getOrDefault(wagon, List.of()));
        data.facts().put(wagon, facts);
        boolean attach = fact.getInt("change_type") == TrainWagonChangeType.ATTACH;
        if (attach) {
            stays.removeIf(s -> s.train == train && !s.beg.isAfter(dt)
                    && (s.end == null || s.end.isAfter(dt)));
            facts.removeIf(r -> r.getLong("train") == train);
        } else {
            // вагон снова в поезде с прицепки, участие которой закончила отцепка
            Stay stay = new Stay();
            stay.train = train;
            stay.beg = data.factAttaches().getOrDefault(wagon, List.of()).stream()
                    .filter(r -> r.getLong("train") == train)
                    .map(r -> r.getDateTimeTZ("dt"))
                    .findFirst().orElse(dt);
            stay.end = detachAfter(data, wagon, train, stay.beg);
            stays.add(stay);
            DbRec rec = new DbRec();
            rec.put("wagon", wagon);
            rec.put("train", train);
            rec.put("dbeg", stay.beg);
            facts.add(rec);
        }
        // факт менял журналы вагона: расположение возвращается к прежнему - прицепка в рейсе берёт вагон со станции
        if (fact.get("wagon_location") != null) {
            DbRec place = data.places().get(wagon);
            Long station = attach ? fact.getLong("station") : null;
            place.put("location_type", attach ? LocationType.STATION : LocationType.TRIP);
            place.put("station", station);
            place.put("place", station);
        }
    }

    /**
     * Рейс факта на остановке маршрута - как при сохранении: выполняющийся рейс поезда по маршруту остановки, а если
     * такого нет - ближайший; факт вне рейса и план - null.
     */
    private Long factTrip(Data data, Change change) throws Exception {
        if (!change.fact() || change.routeStation() == null) {
            return null;
        }
        DbRec stop = db.loadRec("route_station", change.routeStation());
        if (stop == null) {
            return null;
        }
        List<DbRec> trips = data.trips().getOrDefault(change.train(), List.of()).stream()
                .filter(t -> t.getLong("route").equals(stop.getLong("route")))
                .toList();
        return trips.stream()
                .filter(t -> t.getLong("trip_status_type") == TripStatus.IN_PROGRESS)
                .findFirst()
                .or(() -> trips.stream().findFirst())
                .map(t -> t.getLong("id"))
                .orElse(null);
    }

    /** Запись сохраняемой прицепки или отцепки с полями записи журнала. */
    private static DbRec plan(long wagon, Change change, Long station) {
        DbRec rec = new DbRec();
        rec.put("id", change.plan());
        rec.put("wagon", wagon);
        rec.put("train", change.train());
        rec.put("dt", change.time());
        rec.put("station", station);
        return rec;
    }

    /** Вагон по ожидаемому составу в поезде в момент time: отцепка имеет смысл, только если вагон в поезде. */
    private static boolean inTrain(Data data, long wagon, long train, OffsetDateTime time) {
        return data.stays().getOrDefault(wagon, List.of()).stream()
                .anyMatch(s -> s.train == train && !s.beg.isAfter(time) && (s.end == null || !s.end.isBefore(time)));
    }

    private static boolean inTrainByFact(Data data, long wagon, long train) {
        return data.facts().getOrDefault(wagon, List.of()).stream().anyMatch(r -> r.getLong("train") == train);
    }

    /**
     * Запланированная отцепка отцепляет вагон: он к её времени в поезде по ожидаемому составу или сейчас по факту.
     */
    private static boolean detaches(Data data, long wagon, DbRec detach) {
        long train = detach.getLong("train");
        return inTrain(data, wagon, train, detach.getDateTimeTZ("dt")) || inTrainByFact(data, wagon, train);
    }

    /** Время первой запланированной отцепки вагона от поезда после time; null - не запланирована. */
    private static OffsetDateTime detachAfter(Data data, long wagon, long train, OffsetDateTime time) {
        return data.detaches().getOrDefault(wagon, List.of()).stream()
                .filter(r -> r.getLong("train") == train)
                .map(r -> r.getDateTimeTZ("dt"))
                .filter(dt -> dt.isAfter(time))
                .min(Comparator.naturalOrder()).orElse(null);
    }

    /**
     * Потребности будущих планов вагона - как в готовности рейса: рейс, на отправлении которого вагон едет в поезде (у
     * выполняющегося - сейчас), рейс, который прицепляет вагон планом на остановке, и плановая прицепка вне рейса.
     */
    private static List<PlanNeed> planNeeds(Data data, long wagon, OffsetDateTime now) {
        List<PlanNeed> res = new ArrayList<>();
        // пребывания вагона в одном поезде могут пересекаться (прицепка к поезду, где вагон уже есть): рейс - один раз
        Set<Long> seenTrips = new HashSet<>();
        for (Stay stay : data.stays().getOrDefault(wagon, List.of())) {
            for (DbRec trip : data.trips().getOrDefault(stay.train, List.of())) {
                if (seenTrips.contains(trip.getLong("id"))) {
                    continue;
                }
                boolean inProgress = trip.getLong("trip_status_type") == TripStatus.IN_PROGRESS;
                OffsetDateTime beg = trip.getDateTimeTZ("beg");
                OffsetDateTime fin = trip.getDateTimeTZ("fin");
                // у выполняющегося рейса - сейчас; вагон, который по факту прицепили после планового отправления
                // неотмеченного рейса, едет этим рейсом
                OffsetDateTime joined = factDt(data, wagon, stay);
                OffsetDateTime departure = inProgress ? now : joined != null && joined.isAfter(beg) ? joined : beg;
                // отцепка в пути (плановая отцепка до прибытия рейса) - штатно: дальше вагон рейсу не нужен
                OffsetDateTime last = stay.end != null && stay.end.isBefore(fin) ? stay.end : fin;
                OffsetDateTime to = last.isAfter(departure) ? last : departure.plusMinutes(1);
                if (!stay.beg.isAfter(departure) && (stay.end == null || stay.end.isAfter(departure))) {
                    Long station = inProgress ? null : trip.getLong("departure_station");
                    seenTrips.add(trip.getLong("id"));
                    res.add(new PlanNeed(new Need(wagon, stay.train, station, departure, to), beg,
                            trip.getLong("id"), null));
                } else if (stay.beg.isAfter(departure) && stay.beg.isBefore(fin)) {
                    data.attaches().getOrDefault(wagon, List.of()).stream()
                            .filter(a -> a.getLong("train") == stay.train && a.getDateTimeTZ("dt").isEqual(stay.beg))
                            .findFirst()
                            .ifPresent(a -> {
                                seenTrips.add(trip.getLong("id"));
                                res.add(new PlanNeed(new Need(wagon, stay.train, a.getLong("station"),
                                        stay.beg, to), beg, trip.getLong("id"), null));
                            });
                }
            }
        }
        for (DbRec attach : data.attaches().getOrDefault(wagon, List.of())) {
            if (attach.get("trip") != null) {
                continue;
            }
            long train = attach.getLong("train");
            OffsetDateTime dt = attach.getDateTimeTZ("dt");
            res.add(new PlanNeed(new Need(wagon, train, attach.getLong("station"), dt,
                    detachAfter(data, wagon, train, dt)), dt, null, attach.getLong("id")));
        }
        return res;
    }

    /**
     * Вагон доезжает рейсом trip до прибытия: он в поезде к прибытию по расписанию, а у неотмеченного рейса - и тогда,
     * когда его по факту прицепили позже: отметить отправление можно только после прицепки.
     */
    private static boolean rides(Data data, long wagon, Stay stay, DbRec trip) {
        OffsetDateTime fin = trip.getDateTimeTZ("fin");
        if (stay.end != null && stay.end.isBefore(fin)) {
            return false;
        }
        return stay.beg.isBefore(fin)
                || trip.getLong("trip_status_type") == TripStatus.PLANNED && factDt(data, wagon, stay) != null;
    }

    /** Неотмеченные рейсы, которыми по составу поезда едет вагон, по отправлению. */
    static List<DbRec> plannedTrips(Data data, long wagon) {
        Map<Long, DbRec> res = new LinkedHashMap<>();
        for (Stay stay : data.stays().getOrDefault(wagon, List.of())) {
            for (DbRec trip : data.trips().getOrDefault(stay.train, List.of())) {
                OffsetDateTime beg = trip.getDateTimeTZ("beg");
                if (trip.getLong("trip_status_type") == TripStatus.PLANNED
                        && (stay.end == null || stay.end.isAfter(beg))
                        && (!stay.beg.isAfter(beg) || factDt(data, wagon, stay) != null)) {
                    res.put(trip.getLong("id"), trip);
                }
            }
        }
        return res.values().stream()
                .sorted(Comparator.<DbRec, OffsetDateTime>comparing(t -> t.getDateTimeTZ("beg")))
                .toList();
    }

    /** Время записи участия по факту, если stay - нынешнее пребывание вагона в поезде; иначе null. */
    private static OffsetDateTime factDt(Data data, long wagon, Stay stay) {
        return data.facts().getOrDefault(wagon, List.of()).stream()
                .filter(r -> r.getLong("train") == stay.train)
                .map(r -> r.getDateTimeTZ("dbeg"))
                .filter(dt -> dt != null && !stay.beg.isAfter(dt) && (stay.end == null || stay.end.isAfter(dt)))
                .findFirst().orElse(null);
    }

    /** Занятость противоречит потребности: пересечение не исправить новой отцепкой. */
    public static boolean contradicts(Need need, WagonProblem busy) {
        if (busy.getWagonProblemType() != WagonProblemType.BUSY) {
            return false;
        }
        if (busy.getDbeg().isEqual(need.from())) {
            return true;
        }
        return need.from().isBefore(busy.getDbeg()) ? need.to() != null : busy.getDend() != null;
    }

    /**
     * Пребывание вагона в поезде, действующее в момент time или кончающееся в этот момент, - как потребность без
     * проверки расположения; нет - null.
     */
    public Need stay(long wagon, long train, OffsetDateTime time) throws Exception {
        Need res = null;
        for (Stay stay : stays(List.of(wagon)).getOrDefault(wagon, List.of())) {
            if (stay.train == train && !stay.beg.isAfter(time) && (stay.end == null || !stay.end.isBefore(time))) {
                res = new Need(wagon, train, null, stay.beg, stay.end);
            }
        }
        return res;
    }

    /** Занятость словами для сообщения об отказе: после какой прицепки вагон занят и когда освободится. */
    public static String busyText(WagonProblem p) {
        StringBuilder msg = new StringBuilder("в этот период он ")
                .append(p.isFact() ? "занят после выполненной" : "будет занят после запланированной")
                .append(" прицепки к поезду ").append(p.getTrain().getName());
        if (p.getTrip() != null) {
            msg.append(" (рейс ").append(p.getTrip().getTrainNumber()).append(' ').append(p.getTrip().getName())
                    .append(')');
        }
        msg.append(" с ").append(format(p.getDbeg()));
        if (p.getDend() != null) {
            msg.append(" и освободится только после запланированной отцепки ").append(format(p.getDend()));
        }
        return msg.toString();
    }

    private static String format(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.systemDefault()).format(TIME);
    }

    // --- загрузка

    private Map<Long, List<Stay>> stays(List<Long> wagons) throws Exception {
        List<DbRec> records = db.loadList("train_wagon", Map.of("wagon", wagons, "kind", TrainWagonKind.PLAN))
                .stream()
                .sorted(Comparator.<DbRec, OffsetDateTime>comparing(r -> r.getDateTimeTZ("dbeg")))
                .toList();
        Map<Long, List<Stay>> res = new LinkedHashMap<>();
        for (DbRec r : records) {
            List<Stay> list = res.computeIfAbsent(r.getLong("wagon"), k -> new ArrayList<>());
            long train = r.getLong("train");
            OffsetDateTime beg = r.getDateTimeTZ("dbeg");
            OffsetDateTime end = r.get("dend") == null ? null : r.getDateTimeTZ("dend");
            // смена позиции в том же поезде продолжает пребывание
            Stay prev = list.stream()
                    .filter(s -> s.train == train && s.end != null && s.end.isEqual(beg))
                    .findFirst().orElse(null);
            if (prev != null) {
                prev.end = end;
                continue;
            }
            Stay stay = new Stay();
            stay.train = train;
            stay.beg = beg;
            stay.end = end;
            list.add(stay);
        }
        return res;
    }

    /** Открытые записи участия вагонов по факту: где вагоны сейчас. */
    private List<DbRec> facts(List<Long> wagons) throws Exception {
        Map<String, Object> params = new HashMap<>();
        params.put("wagon", wagons);
        params.put("kind", TrainWagonKind.FACT);
        params.put("dend", null);
        return db.loadList("train_wagon", params);
    }

    /** @param extraTrain поезд, рейсы которого нужны, даже если вагонов в нём нет; null - нет такого */
    Data load(List<Long> wagons, Long extraTrain) throws Exception {
        Map<Long, List<Stay>> stays = stays(wagons);
        Map<Long, List<DbRec>> facts = UtDb.collectGroupBy_records(facts(wagons), "wagon");
        Map<Long, List<DbRec>> factAttaches = UtDb.collectGroupBy_records(db.loadSql(WagonProblemSql.lastAttaches(),
                Map.of("wagons", wagons, "fact", TrainWagonKind.FACT, "attach", TrainWagonChangeType.ATTACH)),
                "wagon");
        List<Long> trains = Stream.concat(stays.values().stream().flatMap(List::stream).map(s -> s.train),
                Stream.ofNullable(extraTrain)).distinct().toList();
        Map<Long, List<DbRec>> trips = trains.isEmpty() ? Map.of() : UtDb.collectGroupBy_records(
                db.loadSql(WagonProblemSql.trips(), Map.of("trains", trains, "states", TRIPS)), "train");
        Map<Long, DbRec> place = new HashMap<>();
        for (DbRec r : db.loadSql(TrainSql.wagons(), Map.of("wagons", wagons))) {
            place.put(r.getLong("wagon"), r);
        }
        Map<Long, List<DbRec>> transfers = UtDb.collectGroupBy_records(db.loadList("transfer_wagon",
                Map.of("wagon", wagons, "kind", TransferKind.PLAN, "plan_status", TransferPlanStatus.WAITING)),
                "wagon");
        return new Data(stays, facts, factAttaches, trips, waiting(wagons, TrainWagonChangeType.ATTACH),
                waiting(wagons, TrainWagonChangeType.DETACH), place, sectionService.sections(), transfers,
                placeSections("depot"), placeSections("yard"));
    }

    /** Участки депо или парков отстоя. */
    private Map<Long, Long> placeSections(String table) throws Exception {
        Map<Long, Long> res = new HashMap<>();
        for (DbRec r : db.loadList(table, Map.of())) {
            res.put(r.getLong("id"), r.getLong("section"));
        }
        return res;
    }

    /** Ожидающие планы прицепки или отцепки вагонов по вагонам. */
    private Map<Long, List<DbRec>> waiting(List<Long> wagons, int changeType) throws Exception {
        return UtDb.collectGroupBy_records(journalStore.wagonChanges(Map.of("wagon", wagons,
                "kind", TrainWagonKind.PLAN, "plan_status", TrainWagonPlanStatus.WAITING,
                "change_type", changeType)), "wagon");
    }

    // --- занятость

    private static WagonProblem busy(Data data, Need need, Stay stay) {
        WagonProblem p = problem(need, WagonProblemType.BUSY);
        p.setCompetition(true);
        p.setTrain(new TrainRef(stay.train));
        p.setDbeg(stay.beg);
        p.setDend(stay.end);
        if (stay.end != null) {
            data.detaches().getOrDefault(need.wagon(), List.of()).stream()
                    .filter(r -> r.getLong("train") == stay.train && r.getDateTimeTZ("dt").isEqual(stay.end))
                    .findFirst()
                    .ifPresent(r -> p.setDendStation(r.getLong("station")));
        }
        // вагон в этом поезде по факту: прицепка выполнена, её время - из журнала
        if (inTrainByFact(data, need.wagon(), stay.train)) {
            p.setFact(true);
            p.setCompetition(false);
            data.factAttaches().getOrDefault(need.wagon(), List.of()).stream()
                    .filter(r -> r.getLong("train") == stay.train)
                    .findFirst()
                    .ifPresent(r -> p.setDbeg(r.getDateTimeTZ("dt")));
        }
        OffsetDateTime start = stay.beg.isAfter(need.from()) ? stay.beg : need.from();
        for (DbRec trip : data.trips().getOrDefault(stay.train, List.of())) {
            if (trip.getDateTimeTZ("fin").isAfter(start)
                    && (stay.end == null || trip.getDateTimeTZ("beg").isBefore(stay.end))
                    && (need.to() == null || trip.getDateTimeTZ("beg").isBefore(need.to()))) {
                p.setTrip(new TripRef(trip.getLong("id")));
                break;
            }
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
        // участок - нужен рейс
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

    /** Что мешает плану передачи transfer: вагон в это время в поезде или не в расположении «откуда». */
    private static List<WagonProblem> transferProblems(Data data, long wagon, DbRec transfer) {
        OffsetDateTime dt = transfer.getDateTimeTZ("dt");
        Need need = new Need(wagon, 0, null, dt, dt.plusMinutes(1));
        List<WagonProblem> res = new ArrayList<>(problems(data, need));
        // вагон по факту прицепили после планового времени неотмеченной передачи: он в поезде, пока отцепка не
        // запланирована раньше передачи
        for (DbRec fact : data.facts().getOrDefault(wagon, List.of())) {
            long train = fact.getLong("train");
            OffsetDateTime joined = fact.getDateTimeTZ("dbeg");
            boolean detached = data.detaches().getOrDefault(wagon, List.of()).stream()
                    .anyMatch(r -> r.getLong("train") == train && !r.getDateTimeTZ("dt").isAfter(dt));
            if (!joined.isBefore(need.to()) && !detached) {
                Stay stay = new Stay();
                stay.train = train;
                stay.beg = joined;
                res.add(busy(data, need, stay));
            }
        }
        TransferPlace from = new TransferPlace(transfer.getLong("from_station"), transfer.getLong("from_depot"),
                transfer.getLong("from_yard"));
        if (!res.isEmpty()) {
            // вагон в поезде: сообщение называет и то место, где по плану передачи он должен быть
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
        Long arrivedTrip = null;
        Long detachedTrain = null;
        DbRec transferred = null;
        for (Stay stay : data.stays().getOrDefault(wagon, List.of())) {
            for (DbRec trip : data.trips().getOrDefault(stay.train, List.of())) {
                OffsetDateTime fin = trip.getDateTimeTZ("fin");
                if (rides(data, wagon, stay, trip) && !fin.isAfter(at) && (last == null || fin.isAfter(last))) {
                    last = fin;
                    planned = trip.getLong("arrival_station");
                    arrivedTrip = trip.getLong("id");
                }
            }
        }
        for (DbRec detach : data.detaches().getOrDefault(wagon, List.of())) {
            OffsetDateTime dt = detach.getDateTimeTZ("dt");
            if (detaches(data, wagon, detach) && !dt.isAfter(at) && (last == null || !dt.isBefore(last))) {
                last = dt;
                planned = detach.getLong("station");
                detachedTrain = detach.getLong("train");
                arrivedTrip = null;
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
                    new Move(last, null, null, true));
        }
        return new Spot((long) LocationType.STATION, planned, planned, data.sections().get(planned),
                new Move(last, arrivedTrip, detachedTrain, false));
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

    /** Вагон переместил план: отцепка, передача или неотмеченный рейс; отправленный рейс - уже факт. */
    private static boolean byPlan(Data data, Move moved) {
        return moved != null && (moved.trip() == null || data.trips().values().stream().flatMap(List::stream)
                .anyMatch(t -> t.getLong("id").equals(moved.trip())
                        && t.getLong("trip_status_type") == TripStatus.PLANNED));
    }

    /** Почему вагон окажется в расположении неготовности p: событие планов moved или текущее расположение. */
    private static void setCause(WagonProblem p, Data data, Move moved) {
        if (moved != null) {
            p.setCauseDt(moved.dt());
            if (moved.transfer()) {
                p.setCauseType(WagonLocationCause.TRANSFER);
            } else if (moved.trip() != null) {
                p.setCauseType(WagonLocationCause.ARRIVAL);
                p.setCauseTrip(new TripRef(moved.trip()));
            } else {
                p.setCauseType(WagonLocationCause.DETACH);
                p.setCauseTrain(new TrainRef(moved.train()));
            }
            return;
        }
        p.setCauseType(WagonLocationCause.CURRENT);
        if (UtCnv.toLong(p.getLocationType()) != LocationType.TRIP || p.getPlace() == null) {
            return;
        }
        p.setCauseTrip(new TripRef(p.getPlace()));
        data.trips().values().stream().flatMap(List::stream)
                .filter(t -> t.getLong("id").equals(p.getPlace()))
                .findFirst()
                .ifPresent(t -> {
                    p.setCauseDt(t.getDateTimeTZ("fin"));
                    p.setCauseStation(t.getLong("arrival_station"));
                });
    }

    private static WagonProblem problem(Need need, int type) {
        WagonProblem p = new WagonProblem();
        p.setWagon(new WagonRef(need.wagon()));
        p.setWagonProblemType(type);
        // любая неготовность вагона мешает рейсу отправиться: красный уровень
        p.setReadinessLevel(ReadinessLevel.CRITICAL);
        p.setNeedDt(need.from());
        return p;
    }

}
