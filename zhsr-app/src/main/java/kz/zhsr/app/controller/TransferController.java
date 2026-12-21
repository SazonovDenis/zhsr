package kz.zhsr.app.controller;

import kz.zhsr.app.dto.common.ListSort;
import kz.zhsr.app.dto.composition.PlanProblem;
import kz.zhsr.app.dto.composition.WagonCheck;
import kz.zhsr.app.dto.wagon.TransferFilter;
import kz.zhsr.app.dto.wagon.TransferUser;
import kz.zhsr.app.dto.wagon.TransferChainStep;
import kz.zhsr.app.dto.wagon.TransferPlace;
import kz.zhsr.app.dto.wagon.TransferPlaceWagons;
import kz.zhsr.app.dto.wagon.TransferRow;
import kz.zhsr.app.dto.wagon.TransferWagon;
import kz.zhsr.app.service.TransferPlanService;
import kz.zhsr.app.service.TransferService;
import kz.zhsr.app.service.WagonCheckService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Передача вагонов между депо, станцией и парком отстоя (Ф-АКТ-02): план и факт.
 */
@RestController
public class TransferController {

    private final TransferService transferService;

    private final TransferPlanService transferPlanService;

    private final WagonCheckService wagonCheckService;

    public TransferController(TransferService transferService, TransferPlanService transferPlanService,
                              WagonCheckService wagonCheckService) {
        this.transferService = transferService;
        this.wagonCheckService = wagonCheckService;
        this.transferPlanService = transferPlanService;
    }

    @GetMapping("/transfers")
    public List<TransferRow> list(TransferFilter filter, ListSort sort) throws Exception {
        return transferService.list(filter, sort);
    }

    /** Акт по номеру. */
    @GetMapping("/transfers/{id}")
    public TransferRow one(@PathVariable long id) throws Exception {
        return transferService.one(id);
    }

    /** Вагоны акта в их нынешнем расположении. */
    @GetMapping("/transfers/{id}/wagons")
    public List<TransferWagon> actWagons(@PathVariable long id) throws Exception {
        return transferService.actWagons(id);
    }

    /** Вагоны для передачи: station, depot, yard - «откуда», ровно один; plan - вагоны для плана. */
    @GetMapping("/transfers/wagons")
    public List<TransferWagon> wagons(TransferPlace from, @RequestParam(defaultValue = "false") boolean plan)
            throws Exception {
        return transferService.wagons(from, plan);
    }

    /** Цепочка событий, которая приведёт вагон в расположение «откуда» (station, depot или yard). */
    @GetMapping("/transfers/wagon-chain")
    public List<TransferChainStep> chain(@RequestParam long wagon, TransferPlace from) throws Exception {
        return transferService.chain(wagon, from);
    }

    /** Сколько вагонов стоит в каждом расположении участка. */
    @GetMapping("/transfers/places")
    public List<TransferPlaceWagons> places(@RequestParam long section) throws Exception {
        return transferService.placeWagons(section);
    }

    /** Сотрудники участка любой роли - кандидаты в ответственные за вагоны акта. */
    @GetMapping("/transfers/staff")
    public List<TransferUser> staff(@RequestParam long section) throws Exception {
        return transferService.staff(section);
    }

    /**
     * Все сотрудники для выбора сдающего и принимающего: section - участок акта, по нему отмечены сотрудники не из
     * него; role - роль рекомендованных сотрудников участка.
     */
    @GetMapping("/transfers/users")
    public List<TransferUser> users(@RequestParam long section, @RequestParam long role) throws Exception {
        return transferService.users(section, role);
    }

    /** Проверка передачи по вагонам перед сохранением: отказ пробной передачи вагона - его блокер. */
    @PostMapping("/transfers/check")
    public List<WagonCheck> check(@RequestBody TransferService.TransferBody body) throws Exception {
        return wagonCheckService.transfer(body);
    }

    @PostMapping("/transfers")
    public TransferRow create(@RequestBody TransferService.TransferBody body) throws Exception {
        return transferService.create(body);
    }

    @PostMapping("/transfers/{id}/accept")
    public TransferRow accept(@PathVariable long id, @RequestBody TransferService.AcceptBody body) throws Exception {
        return transferService.accept(id, body);
    }

    /** Отменить приёмку вагонов, принятых в два шага: передача снова ждёт приёма. */
    @PostMapping("/transfers/{id}/unaccept")
    public TransferRow unaccept(@PathVariable long id, @RequestBody TransferService.WagonsBody body)
            throws Exception {
        return transferService.unaccept(id, body);
    }

    @PostMapping("/transfers/{id}/reject")
    public TransferRow reject(@PathVariable long id, @RequestBody TransferService.RejectBody body) throws Exception {
        return transferService.reject(id, body);
    }

    /** Исправить ожидающие планы вагонов. */
    @PutMapping("/transfers/{id}")
    public TransferRow edit(@PathVariable long id, @RequestBody TransferService.TransferBody body) throws Exception {
        return transferPlanService.edit(id, body);
    }

    @PostMapping("/transfers/{id}/comment")
    public TransferRow comment(@PathVariable long id, @RequestBody TransferPlanService.CommentBody body)
            throws Exception {
        return transferPlanService.comment(id, body);
    }

    @PostMapping("/transfers/{id}/plan-cancel")
    public TransferRow cancelPlan(@PathVariable long id, @RequestBody TransferService.WagonsBody body)
            throws Exception {
        return transferPlanService.cancel(id, body);
    }

    @PostMapping("/transfers/{id}/plan-restore")
    public TransferRow restorePlan(@PathVariable long id, @RequestBody TransferService.WagonsBody body)
            throws Exception {
        return transferPlanService.restore(id, body);
    }

    /** Предупреждения перед сохранением передачи. */
    @PostMapping("/transfers/problems")
    public List<PlanProblem> problems(@RequestBody TransferService.TransferBody body) throws Exception {
        return transferPlanService.problems(body);
    }

    /** Предупреждения перед отменой плана, его возвратом или отменой факта. */
    @PostMapping("/transfers/{id}/plan-problems")
    public List<PlanProblem> planProblems(@PathVariable long id,
                                          @RequestBody TransferPlanService.PlanProblemsBody body) throws Exception {
        return transferPlanService.planProblems(id, body);
    }

}
