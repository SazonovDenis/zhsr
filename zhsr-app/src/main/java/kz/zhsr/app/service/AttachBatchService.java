package kz.zhsr.app.service;

import kz.kis.kisdbtools.ref.RefResolver;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.constants.TripRouteWagonChangeType;
import kz.zhsr.app.constants.WagonLocationCause;
import kz.zhsr.app.dto.composition.AttachPreview;
import kz.zhsr.app.dto.composition.PlanProblem;
import kz.zhsr.app.dto.composition.TripComposition;
import kz.zhsr.app.dto.wagon.TransferPlace;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
import java.util.stream.Stream;

/**
 * Пакетная прицепка - окно «Прицепить вагоны» (POST /trip-routes/{id}/attach): у каждого вагона список операций,
 * составленный окном, - формирующие операции и сама прицепка. Все операции проверяет {@link WagonChecker} в памяти:
 * одной проверкой пользуются окно ({@link #preview}) и сохранение ({@link #attach}). Проверенное записывается в одной
 * транзакции: отцепки и прицепку пишет {@link CompositionService}, передачи - {@link TransferService}.
 * <p>
 * Формирующие операции:
 * <ul>
 * <li>отцепка от другого маршрута рейса на станции прицепки - планом и фактом;</li>
 * <li>передача на станцию прицепки из депо, парка отстоя или с другой станции участка - планом и фактом; факт
 * содержит сдавшего, принявшего, имущество и ответственных ({@link AttachTransfer}) и проводится сразу принятым.</li>
 * </ul>
 */
@Service
public class AttachBatchService {

    /** На столько минут формирующая операция по умолчанию раньше операции, которую готовит. */
    private static final long STEP_MINUTES = 1;

    /**
     * Пакетная прицепка.
     *
     * @param fact            true - факт, false - план
     * @param time            факт: фактическое время, null - сейчас; план: плановое время, null - время стоянки
     * @param routeStation    остановка маршрута рейса, на которой прицепляют
     * @param seq             позиция первого вагона; null - в конец
     * @param comment         основания, примечания - всех операций
     * @param responsibleUsrs ответственные за вагоны после прицепки; у плана null - не выбраны
     * @param wagons          вагоны по порядку прицепки с формирующими операциями
     */
    public record AttachBody(boolean fact, OffsetDateTime time, Long routeStation, Integer seq, String comment,
                             List<Long> responsibleUsrs, List<AttachWagon> wagons) {
    }

    /**
     * Вагон пакетной прицепки.
     *
     * @param num   номер в составе; null - по порядку
     * @param steps формирующие операции перед прицепкой, по порядку; пусто - вагон готов к прицепке
     */
    public record AttachWagon(long wagon, Integer num, List<AttachStep> steps) {
    }

    /**
     * Формирующая операция.
     *
     * @param cause        WagonLocationCause.DETACH - отцепка от другого маршрута рейса, TRANSFER - передача на станцию
     *                     прицепки
     * @param dt           время операции; у отцепки планом - время маршрута рейса на станции; у отцепки фактом -
     *                     время ожидающего плана отцепки, который она отмечает; null у факта - на минуту раньше следующей
     *                     операции; null у плана - время не задано, прицепка не сохраняется
     * @param tripRoute    отцепка: маршрут рейса, от которого отцепляют
     * @param routeStation отцепка: станция маршрута (route_station), на которой отцепляют
     * @param fromDepot    передача: депо, откуда (одно из трёх полей)
     * @param fromYard     передача: парк отстоя, откуда
     * @param fromStation  передача: станция узла, откуда (вагон отцеплен на другой станции узла)
     * @param transfer     передача фактом: данные акта; null - пользователь их ещё не указал
     */
    public record AttachStep(int cause, OffsetDateTime dt, Long tripRoute, Long routeStation, Long fromDepot,
                             Long fromYard, Long fromStation, AttachTransfer transfer) {
    }

    /**
     * Данные передачи фактом перед прицепкой.
     *
     * @param withProperty     с имуществом
     * @param transferredByUsr кто сдал
     * @param receivedByUsr    кто принял
     * @param comment          основания, примечания акта передачи
     * @param responsibleUsrs  ответственные за вагон после передачи; пусто - не назначены
     */
    public record AttachTransfer(Boolean withProperty, Long transferredByUsr, Long receivedByUsr, String comment,
                                 List<Long> responsibleUsrs) {

        /** Указано всё обязательное. */
        boolean filled() {
            return withProperty != null && transferredByUsr != null && receivedByUsr != null;
        }
    }

    private final CurrentUserService currentUserService;
    private final CompositionService compositionService;
    private final TransferService transferService;
    private final WagonPlans wagonPlans;
    private final RefResolver refResolver;

    public AttachBatchService(CurrentUserService currentUserService, CompositionService compositionService,
                              TransferService transferService, WagonPlans wagonPlans, RefResolver refResolver) {
        this.currentUserService = currentUserService;
        this.compositionService = compositionService;
        this.transferService = transferService;
        this.wagonPlans = wagonPlans;
        this.refResolver = refResolver;
    }

    /** Проверка операций: operations - операции каждого вагона по порядку, последняя - прицепка. */
    private record Checked(List<List<WagonPlanner.Operation>> operations, WagonPlans.Verdict verdict,
                           OffsetDateTime time, Map<Long, Integer> nums) {
    }

    /** Отцепка группы вагонов от одного маршрута рейса на одной станции в одно время. */
    private record DetachGroup(long tripRoute, long routeStation, OffsetDateTime dt) {
    }

    /** Передача группы вагонов из одного места в одно время с одними участниками: один акт. У плана участников нет. */
    private record TransferGroup(TransferPlace from, TransferPlace to, OffsetDateTime dt, Long transferredByUsr,
                                 Long receivedByUsr, String comment, List<Long> responsibleUsrs) {
    }

    /**
     * Проверка пакетной прицепки перед сохранением (POST /trip-routes/{id}/attach-problems): блокеры и предупреждения
     * каждого вагона и конфликты планов, которые создаст прицепка.
     */
    public AttachPreview preview(long tripRoute, AttachBody body) throws Exception {
        currentUserService.get();
        AttachPreview res = new AttachPreview();
        if (body.wagons() == null || body.wagons().isEmpty()) {
            return res;
        }
        WagonPlans.Verdict verdict = check(tripRoute, body).verdict();
        refResolver.resolve(verdict.problems());
        res.setWagons(WagonPlans.dto(verdict.checks()));
        res.setProblems(verdict.problems());
        return res;
    }

    /**
     * Проверка передачи фактом перед прицепкой (POST /trip-routes/{id}/attach-transfer-problems), окно передачи:
     * блокеры - всех операций вагона, конфликты планов - только самой передачи.
     */
    public AttachPreview transferPreview(long tripRoute, AttachBody body) throws Exception {
        currentUserService.get();
        Checked checked = check(tripRoute, body);
        List<WagonChecker.Check> checks = checked.verdict().checks();
        // предупреждения отцепки и прицепки показывает окно прицепки
        checks.forEach(c -> c.warnings.clear());
        List<List<WagonPlanner.Operation>> operations = new ArrayList<>();
        for (int i = 0; i < checks.size(); i++) {
            if (checks.get(i).blockers.isEmpty()) {
                operations.add(checked.operations().get(i));
            }
        }
        // проверка уже применила операции к своим данным: конфликты передачи считаются по исходным
        List<PlanProblem> problems = wagonPlans.transferProblems(load(tripRoute, body), operations);
        refResolver.resolve(problems);
        AttachPreview res = new AttachPreview();
        res.setWagons(WagonPlans.dto(checks));
        res.setProblems(problems);
        return res;
    }

    /** Выполнить пакетную прицепку: формирующие операции (отцепки, затем передачи) и прицепку. */
    @Transactional
    public TripComposition attach(long tripRoute, AttachBody body) throws Exception {
        currentUserService.get();
        Checked checked = check(tripRoute, body);
        WagonPlans.require(checked.verdict());
        writeDetaches(body, checked);
        writeTransfers(body, checked);
        List<Long> wagons = body.wagons().stream().map(AttachWagon::wagon).toList();
        compositionService.writeAttach(tripRoute, new CompositionService.ChangeBody(wagons, null, body.fact(),
                        body.time(), body.routeStation(), body.seq(), body.comment(), body.responsibleUsrs()), wagons,
                checked.nums(), checked.time(), CompositionService.targetPlans(checked.verdict().checks()));
        return compositionService.card(compositionService.requireRoute(tripRoute).getLong("trip"));
    }

    /** Данные вагонов и маршрутов рейса для проверки операций. */
    private WagonModel load(long tripRoute, AttachBody body) throws Exception {
        List<AttachWagon> wagons = body.wagons();
        List<Long> routes = Stream.concat(Stream.of(tripRoute), wagons.stream().flatMap(w -> steps(w).stream())
                .map(AttachStep::tripRoute).filter(Objects::nonNull)).distinct().toList();
        OffsetDateTime since = Stream.concat(Stream.ofNullable(body.time()),
                wagons.stream().flatMap(w -> steps(w).stream()).map(AttachStep::dt).filter(Objects::nonNull))
                .min(Comparator.naturalOrder()).orElse(null);
        return wagonPlans.loadForCheck(wagons.stream().map(AttachWagon::wagon).toList(), routes, since);
    }

    private Checked check(long tripRoute, AttachBody body) throws Exception {
        List<AttachWagon> wagons = requireWagons(body);
        compositionService.requireRoute(tripRoute);
        WagonModel m = load(tripRoute, body);
        OffsetDateTime time = CompositionService.operationTime(m, tripRoute, body.routeStation(), body.fact(),
                body.time());
        WagonModel.Stop stop = m.routes.get(tripRoute).stop(body.routeStation());
        List<List<WagonPlanner.Operation>> operations = new ArrayList<>();
        Map<Long, Integer> nums = new HashMap<>();
        for (AttachWagon w : wagons) {
            List<WagonPlanner.Operation> ops = new ArrayList<>();
            // время по умолчанию - по цепочке назад: каждый шаг на минуту раньше следующей операции
            OffsetDateTime next = time;
            List<AttachStep> steps = steps(w);
            for (int i = steps.size() - 1; i >= 0; i--) {
                OffsetDateTime before = next == null ? null : next.minusMinutes(STEP_MINUTES);
                WagonPlanner.Operation op = operation(w.wagon(), steps.get(i), body.fact(), before, stop);
                ops.add(0, op);
                next = op.dt() == null ? before : op.dt();
            }
            ops.add(WagonPlanner.Operation.change(WagonLocationCause.ATTACH, w.wagon(), body.fact(), time, tripRoute,
                    body.routeStation(), null, w.num()));
            operations.add(ops);
            if (w.num() != null) {
                nums.put(w.wagon(), w.num());
            }
        }
        WagonPlans.Verdict verdict = wagonPlans.check(m, operations, false);
        compositionService.checkComposition(verdict.checks(), tripRoute, TripRouteWagonChangeType.ATTACH, body.fact(),
                time, body.routeStation(), nums, body.responsibleUsrs());
        if (body.fact()) {
            checkTransferUsrs(operations, wagons, verdict.checks());
        }
        return new Checked(operations, verdict, time, nums);
    }

    /** Сдавший, принявший и ответственные оформленных передач фактом могут ими быть; иначе - блокер вагона. */
    private void checkTransferUsrs(List<List<WagonPlanner.Operation>> operations, List<AttachWagon> wagons,
                                   List<WagonChecker.Check> checks) throws Exception {
        for (int i = 0; i < operations.size(); i++) {
            WagonChecker.Check c = checks.get(i);
            if (c.transferMissing || !c.blockers.isEmpty()) {
                continue;
            }
            List<WagonPlanner.Operation> ops = operations.get(i);
            for (int j = 0; j < ops.size() - 1; j++) {
                WagonPlanner.Operation op = ops.get(j);
                if (op.cause() != WagonLocationCause.TRANSFER) {
                    continue;
                }
                try {
                    transferService.requireUsrs(currentUserService.get(),
                            factBody(group(op, steps(wagons.get(i)).get(j), null), List.of(op)));
                } catch (ApiException e) {
                    c.block(e.getMsg());
                }
            }
        }
    }

    /** Формирующая операция; время плана задаёт пользователь, у факта без времени - time. */
    private static WagonPlanner.Operation operation(long wagon, AttachStep step, boolean fact, OffsetDateTime time,
                                                    WagonModel.Stop stop) {
        if (step.cause() == WagonLocationCause.DETACH) {
            return WagonPlanner.Operation.change(WagonLocationCause.DETACH, wagon, fact,
                    step.dt() == null && fact ? time : step.dt(), step.tripRoute(), step.routeStation(), null, null);
        }
        return WagonPlanner.Operation.transfer(wagon, fact, step.dt() == null && fact ? time : step.dt(),
                new TransferPlace(step.fromStation(), step.fromDepot(), step.fromYard()),
                new TransferPlace(stop == null ? null : stop.station(), null, null), null,
                fact && step.transfer() != null && step.transfer().filled() ? step.transfer().withProperty() : null);
    }

    private void writeDetaches(AttachBody body, Checked checked) throws Exception {
        Map<DetachGroup, List<Long>> groups = new LinkedHashMap<>();
        Map<Long, Long> plans = new HashMap<>();
        for (int i = 0; i < checked.operations().size(); i++) {
            List<WagonPlanner.Operation> ops = checked.operations().get(i);
            for (int j = 0; j < ops.size() - 1; j++) {
                WagonPlanner.Operation op = ops.get(j);
                if (op.cause() == WagonLocationCause.DETACH) {
                    groups.computeIfAbsent(new DetachGroup(op.tripRoute(), op.routeStation(), op.dt()),
                            k -> new ArrayList<>()).add(op.wagon());
                    Long plan = checked.verdict().checks().get(i).plans.get(j);
                    if (plan != null) {
                        plans.put(op.wagon(), plan);
                    }
                }
            }
        }
        List<DetachGroup> order = new ArrayList<>(groups.keySet());
        order.sort(Comparator.comparing(DetachGroup::dt));
        for (DetachGroup g : order) {
            compositionService.writeDetach(g.tripRoute(), g.routeStation(), groups.get(g), body.fact(), g.dt(),
                    body.comment(), null, plans);
        }
    }

    private void writeTransfers(AttachBody body, Checked checked) throws Exception {
        Map<TransferGroup, List<WagonPlanner.Operation>> groups = new LinkedHashMap<>();
        Map<Long, Long> plans = new HashMap<>();
        for (int i = 0; i < checked.operations().size(); i++) {
            List<WagonPlanner.Operation> ops = checked.operations().get(i);
            for (int j = 0; j < ops.size() - 1; j++) {
                WagonPlanner.Operation op = ops.get(j);
                if (op.cause() == WagonLocationCause.TRANSFER) {
                    groups.computeIfAbsent(group(op, steps(body.wagons().get(i)).get(j), body.comment()),
                            k -> new ArrayList<>()).add(op);
                    Long plan = checked.verdict().checks().get(i).plans.get(j);
                    if (plan != null) {
                        plans.put(op.wagon(), plan);
                    }
                }
            }
        }
        for (Map.Entry<TransferGroup, List<WagonPlanner.Operation>> e : groups.entrySet()) {
            TransferGroup g = e.getKey();
            if (body.fact()) {
                transferService.writeAccepted(factBody(g, e.getValue()), plans);
            } else {
                transferService.writePlan(g.from(), g.to(), g.dt(), g.comment(),
                        e.getValue().stream().map(WagonPlanner.Operation::wagon).toList());
            }
        }
    }

    /** Акт, в который попадёт передача op шага step; comment - примечания плана, у факта - свои. */
    private static TransferGroup group(WagonPlanner.Operation op, AttachStep step, String comment) {
        AttachTransfer t = op.fact() ? step.transfer() : null;
        if (t == null) {
            return new TransferGroup(op.from(), op.to(), op.dt(), null, null, comment, null);
        }
        return new TransferGroup(op.from(), op.to(), op.dt(), t.transferredByUsr(), t.receivedByUsr(), t.comment(),
                t.responsibleUsrs() == null ? List.of() : t.responsibleUsrs().stream().sorted().toList());
    }

    private static TransferService.TransferBody factBody(TransferGroup g, List<WagonPlanner.Operation> ops) {
        return new TransferService.TransferBody(g.from().station(), g.from().depot(), g.from().yard(),
                g.to().station(), g.to().depot(), g.to().yard(), true, g.dt(), g.transferredByUsr(),
                g.receivedByUsr(), g.comment(),
                ops.stream().map(op -> new TransferService.WagonItem(op.wagon(), op.withProperty(), null)).toList(),
                g.responsibleUsrs());
    }

    private static List<AttachWagon> requireWagons(AttachBody body) {
        if (body.wagons() == null || body.wagons().isEmpty()) {
            throw ApiException.badRequest("Отметьте вагоны");
        }
        Set<Long> seen = new HashSet<>();
        for (AttachWagon w : body.wagons()) {
            if (!seen.add(w.wagon())) {
                throw ApiException.badRequest("Вагон указан дважды");
            }
            for (AttachStep step : steps(w)) {
                if (step.cause() != WagonLocationCause.DETACH && step.cause() != WagonLocationCause.TRANSFER) {
                    throw ApiException.badRequest("Неизвестная операция перед прицепкой");
                }
                if (step.cause() == WagonLocationCause.TRANSFER && Stream.of(step.fromStation(), step.fromDepot(),
                        step.fromYard()).filter(Objects::nonNull).count() != 1) {
                    throw ApiException.badRequest("Укажите, откуда передаётся вагон: станция, депо или парк отстоя");
                }
            }
        }
        return body.wagons();
    }

    private static List<AttachStep> steps(AttachWagon w) {
        return w.steps() == null ? List.of() : w.steps().stream().filter(Objects::nonNull).toList();
    }
}
