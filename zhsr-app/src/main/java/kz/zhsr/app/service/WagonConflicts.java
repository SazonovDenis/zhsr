package kz.zhsr.app.service;

import kz.zhsr.app.constants.ReadinessLevel;
import kz.zhsr.app.constants.WagonLocationCause;
import kz.zhsr.app.constants.WagonProblemType;
import kz.zhsr.app.dto.composition.PlanProblem;
import kz.zhsr.app.dto.composition.WagonProblem;
import kz.zhsr.app.dto.ref.TripRouteRef;
import kz.zhsr.app.dto.ref.WagonRef;
import kz.zhsr.app.dto.wagon.TransferPlace;
import kz.zhsr.core.constants.LocationType;
import kz.zhsr.core.constants.TripStatus;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Конфликты планов вагона по {@link WagonModel} (doc/tz.checks.md, раздел 5): неготовность к маршрутам рейса и
 * передачам. Занятость - пребывание вагона в другом маршруте рейса, которое пересекается с нужным промежутком времени.
 * Расположение проверяется, только если занятости нет. Поезд на расположение не влияет: после прибытия вагон стоит на
 * станции прибытия, хотя остаётся в поезде.
 */
public final class WagonConflicts {

    private WagonConflicts() {
    }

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

    /** Проблема вагона в строке плана: маршрута рейса или передачи. */
    record Found(String rowKey, OffsetDateTime dt, Long tripRoute, WagonProblem problem) {

        /** Одна и та же проблема до и после изменения - по строке, виду и месту. */
        String id() {
            WagonProblem p = problem;
            return rowKey + "|" + p.getWagon().getId() + "|" + p.getWagonProblemType() + "|" + p.getLocationType()
                    + "|" + p.getPlace() + "|" + p.getNeedDt().toInstant() + "|"
                    + (p.getTripRoute() == null ? null : p.getTripRoute().getId()) + "|" + p.getDbeg() + "|"
                    + p.getDend();
        }

        /** Проблема из-за передачи, которая ожидает приёма. */
        boolean byPending() {
            return problem.isFact() && Objects.equals(problem.getCauseType(), WagonLocationCause.TRANSFER);
        }

        /** Потребность плана без места, где вагон окажется вместо нужного. */
        String needId() {
            return rowKey + "|" + (problem.getWagonProblemType() == WagonProblemType.TAKEN) + "|"
                    + problem.getNeedDt().toInstant();
        }
    }

    // --- все проблемы вагона

    /**
     * Все проблемы вагона по будущим планам, маршрутам рейса и передачам, и встречные проблемы планов, которые забирают
     * вагон у этих планов.
     */
    static List<Found> all(WagonModel m, WagonModel.Wagon w) {
        List<Found> res = new ArrayList<>();
        for (Need need : planNeeds(m, w)) {
            WagonModel.Route route = m.routes.get(need.tripRoute());
            for (WagonProblem p : problems(m, need)) {
                res.add(new Found(routeKey(route.id), route.beg, route.id, p));
            }
        }
        for (WagonModel.Event e : w.plans(WagonLocationCause.TRANSFER)) {
            if (w.handedOver(e)) {
                continue;
            }
            for (WagonProblem p : transferProblems(m, w, e)) {
                res.add(new Found(transferKey(e.dt()), e.dt(), null, p));
            }
        }
        res.addAll(taken(m, w, res));
        return res;
    }

    /**
     * Конфликты самой передачи op: планы, которым она мешает. Применяет передачу к данным. План, который не исполнялся и
     * до передачи, не называется. «Куда» ещё не выбрано - вагон забирают из «откуда», поэтому планы, которым он там
     * нужен, не исполнятся при любом «куда»; у проблемы из-за самой передачи место вагона не известно:
     * locationType и place - null, causeType - TRANSFER.
     */
    static List<Found> takenAway(WagonModel m, WagonModel.Wagon w, WagonPlanner.Operation op) {
        Set<String> before = new HashSet<>();
        all(m, w).stream().filter(f -> !f.byPending()).forEach(f -> before.add(f.needId()));
        // факт может отработать наступивший план из того же «откуда»: какой - видно по «куда»
        Set<String> marked = new HashSet<>();
        if (op.fact() && op.plan() == null && op.to().filled() == 0) {
            w.plans(WagonLocationCause.TRANSFER).stream()
                    .filter(e -> Objects.equals(e.from(), op.from()) && !e.dt().isAfter(op.dt()))
                    .forEach(e -> marked.add(transferKey(e.dt())));
        }
        WagonPlanner.apply(m, op);
        List<Found> res = new ArrayList<>();
        for (Found f : all(m, w)) {
            WagonProblem p = f.problem();
            boolean unknown = p.getLocationType() != null && p.getPlace() == null;
            if (before.contains(f.needId()) || marked.contains(f.rowKey())
                    // встречная проблема самой передачи: её уже называет план, у которого забирают вагон
                    || unknown && p.getWagonProblemType() == WagonProblemType.TAKEN) {
                continue;
            }
            if (unknown) {
                p.setLocationType(null);
                p.setCauseType(WagonLocationCause.TRANSFER);
                p.setCauseDt(op.dt());
            }
            res.add(f);
        }
        return res;
    }

    /** Строки планов с их проблемами, по времени. */
    static List<PlanProblem> rows(List<Found> found) {
        Map<String, PlanProblem> rows = new LinkedHashMap<>();
        for (Found f : found) {
            rows.computeIfAbsent(f.rowKey(), k -> {
                PlanProblem row = new PlanProblem();
                row.setDt(f.dt());
                row.setTripRoute(f.tripRoute() == null ? null : new TripRouteRef(f.tripRoute()));
                row.setTransfer(f.tripRoute() == null);
                row.setProblems(new ArrayList<>());
                return row;
            }).getProblems().add(f.problem());
        }
        List<PlanProblem> res = new ArrayList<>(rows.values());
        res.sort(Comparator.comparing(PlanProblem::getDt));
        return res;
    }

    private static String routeKey(long tripRoute) {
        return "route " + tripRoute;
    }

    private static String transferKey(OffsetDateTime dt) {
        return "transfer " + dt.toInstant();
    }

    /**
     * Потребности планов вагона: маршрут рейса, на отправлении которого вагон едет (у выполняющегося - сейчас), и
     * маршрут рейса, который прицепляет вагон планом на остановке.
     */
    private static List<Need> planNeeds(WagonModel m, WagonModel.Wagon w) {
        List<Need> res = new ArrayList<>();
        // пребывания вагона в одном маршруте рейса могут быть разделены отцепкой: маршрут рейса - один раз
        Set<Long> seen = new HashSet<>();
        for (WagonModel.Stay s : m.stays(w)) {
            WagonModel.Route r = s.route;
            if (!r.active() || seen.contains(r.id)) {
                continue;
            }
            // вагон, который по факту прицепили после планового отправления неотмеченного маршрута рейса, едет им
            OffsetDateTime departure = r.inProgress() ? m.now : s.fact() && s.beg.isAfter(r.beg) ? s.beg : r.beg;
            // после отцепки в пути вагон маршруту рейса не нужен
            OffsetDateTime last = s.end != null && s.end.isBefore(r.fin) ? s.end : r.fin;
            if (s.covers(departure)) {
                seen.add(r.id);
                res.add(new Need(w.id, r.id, r.inProgress() ? null : r.departureStation, departure,
                        last.isAfter(departure) ? last : departure.plusMinutes(1)));
            } else if (s.beg.isAfter(departure) && !s.fact()) {
                // прицепка на остановке в пути и прицепка к опаздывающему маршруту рейса: нужен на станции прицепки
                seen.add(r.id);
                res.add(new Need(w.id, r.id, s.attach.station(), s.beg,
                        last.isAfter(s.beg) ? last : s.beg.plusMinutes(1)));
            }
        }
        return res;
    }

    /**
     * Встречные проблемы: планы одного вагона, которые не складываются в одну цепочку, равноправны, поэтому проблему
     * получает и план, из-за которого она есть. Факт не конкурент: у выполненного действия проблем нет. У плана-причины -
     * одна запись на вагон, по самому раннему плану, у которого он забирает вагон.
     */
    private static List<Found> taken(WagonModel m, WagonModel.Wagon w, List<Found> direct) {
        Map<String, Found> res = new LinkedHashMap<>();
        direct.stream().sorted(Comparator.comparing(Found::dt)).forEach(found -> {
            Found cause = causePlan(m, w, found);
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
    private static Found causePlan(WagonModel m, WagonModel.Wagon w, Found found) {
        WagonProblem p = found.problem();
        WagonProblem back = new WagonProblem();
        back.setWagon(new WagonRef(w.id));
        back.setWagonProblemType(WagonProblemType.TAKEN);
        back.setCompetition(true);
        back.setReadinessLevel(ReadinessLevel.CRITICAL);
        back.setNeedDt(p.getNeedDt());
        back.setNeedStation(p.getNeedStation());
        back.setNeedLocationType(p.getNeedLocationType());
        back.setNeedPlace(p.getNeedPlace());
        back.setTripRoute(found.tripRoute() == null ? null : new TripRouteRef(found.tripRoute()));
        if (p.getWagonProblemType() == WagonProblemType.BUSY) {
            return p.isFact() ? null : routePlan(m, p.getTripRoute().getId(), false, back);
        }
        back.setLocationType(p.getLocationType());
        back.setPlace(p.getPlace());
        back.setStation(p.getStation());
        if (p.getCauseType() == null) {
            return null;
        }
        return switch (p.getCauseType()) {
            case WagonLocationCause.ARRIVAL -> routePlan(m, p.getCauseTripRoute().getId(), true, back);
            case WagonLocationCause.DETACH -> routePlan(m, p.getCauseTripRoute().getId(), false, back);
            // передача, которая ожидает приёма, - факт, а не план
            case WagonLocationCause.TRANSFER -> p.isFact() ? null : new Found(transferKey(p.getCauseDt()), p.getCauseDt(), null, back);
            default -> null;
        };
    }

    /**
     * Строка маршрута рейса id с проблемой problem; null - маршрут рейса не действует.
     *
     * @param onlyPlanned только неотмеченный маршрут рейса: отправленный - уже факт
     */
    private static Found routePlan(WagonModel m, long id, boolean onlyPlanned, WagonProblem problem) {
        WagonModel.Route r = m.routes.get(id);
        if (r == null || !r.active() || onlyPlanned && r.status != TripStatus.PLANNED) {
            return null;
        }
        return new Found(routeKey(id), r.beg, id, problem);
    }

    // --- проблемы одной потребности

    static List<WagonProblem> problems(WagonModel m, Need need) {
        WagonModel.Wagon w = m.wagon(need.wagon());
        List<WagonProblem> res = new ArrayList<>();
        for (WagonModel.Stay s : m.stays(w)) {
            if (s.route.id != need.tripRoute() && s.overlaps(need.from(), need.to())) {
                res.add(busy(need, s));
            }
        }
        if (res.isEmpty() && need.station() != null) {
            WagonProblem place = location(m, w, need);
            if (place != null) {
                res.add(place);
            }
        }
        return res;
    }

    static WagonProblem busy(Need need, WagonModel.Stay stay) {
        WagonProblem p = problem(need, WagonProblemType.BUSY);
        p.setFact(stay.fact());
        p.setCompetition(!stay.fact());
        p.setTripRoute(new TripRouteRef(stay.route.id));
        p.setDbeg(stay.beg);
        p.setDend(stay.end);
        p.setDendStation(stay.endStation);
        return p;
    }

    private static WagonProblem location(WagonModel m, WagonModel.Wagon w, Need need) {
        WagonModel.Spot spot = m.spot(w, need.from(), null);
        if (spot.is(LocationType.STATION, need.station())) {
            return null;
        }
        Long section = m.section(spot.type(), spot.place());
        // место того же участка - достаточно передачи (с другой станции участка, из депо или парка отстоя), другой
        // участок - нужен перегоночный рейс
        int type = section == null || !section.equals(m.section((long) LocationType.STATION, need.station()))
                ? WagonProblemType.SECTION
                : spot.station() != null ? WagonProblemType.STATION : WagonProblemType.YARD;
        WagonProblem p = problem(need, type);
        p.setNeedStation(need.station());
        setSpot(m, p, spot);
        return p;
    }

    /** Что мешает плану передачи: вагон в это время в маршруте рейса или не в расположении «откуда». */
    static List<WagonProblem> transferProblems(WagonModel m, WagonModel.Wagon w, WagonModel.Event transfer) {
        OffsetDateTime dt = transfer.dt();
        Need need = new Need(w.id, 0, null, dt, dt.plusMinutes(1));
        List<WagonProblem> res = new ArrayList<>(problems(m, need));
        // вагон по факту прицепили после планового времени неотмеченной передачи: он в маршруте рейса, пока отцепка не
        // запланирована раньше передачи
        for (WagonModel.Stay fact : m.factStays(w)) {
            boolean detached = w.plans(WagonLocationCause.DETACH).stream()
                    .anyMatch(e -> Objects.equals(e.tripRoute(), fact.route.id) && !e.dt().isAfter(dt));
            if (!fact.beg.isBefore(need.to()) && !detached) {
                res.add(busy(need, fact));
            }
        }
        TransferPlace from = transfer.from();
        if (!res.isEmpty()) {
            // вагон в рейсе: сообщение называет и то место, где по плану передачи он должен быть
            for (WagonProblem p : res) {
                p.setNeedLocationType(from.locationType());
                p.setNeedPlace(WagonModel.placeId(from));
            }
            return res;
        }
        WagonModel.Spot spot = m.spot(w, dt, transfer);
        if (spot.is(from.locationType(), WagonModel.placeId(from))) {
            return res;
        }
        WagonProblem p = problem(need, WagonProblemType.PLACE);
        p.setNeedLocationType(from.locationType());
        p.setNeedPlace(WagonModel.placeId(from));
        setSpot(m, p, spot);
        res.add(p);
        return res;
    }

    /** Где вагон окажется и почему: смена расположения по планам или текущее расположение. */
    private static void setSpot(WagonModel m, WagonProblem p, WagonModel.Spot spot) {
        p.setLocationType(spot.type());
        p.setPlace(spot.place());
        p.setStation(spot.station());
        WagonModel.Move move = spot.move();
        if (move != null) {
            p.setCauseType(move.cause());
            p.setCauseDt(move.dt());
            p.setCauseTripRoute(move.tripRoute() == null ? null : new TripRouteRef(move.tripRoute()));
            if (move.event() != null && move.event().fact()) {
                // передача, которая ожидает приёма
                p.setFact(true);
                return;
            }
            // прибытие отправленного маршрута рейса - уже факт, а не план
            p.setCompetition(move.cause() != WagonLocationCause.ARRIVAL
                    || m.routes.get(move.tripRoute()).status == TripStatus.PLANNED);
            return;
        }
        p.setCauseType(WagonLocationCause.CURRENT);
        if (spot.type() == null || spot.type() != LocationType.TRIP || spot.place() == null) {
            return;
        }
        p.setCauseTripRoute(new TripRouteRef(spot.place()));
        WagonModel.Route r = m.routes.get(spot.place());
        if (r != null && r.active()) {
            p.setCauseDt(r.fin);
            p.setCauseStation(r.arrivalStation);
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
