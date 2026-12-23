package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.ref.RefResolver;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.constants.WagonLocationCause;
import kz.zhsr.app.constants.WagonProblemType;
import kz.zhsr.app.dto.composition.PlanProblem;
import kz.zhsr.app.dto.composition.WagonCheck;
import kz.zhsr.app.dto.composition.WagonProblem;
import kz.zhsr.app.dto.ref.TripRouteRef;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Расчёт вагонов: загружает данные одним блоком ({@link WagonModelLoader}) и считает в памяти - проверку операций
 * ({@link WagonChecker}), конфликты планов ({@link WagonConflicts}) и расположение по планам ({@link WagonModel}).
 * Им пользуются и окна перед сохранением, и само сохранение.
 */
@Component
public class WagonPlans {

    /**
     * Результат проверки операций.
     *
     * @param model    данные после операций
     * @param checks   проверка каждого вагона, в порядке операций
     * @param problems конфликты планов после операций; ссылки не заполнены
     */
    record Verdict(WagonModel model, List<WagonChecker.Check> checks, List<PlanProblem> problems) {
    }

    /** Изменение данных вагона в памяти. */
    private interface Change {
        void apply(WagonModel m, WagonModel.Wagon w);
    }

    private final Db db;
    private final WagonModelLoader loader;
    private final RefResolver refResolver;
    private final CurrentUserService currentUserService;
    private final TripRouteJournalStore journalStore;

    WagonPlans(Db db, WagonModelLoader loader, RefResolver refResolver, CurrentUserService currentUserService,
               TripRouteJournalStore journalStore) {
        this.db = db;
        this.loader = loader;
        this.refResolver = refResolver;
        this.currentUserService = currentUserService;
        this.journalStore = journalStore;
    }

    /** Данные вагонов и маршрутов рейса для расчёта расположения. */
    WagonModel load(Collection<Long> wagons, Collection<Long> tripRoutes, OffsetDateTime since) throws Exception {
        return loader.load(wagons, tripRoutes, since, null);
    }

    // --- проверка операций

    /**
     * Данные для проверки операций.
     *
     * @param tripRoutes маршруты рейса операций
     * @param since      самое раннее время операций; null - время не задано
     */
    WagonModel loadForCheck(Collection<Long> wagons, Collection<Long> tripRoutes, OffsetDateTime since)
            throws Exception {
        OffsetDateTime from = since != null && since.isBefore(OffsetDateTime.now()) ? since : null;
        return loader.load(wagons, tripRoutes, from, currentUserService.get());
    }

    /**
     * Проверить операции и применить их к данным.
     *
     * @param operations операции каждого вагона по порядку; последняя - целевая
     * @param onlyNew    только конфликты планов, которых до операций не было; конфликты из-за передачи, которая ожидает
     *                   приёма, - всегда
     */
    Verdict check(WagonModel m, List<List<WagonPlanner.Operation>> operations, boolean onlyNew) throws Exception {
        List<WagonChecker.Check> checks = new ArrayList<>();
        List<WagonConflicts.Found> found = new ArrayList<>();
        for (List<WagonPlanner.Operation> ops : operations) {
            WagonModel.Wagon w = m.wagon(ops.get(0).wagon());
            Set<String> before = onlyNew && w != null
                    ? ids(WagonConflicts.all(m, w).stream().filter(f -> !f.byPending()).toList()) : Set.of();
            checks.add(WagonChecker.check(m, ops));
            if (w != null) {
                WagonConflicts.all(m, w).stream().filter(f -> !before.contains(f.id())).forEach(found::add);
            }
        }
        resolveRoutes(checks);
        return new Verdict(m, checks, WagonConflicts.rows(found));
    }

    /** Проверить передачи, у которых «куда» ещё не выбрано: по одной на вагон. */
    Verdict takenAway(WagonModel m, List<WagonPlanner.Operation> operations) throws Exception {
        List<WagonChecker.Check> checks = new ArrayList<>();
        List<WagonConflicts.Found> found = new ArrayList<>();
        for (WagonPlanner.Operation op : operations) {
            WagonModel.Wagon w = m.wagon(op.wagon());
            checks.add(WagonChecker.checkFrom(m, op));
            if (w != null) {
                found.addAll(WagonConflicts.takenAway(m, w, op));
            }
        }
        resolveRoutes(checks);
        return new Verdict(m, checks, WagonConflicts.rows(found));
    }

    /**
     * Конфликты планов, которые создаёт сама передача перед прицепкой, без конфликтов отцепки до неё и прицепки после.
     *
     * @param operations операции каждого вагона по порядку, без блокеров; вагон без передачи пропускается
     */
    List<PlanProblem> transferProblems(WagonModel m, List<List<WagonPlanner.Operation>> operations) {
        List<WagonConflicts.Found> found = new ArrayList<>();
        for (List<WagonPlanner.Operation> ops : operations) {
            WagonPlanner.Operation transfer = ops.stream().filter(op -> op.cause() == WagonLocationCause.TRANSFER)
                    .findFirst().orElse(null);
            if (transfer == null) {
                continue;
            }
            ops.subList(0, ops.indexOf(transfer)).forEach(op -> WagonPlanner.apply(m, op));
            found.addAll(WagonConflicts.takenAway(m, m.wagon(transfer.wagon()), transfer));
        }
        return WagonConflicts.rows(found);
    }

    private static Set<String> ids(List<WagonConflicts.Found> found) {
        return found.stream().map(WagonConflicts.Found::id).collect(Collectors.toSet());
    }

    /** Заполнить маршруты рейса, названные в сообщениях. */
    private void resolveRoutes(List<WagonChecker.Check> checks) throws Exception {
        List<TripRouteRef> refs = checks.stream()
                .flatMap(c -> Stream.concat(c.blockers.stream(), c.warnings.stream()))
                .flatMap(msg -> msg.params().values().stream())
                .filter(TripRouteRef.class::isInstance).map(TripRouteRef.class::cast).distinct().toList();
        if (!refs.isEmpty()) {
            refResolver.resolve(refs);
        }
    }

    /**
     * Отклонить сохранение, если у вагона есть блокер.
     *
     * @throws ApiException 403 - нет права; 409 - прочие блокеры
     */
    static void require(Verdict verdict) {
        for (WagonChecker.Check c : verdict.checks()) {
            WagonModel.Wagon w = verdict.model().wagon(c.wagon);
            String number = w == null ? String.valueOf(c.wagon) : w.number;
            if (!c.blockers.isEmpty()) {
                Msg msg = Msg.of("Вагон {number}: {reason}", "number", number, "reason", c.blockers.get(0));
                throw c.forbidden ? ApiException.forbidden(msg) : ApiException.conflict(msg);
            }
            if (c.stepsUnset && c.transferMissing) {
                throw ApiException.badRequest("Вагон {number}: оформите передачу", "number", number);
            }
            if (c.stepsUnset) {
                throw ApiException.badRequest("Вагон {number}: укажите время предварительного шага", "number", number);
            }
        }
    }

    /** Проверка вагонов для окна. */
    static List<WagonCheck> dto(List<WagonChecker.Check> checks) {
        return checks.stream().map(c -> {
            WagonCheck res = new WagonCheck();
            res.setWagon(c.wagon);
            res.setBlockers(c.blockers.stream().map(Msg::json).toList());
            res.setWarnings(c.warnings.stream().map(Msg::json).toList());
            res.setStepsUnset(c.stepsUnset);
            return res;
        }).toList();
    }

    // --- конфликты планов

    /**
     * Неготовности по каждой потребности: список того же размера и порядка, что needs; у готового вагона - пустой.
     * Ссылки заполнены.
     */
    public List<List<WagonProblem>> find(List<WagonConflicts.Need> needs) throws Exception {
        if (needs.isEmpty()) {
            return List.of();
        }
        WagonModel m = load(needs.stream().map(WagonConflicts.Need::wagon).toList(),
                needs.stream().map(WagonConflicts.Need::tripRoute).filter(id -> id != 0).distinct().toList(), null);
        List<List<WagonProblem>> res = needs.stream()
                .map(n -> m.wagon(n.wagon()) == null ? List.<WagonProblem>of() : WagonConflicts.problems(m, n))
                .toList();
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
        WagonModel m = load(plans.stream().map(p -> p.getLong("wagon")).toList(), List.of(), null);
        List<List<WagonProblem>> res = new ArrayList<>();
        for (DbRec plan : plans) {
            WagonModel.Wagon w = m.wagon(plan.getLong("wagon"));
            res.add(w == null ? List.of() : w.plans(WagonLocationCause.TRANSFER).stream()
                    .filter(e -> Objects.equals(e.id(), plan.getLong("id")) && !w.handedOver(e)).findFirst()
                    .map(e -> WagonConflicts.transferProblems(m, w, e)).orElse(List.of()));
        }
        refResolver.resolve(res);
        return res;
    }

    /**
     * Встречные проблемы планов вагонов wagons: строки планов, которые забирают вагоны у других планов. Ссылки заполнены.
     */
    public List<PlanProblem> taken(List<Long> wagons) throws Exception {
        if (wagons.isEmpty()) {
            return new ArrayList<>();
        }
        WagonModel m = load(wagons, List.of(), null);
        List<PlanProblem> res = WagonConflicts.rows(m.wagons.values().stream()
                .flatMap(w -> WagonConflicts.all(m, w).stream())
                .filter(f -> f.problem().getWagonProblemType() == WagonProblemType.TAKEN).toList());
        refResolver.resolve(res);
        return res;
    }

    /**
     * Занятость вагонов по факту: маршруты рейса, в которых вагоны находятся сейчас, с концом пребывания. Ссылки
     * заполнены.
     */
    public List<WagonProblem> factBusy(List<Long> wagons) throws Exception {
        if (wagons.isEmpty()) {
            return new ArrayList<>();
        }
        WagonModel m = load(wagons, List.of(), null);
        List<WagonProblem> res = new ArrayList<>();
        for (WagonModel.Wagon w : m.wagons.values()) {
            WagonConflicts.Need need = new WagonConflicts.Need(w.id, 0, null, m.now, m.now.plusMinutes(1));
            for (WagonModel.Stay fact : m.factStays(w)) {
                // конец - по ожидаемому пребыванию: плановая отцепка или прибытие
                WagonModel.Stay stay = m.stays(w).stream()
                        .filter(s -> s.route == fact.route && s.fact()).findFirst().orElse(fact);
                res.add(WagonConflicts.busy(need, stay));
            }
        }
        refResolver.resolve(res);
        return res;
    }

    /** Конфликты планов после отмены ожидающего плана прицепки или отцепки (запись журнала состава). */
    List<PlanProblem> afterCancel(DbRec plan) throws Exception {
        WagonModel.Event e = WagonModelLoader.changeEvent(plan);
        return after(plan, (m, w) -> WagonPlanner.removePlan(w, e.cause(), e.id()));
    }

    /** Конфликты планов после возврата отменённого плана прицепки или отцепки. */
    List<PlanProblem> afterRestore(DbRec plan) throws Exception {
        return after(plan, (m, w) -> WagonPlanner.addPlan(w, WagonModelLoader.changeEvent(plan)));
    }

    /** Конфликты планов после удаления факта прицепки или отцепки: отработанный фактом план снова ожидает. */
    List<PlanProblem> afterUndo(DbRec fact) throws Exception {
        Long planId = fact.getLong("trip_route_wagon_change_plan");
        DbRec plan = planId == null ? null : journalStore.load(planId);
        WagonModel.Event e = WagonModelLoader.changeEvent(fact);
        return after(fact, (m, w) -> WagonPlanner.removeFact(w, e.cause(), e.id(),
                plan == null ? null : WagonModelLoader.changeEvent(plan)));
    }

    /** Конфликты планов вагонов по данным на сейчас: операции уже записаны. Ссылки заполнены. */
    List<PlanProblem> conflicts(Set<Long> wagons, List<Long> tripRoutes) throws Exception {
        Map<Long, Change> changes = new HashMap<>();
        for (Long wagon : wagons) {
            changes.put(wagon, (m, w) -> {
            });
        }
        return after(changes, tripRoutes, null, false);
    }

    private List<PlanProblem> after(DbRec change, Change action) throws Exception {
        if (change.get("trip_route") == null) {
            return new ArrayList<>();
        }
        return after(Map.of(change.getLong("wagon"), action), List.of(change.getLong("trip_route")),
                change.getDateTimeTZ("dt"), false);
    }

    /** Новые конфликты планов после отмены планов передачи (записи transfer_wagon). */
    List<PlanProblem> afterTransferCancel(List<DbRec> plans) throws Exception {
        Map<Long, Change> changes = new HashMap<>();
        for (DbRec p : plans) {
            changes.put(p.getLong("wagon"), (m, w) ->
                    WagonPlanner.removePlan(w, WagonLocationCause.TRANSFER, p.getLong("id")));
        }
        return after(changes, List.of(), null, true);
    }

    /** Новые конфликты планов после возврата отменённых планов передачи. */
    List<PlanProblem> afterTransferRestore(List<DbRec> plans) throws Exception {
        Map<Long, Change> changes = new HashMap<>();
        for (DbRec p : plans) {
            changes.put(p.getLong("wagon"), (m, w) ->
                    WagonPlanner.addPlan(w, WagonModelLoader.transferEvent(p)));
        }
        return after(changes, List.of(), null, true);
    }

    /** Новые конфликты планов после отмены передач фактом: отработанные планы снова ожидают. */
    List<PlanProblem> afterTransferUndo(List<DbRec> facts) throws Exception {
        List<Long> planIds = facts.stream().map(f -> f.getLong("transfer_wagon_plan")).filter(Objects::nonNull)
                .toList();
        Map<Long, WagonModel.Event> plans = new HashMap<>();
        if (!planIds.isEmpty()) {
            db.loadList("transfer_wagon", Map.of("id", planIds))
                    .forEach(p -> plans.put(p.getLong("id"), WagonModelLoader.transferEvent(p)));
        }
        Map<Long, Change> changes = new HashMap<>();
        OffsetDateTime since = null;
        for (DbRec f : facts) {
            Long planId = f.getLong("transfer_wagon_plan");
            WagonModel.Event plan = planId == null ? null : plans.get(planId);
            changes.put(f.getLong("wagon"), (m, w) -> {
                // план передачи, ждущей приёма, и так ожидает
                boolean waits = plan != null && w.plans.stream().noneMatch(e -> Objects.equals(e.id(), plan.id())
                        && e.is(WagonLocationCause.TRANSFER));
                WagonPlanner.removeFact(w, WagonLocationCause.TRANSFER, f.getLong("id"), waits ? plan : null);
            });
            OffsetDateTime dt = f.getDateTimeTZ("dt");
            since = since == null || dt.isBefore(since) ? dt : since;
        }
        return after(changes, List.of(), since, true);
    }

    private List<PlanProblem> after(Map<Long, Change> changes, List<Long> tripRoutes, OffsetDateTime since,
                                    boolean onlyNew) throws Exception {
        if (changes.isEmpty()) {
            return new ArrayList<>();
        }
        WagonModel m = load(new HashSet<>(changes.keySet()), tripRoutes, since);
        List<WagonConflicts.Found> found = new ArrayList<>();
        for (WagonModel.Wagon w : m.wagons.values()) {
            Set<String> before = onlyNew ? ids(WagonConflicts.all(m, w)) : Set.of();
            changes.get(w.id).apply(m, w);
            WagonConflicts.all(m, w).stream().filter(f -> !before.contains(f.id())).forEach(found::add);
        }
        List<PlanProblem> res = WagonConflicts.rows(found);
        refResolver.resolve(res);
        return res;
    }

    // --- удаление факта

    /**
     * Удалить факт прицепки или отцепки можно, только если он последний факт вагона.
     *
     * @throws ApiException 409 - после него у вагона есть другой факт
     */
    void requireLastFact(DbRec fact) throws Exception {
        WagonModel m = load(List.of(fact.getLong("wagon")), List.of(), null);
        Msg refusal = WagonChecker.undoRefusal(m, m.wagon(fact.getLong("wagon")), fact.getLong("id"));
        if (refusal != null) {
            throw ApiException.conflict(refusal);
        }
    }
}
