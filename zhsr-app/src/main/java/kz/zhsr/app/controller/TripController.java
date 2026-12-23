package kz.zhsr.app.controller;

import kz.zhsr.app.dto.composition.CompositionChange;
import kz.zhsr.app.dto.trip.ConductorCandidate;
import kz.zhsr.app.dto.trip.CouplingWagon;
import kz.zhsr.app.dto.trip.StaffCandidate;
import kz.zhsr.app.dto.trip.TripCard;
import kz.zhsr.app.dto.trip.TripCrew;
import kz.zhsr.app.dto.trip.TripCrewDuties;
import kz.zhsr.app.dto.trip.TripResponsibles;
import kz.zhsr.app.dto.trip.TripRestorePreview;
import kz.zhsr.app.dto.trip.TripRouteCancelPlans;
import kz.zhsr.app.dto.trip.TripRow;
import kz.zhsr.app.service.CouplingService;
import kz.zhsr.app.service.TripService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Рейс (/trips): создание, правка, отмена, бригада рейса. Маршрут рейса (/trip-routes): отмена, готовность,
 * отправление, прибытие, ответственные, прицепка и отцепка в пути. Состав маршрута рейса - в
 * {@link CompositionController}; список рейсов - в {@link ListController}.
 */
@RestController
public class TripController {

    private final TripService tripService;
    private final CouplingService couplingService;

    public TripController(TripService tripService, CouplingService couplingService) {
        this.tripService = tripService;
        this.couplingService = couplingService;
    }

    // --- рейс

    @PostMapping("/trips")
    public TripRow create(@RequestBody TripService.TripBody body) throws Exception {
        return tripService.create(body);
    }

    @PutMapping("/trips/{id}")
    public TripRow update(@PathVariable long id, @RequestBody TripService.TripBody body) throws Exception {
        return tripService.update(id, body);
    }

    /** Что отменит правка рейса: планы операций с составом маршрутов рейса. */
    @PostMapping("/trips/{id}/update-preview")
    public List<CompositionChange> updatePreview(@PathVariable long id, @RequestBody TripService.TripBody body)
            throws Exception {
        return tripService.updatePreview(id, body);
    }

    /** Что отменит отмена рейса: планы по маршрутам рейса. */
    @GetMapping("/trips/{id}/cancel-preview")
    public List<TripRouteCancelPlans> cancelPreview(@PathVariable long id) throws Exception {
        return tripService.cancelPreview(id);
    }

    @PostMapping("/trips/{id}/cancel")
    public TripRow cancel(@PathVariable long id) throws Exception {
        return tripService.cancel(id);
    }

    /** Что вернёт возврат отменённого рейса. */
    @GetMapping("/trips/{id}/restore-preview")
    public TripRestorePreview restorePreview(@PathVariable long id) throws Exception {
        return tripService.restorePreview(id);
    }

    @PostMapping("/trips/{id}/restore")
    public TripRow restore(@PathVariable long id, @RequestBody TripService.RestoreBody body) throws Exception {
        return tripService.restore(id, body);
    }

    /** Удалить, если у маршрутов рейса нет данных: иначе 409 с причиной. */
    @DeleteMapping("/trips/{id}")
    public void delete(@PathVariable long id) throws Exception {
        tripService.delete(id);
    }

    @GetMapping("/trips/{id}/crew")
    public TripCard card(@PathVariable long id) throws Exception {
        return tripService.card(id);
    }

    @GetMapping("/trips/{id}/conductor-candidates")
    public List<ConductorCandidate> conductorCandidates(@PathVariable long id) throws Exception {
        return tripService.conductorCandidates(id);
    }

    @GetMapping("/trips/{id}/staff-candidates")
    public List<StaffCandidate> staffCandidates(@PathVariable long id, @RequestParam long duty) throws Exception {
        return tripService.staffCandidates(id, duty);
    }

    @PutMapping("/trips/{id}/crew")
    public TripCard setCrew(@PathVariable long id, @RequestBody TripService.CrewBody body) throws Exception {
        return tripService.setCrew(id, body);
    }

    @GetMapping("/trips/{id}/crew-duties")
    public TripCrewDuties crewDuties(@PathVariable long id) throws Exception {
        return tripService.crewDuties(id);
    }

    @PutMapping("/trips/{id}/crew-duties")
    public TripCrewDuties saveCrewDuties(@PathVariable long id, @RequestBody TripService.CrewDutiesBody body)
            throws Exception {
        return tripService.saveCrewDuties(id, body);
    }

    @DeleteMapping("/trips/{id}/crew-duties")
    public TripCrewDuties cancelCrewDutiesChange(@PathVariable long id) throws Exception {
        return tripService.cancelCrewDutiesChange(id);
    }

    // --- маршрут рейса

    /** Что отменит отмена маршрута рейса. */
    @GetMapping("/trip-routes/{id}/cancel-preview")
    public TripRouteCancelPlans cancelRoutePreview(@PathVariable long id) throws Exception {
        return tripService.cancelRoutePreview(id);
    }

    @PostMapping("/trip-routes/{id}/cancel")
    public TripRow cancelRoute(@PathVariable long id) throws Exception {
        return tripService.cancelRoute(id);
    }

    /** Что вернёт возврат отменённого маршрута рейса. */
    @GetMapping("/trip-routes/{id}/restore-preview")
    public TripRestorePreview restoreRoutePreview(@PathVariable long id) throws Exception {
        return tripService.restoreRoutePreview(id);
    }

    @PostMapping("/trip-routes/{id}/restore")
    public TripRow restoreRoute(@PathVariable long id, @RequestBody TripService.RestoreBody body) throws Exception {
        return tripService.restoreRoute(id, body);
    }

    @GetMapping("/trip-routes/{id}/crew")
    public TripCrew routeCrew(@PathVariable long id) throws Exception {
        return tripService.routeCrew(id);
    }

    @GetMapping("/trip-routes/{id}/coupling-wagons")
    public List<CouplingWagon> couplingWagons(@PathVariable long id, @RequestParam int type,
                                              @RequestParam(required = false) Long station) throws Exception {
        return couplingService.wagons(id, type, station);
    }

    @PostMapping("/trip-routes/{id}/coupling")
    public TripCrew couple(@PathVariable long id, @RequestBody CouplingService.CouplingBody body) throws Exception {
        return couplingService.couple(id, body);
    }

    @PostMapping("/trip-routes/{id}/ready")
    public TripCrew markReady(@PathVariable long id, @RequestBody TripService.ReadyBody body) throws Exception {
        return tripService.markReady(id, body);
    }

    @PostMapping("/trip-routes/{id}/depart")
    public TripCrew depart(@PathVariable long id, @RequestBody TripService.MarkBody body) throws Exception {
        return tripService.depart(id, body);
    }

    @PutMapping("/trip-routes/{id}/depart")
    public TripCrew retimeDeparture(@PathVariable long id, @RequestBody TripService.MarkBody body) throws Exception {
        return tripService.retimeDeparture(id, body);
    }

    @DeleteMapping("/trip-routes/{id}/depart")
    public TripCrew cancelDeparture(@PathVariable long id) throws Exception {
        return tripService.cancelDeparture(id);
    }

    @PostMapping("/trip-routes/{id}/arrive")
    public TripCrew arrive(@PathVariable long id, @RequestBody TripService.MarkBody body) throws Exception {
        return tripService.arrive(id, body);
    }

    @PutMapping("/trip-routes/{id}/arrive")
    public TripCrew retimeArrival(@PathVariable long id, @RequestBody TripService.MarkBody body) throws Exception {
        return tripService.retimeArrival(id, body);
    }

    @DeleteMapping("/trip-routes/{id}/arrive")
    public TripCrew cancelArrival(@PathVariable long id) throws Exception {
        return tripService.cancelArrival(id);
    }

    @GetMapping("/trip-routes/{id}/responsibles")
    public TripResponsibles responsibles(@PathVariable long id, @RequestParam(required = false) Integer layer)
            throws Exception {
        return tripService.responsibles(id, layer);
    }

    @PostMapping("/trip-routes/{id}/responsibles")
    public TripResponsibles saveResponsibles(@PathVariable long id, @RequestBody TripService.ResponsiblesBody body)
            throws Exception {
        return tripService.saveResponsibles(id, body);
    }
}
