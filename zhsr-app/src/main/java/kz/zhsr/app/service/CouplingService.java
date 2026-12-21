package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.ref.RefResolver;
import kz.kis.kisdbtools.repository.Db;
import kz.kis.kisdbtools.repository.DbRecMapper;
import kz.zhsr.app.constants.TripRouteWagonChangeType;
import kz.zhsr.app.dto.composition.WagonBusy;
import kz.zhsr.app.dto.trip.CouplingWagon;
import kz.zhsr.app.dto.trip.TripCrew;
import kz.zhsr.core.constants.LocationType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Прицепка и отцепка в маршруте рейса сразу, без плана (Ф-АКТ-01): список вагонов и оформление. Права и проверки - в
 * {@link CompositionService}: ЛНП рейса, мастер депо станции маршрута, администратор; маршрут рейса в статусе
 * «выполняется», промежуточная остановка.
 */
@Service
public class CouplingService {

    /**
     * Прицепка или отцепка в рейсе.
     *
     * @param changeType     вид: константы TripRouteWagonChangeType
     * @param routeStation   промежуточная остановка маршрута (route_station)
     * @param comment        основания, примечания (приказ, причина); может быть пусто
     * @param wagons         id вагонов
     * @param time           фактическое время, ISO с часовым поясом; null - сейчас
     * @param seq            прицепка: позиция первого вагона в составе маршрута рейса, с 1; null - в конец
     * @param nums           прицепка: номера вагонов в составе, по одному на вагон; null (весь список или номер) -
     *                       номер по порядку
     * @param responsibleUsrs ответственные за вагоны; пусто - не назначены
     */
    public record CouplingBody(int changeType, long routeStation, String comment, List<Long> wagons,
                               OffsetDateTime time, Integer seq, List<Integer> nums, List<Long> responsibleUsrs) {
    }

    private final Db db;
    private final TripService tripService;
    private final CompositionService compositionService;
    private final RefResolver refResolver;
    private final SectionService sectionService;

    public CouplingService(Db db, TripService tripService, CompositionService compositionService,
                           RefResolver refResolver,
                           SectionService sectionService) {
        this.sectionService = sectionService;
        this.db = db;
        this.tripService = tripService;
        this.compositionService = compositionService;
        this.refResolver = refResolver;
    }

    /**
     * Вагоны для прицепки или отцепки: для отцепки - которые едут в составе маршрута рейса, по позиции; для прицепки -
     * узла станции (станции участка, их депо и парков отстоя). Прицепить можно только вагон на самой станции, не
     * занятый в другом маршруте рейса.
     *
     * @param station станция остановки; для отцепки не нужна
     */
    public List<CouplingWagon> wagons(long tripRoute, int type, Long station) throws Exception {
        tripService.requireRoute(tripRoute);
        if (type == TripRouteWagonChangeType.DETACH) {
            return tripService.loadRoute(tripRoute).getWagons().stream()
                    .filter(TripCrew.Wagon::isRiding)
                    .map(w -> {
                        CouplingWagon c = new CouplingWagon();
                        c.setWagon(w.getWagon());
                        c.setNumber(w.getNumber());
                        c.setSeq(w.getSeq());
                        c.setNum(w.getNum());
                        c.setWagonType(w.getWagonType());
                        c.setLocationType(w.getLocationType());
                        c.setPlace(w.getPlace());
                        c.setWagonStatusType(w.getWagonStatusType());
                        c.setAvailable(true);
                        return c;
                    }).toList();
        }
        if (type != TripRouteWagonChangeType.ATTACH) {
            throw ApiException.badRequest("Неизвестный вид изменения");
        }
        if (station == null) {
            return List.of();
        }
        SectionService.Node node = sectionService.node(station);
        Map<String, Object> params = new HashMap<>();
        params.put("stations", node.stations());
        params.put("section", node.section());
        List<DbRec> recs = db.loadSql(TripSql.attachCandidates(), params);
        List<CouplingWagon> res = DbRecMapper.toList(recs, CouplingWagon.class);
        Map<String, WagonBusy> busy = compositionService.factBusy(res.stream().map(CouplingWagon::getWagon).toList())
                .stream().collect(Collectors.toMap(WagonBusy::getNumber, b -> b, (a, b) -> a));
        for (CouplingWagon w : res) {
            w.setBusy(busy.get(w.getNumber()));
            // прицепить можно вагон на самой станции остановки; вагону другой станции узла нужна передача
            w.setAvailable(Objects.equals(w.getLocationType(), LocationType.STATION) && station.equals(w.getStation())
                    && w.getBusy() == null);
        }
        refResolver.resolve(res);
        return res;
    }

    /**
     * Прицепить или отцепить вагоны в маршруте рейса фактом. Отцепленный вагон встаёт на станцию остановки, «в
     * простое», выходит из поезда и снимается с проводников; они остаются в рейсе. Прицепленный вагон уходит «в рейс»,
     * «в пути», и входит в поезд маршрута рейса. Ответственные - выбранные; пусто - не назначены.
     */
    @Transactional
    public TripCrew couple(long tripRoute, CouplingBody body) throws Exception {
        tripService.requireRoute(tripRoute);
        CompositionService.ChangeBody change = new CompositionService.ChangeBody(body.wagons(), body.nums(), true,
                body.time(), body.routeStation(), body.seq(), body.comment(), body.responsibleUsrs());
        if (body.changeType() == TripRouteWagonChangeType.ATTACH) {
            compositionService.attach(tripRoute, change);
        } else if (body.changeType() == TripRouteWagonChangeType.DETACH) {
            compositionService.detach(tripRoute, change);
        } else {
            throw ApiException.badRequest("Неизвестный вид изменения");
        }
        return tripService.loadRoute(tripRoute);
    }

}
