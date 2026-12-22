package kz.zhsr.app.controller;

import kz.zhsr.app.dto.analytics.GeoChart;
import kz.zhsr.app.dto.composition.AttachDetach;
import kz.zhsr.app.dto.composition.AttachPreview;
import kz.zhsr.app.dto.composition.CompositionMoment;
import kz.zhsr.app.dto.composition.PlanProblem;
import kz.zhsr.app.dto.composition.TripComposition;
import kz.zhsr.app.dto.composition.WagonBusy;
import kz.zhsr.app.dto.composition.WagonCheck;
import kz.zhsr.app.dto.composition.WagonTrain;
import kz.zhsr.app.service.AttachBatchService;
import kz.zhsr.app.service.CompositionService;
import kz.zhsr.app.service.PlanProblemService;
import kz.zhsr.app.service.CompositionMomentService;
import kz.zhsr.app.service.analytics.GeoService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Состав рейса (Ф-ПОЕ-02) и поезд вагона (Ф-ПОЕ-04): прицепка (с отцепкой от другого маршрута рейса), отцепка, порядок и нумерация вагонов
 * маршрута рейса, отцепка от поезда и расформирование фактом и планом.
 */
@RestController
public class CompositionController {

    private final CompositionService compositionService;
    private final PlanProblemService planProblemService;
    private final GeoService geoService;
    private final CompositionMomentService trainMomentService;
    private final AttachBatchService attachBatchService;

    public CompositionController(CompositionService compositionService, PlanProblemService planProblemService,
                                 GeoService geoService, CompositionMomentService trainMomentService,
                                 AttachBatchService attachBatchService) {
        this.attachBatchService = attachBatchService;
        this.compositionService = compositionService;
        this.planProblemService = planProblemService;
        this.geoService = geoService;
        this.trainMomentService = trainMomentService;
    }

    @GetMapping("/trips/{id}/composition")
    public TripComposition card(@PathVariable long id) throws Exception {
        return compositionService.card(id);
    }

    /** Занятость вагонов в маршрутах рейса с времени from. */
    @GetMapping("/composition/busy")
    public List<WagonBusy> busy(@RequestParam List<Long> wagons,
                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
                                OffsetDateTime from) throws Exception {
        return compositionService.busy(wagons, from);
    }

    /** Что будет мешать планам вагонов, если сохранить прицепку или отцепку. */
    @GetMapping("/trip-routes/{id}/wagon-problems")
    public List<PlanProblem> wagonProblems(@PathVariable long id, CompositionService.ProblemsQuery query)
            throws Exception {
        return compositionService.wagonProblems(id, query);
    }

    /** Что будет мешать планам вагонов, если сохранить пакетную прицепку: формирующие операции и прицепку. */
    @PostMapping("/trip-routes/{id}/attach-problems")
    public AttachPreview attachProblems(@PathVariable long id, @RequestBody AttachBatchService.AttachBody body)
            throws Exception {
        return attachBatchService.preview(id, body);
    }

    /** Проверка передачи фактом перед прицепкой: блокеры всех операций вагона и конфликты планов самой передачи. */
    @PostMapping("/trip-routes/{id}/attach-transfer-problems")
    public AttachPreview attachTransferProblems(@PathVariable long id,
                                                @RequestBody AttachBatchService.AttachBody body) throws Exception {
        return attachBatchService.transferPreview(id, body);
    }

    /** Где вагоны пришлось бы отцепить от других маршрутов рейса перед прицепкой. */
    @GetMapping("/trip-routes/{id}/attach-detaches")
    public List<AttachDetach> attachDetaches(@PathVariable long id, CompositionService.ProblemsQuery query)
            throws Exception {
        return compositionService.attachDetaches(id, query);
    }

    /** Что будет мешать планам вагона после отмены плана, возврата плана или удаления факта. */
    @GetMapping("/composition-journal/{id}/wagon-problems")
    public List<PlanProblem> journalProblems(@PathVariable long id, @RequestParam String action) throws Exception {
        return compositionService.journalProblems(id, action);
    }

    /** Маршруты рейса и передачи с неготовностью вагонов до времени to. */
    @GetMapping("/plan-problems")
    public List<PlanProblem> planProblems(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
                                          OffsetDateTime to) throws Exception {
        return planProblemService.list(to);
    }

    /** Расположение, состояние и ответственные вагонов маршрута рейса на момент. */
    @GetMapping("/trip-routes/{id}/moment")
    public CompositionMoment moment(@PathVariable long id,
                                    @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
                                    OffsetDateTime at,
                                    @RequestParam boolean plan, @RequestParam List<Long> wagons) throws Exception {
        return trainMomentService.moment(id, at, plan, wagons);
    }

    /** Данные карты маршрута рейса. */
    @GetMapping("/trip-routes/{id}/geo")
    public GeoChart geo(@PathVariable long id) throws Exception {
        return geoService.tripRouteChart(id);
    }

    @PostMapping("/trip-routes/{id}/attach")
    public TripComposition attach(@PathVariable long id, @RequestBody AttachBatchService.AttachBody body)
            throws Exception {
        return attachBatchService.attach(id, body);
    }

    /** Проверка отцепки по вагонам перед сохранением: блокеры и предупреждения. */
    @PostMapping("/trip-routes/{id}/detach-check")
    public List<WagonCheck> detachCheck(@PathVariable long id, @RequestBody CompositionService.ChangeBody body)
            throws Exception {
        return compositionService.detachCheck(id, body);
    }

    @PostMapping("/trip-routes/{id}/detach")
    public TripComposition detach(@PathVariable long id, @RequestBody CompositionService.ChangeBody body)
            throws Exception {
        return compositionService.detach(id, body);
    }


    /** Задать порядок и нумерацию вагонов фактом или планом. */
    @PostMapping("/trip-routes/{id}/seq")
    public TripComposition seq(@PathVariable long id, @RequestBody CompositionService.ChangeBody body)
            throws Exception {
        return compositionService.seq(id, body);
    }

    /** Отметить исполнение плана: факт по плану. */
    @PostMapping("/composition-journal/{id}/done")
    public TripComposition mark(@PathVariable long id, @RequestBody CompositionService.MarkBody body)
            throws Exception {
        return compositionService.mark(id, body);
    }

    /** Исправить запись журнала: ожидающий план целиком, факт - основания. */
    @PutMapping("/composition-journal/{id}")
    public TripComposition edit(@PathVariable long id, @RequestBody CompositionService.ChangeBody body)
            throws Exception {
        return compositionService.edit(id, body);
    }

    @PostMapping("/composition-journal/{id}/cancel")
    public TripComposition cancelPlan(@PathVariable long id) throws Exception {
        return compositionService.cancelPlan(id);
    }

    /** Вернуть отменённый план. */
    @PostMapping("/composition-journal/{id}/restore")
    public TripComposition restorePlan(@PathVariable long id) throws Exception {
        return compositionService.restorePlan(id);
    }

    /** Удалить ошибочный факт без истории. */
    @DeleteMapping("/composition-journal/{id}")
    public TripComposition undo(@PathVariable long id) throws Exception {
        return compositionService.undo(id);
    }

    /** Поезд вагона. */
    @GetMapping("/wagons/{id}/train")
    public WagonTrain wagonTrain(@PathVariable long id) throws Exception {
        return compositionService.wagonTrain(id);
    }

    /** Отцепить вагон от поезда на станции. */
    @PostMapping("/wagons/{id}/train-detach")
    public WagonTrain trainDetach(@PathVariable long id, @RequestBody CompositionService.TrainBody body)
            throws Exception {
        return compositionService.trainDetach(id, body);
    }

    /** Расформировать поезд. */
    @PostMapping("/trains/{id}/dissolve")
    public void dissolve(@PathVariable long id, @RequestBody CompositionService.TrainBody body) throws Exception {
        compositionService.dissolve(id, body);
    }
}
