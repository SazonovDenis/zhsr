package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.ref.RefResolver;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.auth.CurrentUser;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.constants.TransferKind;
import kz.zhsr.app.constants.TransferPlanStatus;
import kz.zhsr.app.dto.common.ListSort;
import kz.zhsr.app.dto.ref.TripRouteRef;
import kz.zhsr.app.dto.composition.PlanProblem;
import kz.zhsr.app.dto.composition.WagonProblem;
import kz.zhsr.app.dto.trip.TripFilter;
import kz.zhsr.app.dto.trip.TripOption;
import kz.zhsr.app.dto.trip.TripReadiness;
import kz.zhsr.app.dto.trip.TripRouteItem;
import kz.zhsr.core.constants.TransferStatus;
import kz.zhsr.core.constants.TripStatus;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Проблемы планов (GET /plan-problems): неготовность вагонов от настоящего момента до времени to - для отчёта и
 * дашборда. Расчёт - тот же, что в проверках и в готовности рейса ({@link WagonProblems}).
 */
@Service
public class PlanProblemService {

    private final Db db;
    private final CurrentUserService currentUserService;
    private final ListService listService;
    private final Visibility visibility;
    private final WagonProblems wagonProblems;
    private final RefResolver refResolver;

    public PlanProblemService(Db db, CurrentUserService currentUserService, ListService listService,
                              Visibility visibility, WagonProblems wagonProblems, RefResolver refResolver) {
        this.db = db;
        this.currentUserService = currentUserService;
        this.listService = listService;
        this.visibility = visibility;
        this.wagonProblems = wagonProblems;
        this.refResolver = refResolver;
    }

    /**
     * Маршруты рейса в статусе «план» (с плановым отправлением до to, в том числе просроченным) и ожидающие планы
     * передачи с плановым временем не позже to, у вагонов которых есть неготовность, по времени. Маршруты рейса видны
     * по тем же правилам, что рейсы в списке рейсов; планы передачи - только сотрудникам, у которых список рейсов не
     * ограничен депо или своим рейсом.
     */
    public List<PlanProblem> list(OffsetDateTime to) throws Exception {
        CurrentUser me = currentUserService.get();
        List<PlanProblem> res = new ArrayList<>();
        res.addAll(trips(to));
        Visibility.Access access = visibility.access(me, null);
        if (!access.byPlace() && access.trip() == null) {
            res.addAll(transfers(to));
            addTaken(res, to);
        }
        res.sort(Comparator.comparing(PlanProblem::getDt));
        refResolver.resolve(res);
        return res;
    }

    /** Встречные проблемы передач; встречные проблемы маршрутов рейса уже есть в готовности маршрутов рейса. */
    private void addTaken(List<PlanProblem> res, OffsetDateTime to) throws Exception {
        List<Long> wagons = res.stream().flatMap(r -> r.getProblems().stream())
                .map(p -> p.getWagon().getId()).distinct().toList();
        for (PlanProblem row : wagonProblems.taken(wagons)) {
            if (row.getTripRoute() == null && !row.getDt().isAfter(to)) {
                res.add(row);
            }
        }
    }

    /** Маршруты рейса в статусе «план» рейсов «план» и «выполняется» с плановым отправлением рейса до to. */
    private List<PlanProblem> trips(OffsetDateTime to) throws Exception {
        List<TripOption> trips = listService.tripOptions(new TripFilter(null, null, null, null, null, to,
                List.of(TripStatus.PLANNED, TripStatus.IN_PROGRESS), null), new ListSort(null, false));
        List<TripRouteItem> routes = trips.stream().flatMap(t -> t.getTripRoutes().stream())
                .filter(r -> r.getTripStatusType() == TripStatus.PLANNED && !r.getPlannedDt().isAfter(to))
                .toList();
        List<TripReadiness> readiness = routes.stream().map(r -> new TripReadiness(r.getId())).toList();
        refResolver.resolve(readiness);
        List<PlanProblem> res = new ArrayList<>();
        for (int i = 0; i < routes.size(); i++) {
            List<WagonProblem> problems = readiness.get(i).getProblems();
            if (!problems.isEmpty()) {
                PlanProblem row = new PlanProblem();
                row.setDt(routes.get(i).getPlannedDt());
                row.setTripRoute(new TripRouteRef(routes.get(i).getId()));
                row.setProblems(problems);
                res.add(row);
            }
        }
        return res;
    }

    /** Планы передачи - строкой на акт; план, по которому вагон сдан и ждёт приёма, уже выполняется. */
    private List<PlanProblem> transfers(OffsetDateTime to) throws Exception {
        Set<Long> handedOver = db.loadList("transfer_wagon", Map.of("transfer_status_type", TransferStatus.PENDING))
                .stream()
                .filter(f -> f.get("transfer_wagon_plan") != null)
                .map(f -> f.getLong("transfer_wagon_plan"))
                .collect(Collectors.toSet());
        List<DbRec> plans = db.loadList("transfer_wagon",
                        Map.of("kind", TransferKind.PLAN, "plan_status", TransferPlanStatus.WAITING))
                .stream()
                .filter(p -> !handedOver.contains(p.getLong("id")) && !p.getDateTimeTZ("dt").isAfter(to))
                .toList();
        List<List<WagonProblem>> found = wagonProblems.findTransfers(plans);
        Map<String, PlanProblem> rows = new LinkedHashMap<>();
        for (int i = 0; i < plans.size(); i++) {
            if (found.get(i).isEmpty()) {
                continue;
            }
            DbRec plan = plans.get(i);
            Long act = plan.get("transfer_act") == null ? null : plan.getLong("transfer_act");
            // план без акта - своя строка
            String key = act != null ? "act " + act : "record " + plan.getLong("id");
            rows.computeIfAbsent(key, k -> {
                PlanProblem row = new PlanProblem();
                row.setDt(plan.getDateTimeTZ("dt"));
                row.setTransfer(true);
                row.setTransferAct(act);
                row.setProblems(new ArrayList<>());
                return row;
            }).getProblems().addAll(found.get(i));
        }
        return new ArrayList<>(rows.values());
    }

}
