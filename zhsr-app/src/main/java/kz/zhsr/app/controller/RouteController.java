package kz.zhsr.app.controller;

import kz.zhsr.app.dto.route.LegStation;
import kz.zhsr.app.dto.route.NextStation;
import kz.zhsr.app.dto.route.RecalcStops;
import kz.zhsr.app.dto.route.Route;
import kz.zhsr.app.dto.route.RouteDraft;
import kz.zhsr.app.dto.route.RouteLeg;
import kz.zhsr.app.dto.route.RouteSave;
import kz.zhsr.app.dto.route.RouteStop;
import kz.zhsr.app.dto.route.RouteWagonNormSave;
import kz.zhsr.app.dto.route.RouteWagonSave;
import kz.zhsr.app.dto.route.WagonRoutes;
import kz.zhsr.app.service.RouteService;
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
 * Карточка маршрута, создание, сохранение и помощь редактору (следующие станции, пересчёт остановок); список
 * маршрутов - в {@link ListController}.
 */
@RestController
public class RouteController {

    private final RouteService routeService;

    public RouteController(RouteService routeService) {
        this.routeService = routeService;
    }

    @GetMapping("/routes/{id}")
    public Route route(@PathVariable long id) throws Exception {
        return routeService.route(id);
    }

    @PostMapping("/routes")
    public Route create(@RequestBody RouteDraft draft) throws Exception {
        return routeService.create(draft);
    }

    @PutMapping("/routes/{id}")
    public Route save(@PathVariable long id, @RequestBody RouteSave body) throws Exception {
        return routeService.save(id, body);
    }

    @PutMapping("/routes/{id}/wagons")
    public Route saveWagons(@PathVariable long id, @RequestBody RouteWagonSave body) throws Exception {
        return routeService.saveWagons(id, body);
    }

    @PutMapping("/routes/{id}/wagon-norms")
    public Route saveWagonNorms(@PathVariable long id, @RequestBody RouteWagonNormSave body) throws Exception {
        return routeService.saveWagonNorms(id, body);
    }

    @GetMapping("/routes/wagon-routes")
    public List<WagonRoutes> wagonRoutes(@RequestParam List<Long> wagons) throws Exception {
        return routeService.wagonRoutes(wagons);
    }

    @GetMapping("/routes/next-stations")
    public List<NextStation> nextStations(@RequestParam(required = false) Long station,
                                          @RequestParam(required = false) Integer km) throws Exception {
        return routeService.nextStations(station, km);
    }

    @PostMapping("/routes/recalc-stops")
    public List<RouteStop> recalc(@RequestBody RecalcStops body) throws Exception {
        return routeService.recalc(body);
    }

    @PostMapping("/routes/legs")
    public List<List<LegStation>> legs(@RequestBody List<RouteLeg> legs) throws Exception {
        return routeService.legs(legs);
    }

    /** Удалить, если на запись никто не ссылается: иначе 409 с причиной. */
    @DeleteMapping("/routes/{id}")
    public void delete(@PathVariable long id) throws Exception {
        routeService.delete(id);
    }
}
