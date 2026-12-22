package kz.zhsr.app.service;

import kz.zhsr.app.constants.WagonLocationCause;
import kz.zhsr.app.dto.composition.AttachDetach;
import kz.zhsr.app.dto.ref.TripRouteRef;
import kz.zhsr.app.dto.ref.WagonRef;
import kz.zhsr.app.dto.wagon.TransferPlace;
import kz.zhsr.app.service.WagonPlanner.Operation;
import kz.zhsr.core.constants.LocationType;
import kz.zhsr.core.constants.TripStatus;
import kz.zhsr.core.constants.WagonStatus;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Правила прицепки, отцепки и передачи (doc/tz.checks.md) - единственное место, где они записаны. Окно показывает
 * блокеры и предупреждения, сохранение по тем же блокерам отклоняет операцию. Работает только с {@link WagonModel} в
 * памяти.
 */
final class WagonChecker {

    /** Состояния рабочего парка: прицепить можно только такой вагон. */
    static final Set<Long> WORKING = Set.of(WagonStatus.IN_IDLE, WagonStatus.IN_TRIP, WagonStatus.RESERVE);

    /** Расхождение времени по расписанию с временем прицепки, мин, которое не считается опозданием. */
    private static final long LATE_TOLERANCE_MIN = 10;

    /** Столько будущего у факта - погрешность часов телефона. */
    private static final Duration CLOCK_SKEW = Duration.ofMinutes(1);

    /** Факт в пути и передачу оформляют не позже этого срока. */
    private static final Duration MAX_AGE = Duration.ofDays(1);

    private WagonChecker() {
    }

    /** Проверка вагона: блокеры - сохранить нельзя, предупреждения - можно. */
    static final class Check {
        final long wagon;
        final List<Msg> blockers = new ArrayList<>();
        final List<Msg> warnings = new ArrayList<>();
        /** не задано время предварительного шага или не оформлена передача фактом */
        boolean stepsUnset;
        /** передача фактом не оформлена или запрещена: место прицепки не проверяется, вагон ещё не на станции */
        boolean transferMissing;
        /** ожидающие планы, которые отработали операции: по одному на операцию; null - без плана */
        final List<Long> plans = new ArrayList<>();
        /** первый блокер - нет права */
        boolean forbidden;
        /** у вагона не указан нужный предварительный шаг: место прицепки отдельно не проверяется */
        private boolean stepMissing;

        Check(long wagon) {
            this.wagon = wagon;
        }

        void block(String key, Object... params) {
            block(Msg.of(key, params));
        }

        void block(Msg msg) {
            if (!blockers.contains(msg)) {
                blockers.add(msg);
            }
        }

        private void forbid(String key, Object... params) {
            forbidden |= blockers.isEmpty();
            block(key, params);
        }

        private void warn(String key, Object... params) {
            Msg msg = Msg.of(key, params);
            if (!warnings.contains(msg)) {
                warnings.add(msg);
            }
        }
    }

    /**
     * Проверить операции вагона по порядку и применить их к модели: каждая следующая проверяется с учётом результата
     * предыдущей.
     *
     * @param ops операции одного вагона; последняя - целевая, перед ней - формирующие
     */
    static Check check(WagonModel m, List<Operation> ops) {
        Operation target = ops.get(ops.size() - 1);
        Check c = new Check(target.wagon());
        WagonModel.Wagon w = m.wagon(target.wagon());
        if (w == null) {
            c.block("вагон не найден");
            return c;
        }
        if (target.cause() == WagonLocationCause.ATTACH) {
            checkSteps(c, m, w, target, ops.subList(0, ops.size() - 1));
        }
        for (Operation op : ops) {
            boolean step = op != target;
            WagonModel.Event plan = op.fact() && op.dt() != null ? WagonPlanner.planOf(m, op) : null;
            c.plans.add(plan == null ? null : plan.id());
            if (op.dt() == null) {
                if (step) {
                    c.stepsUnset = true;
                } else {
                    c.block("укажите время операции");
                }
                continue;
            }
            if (step && op.dt().isAfter(target.dt())) {
                c.block("{what} в {time} — позже прицепки: предварительный шаг должен быть не позже неё",
                        "what", what(op), "time", op.dt());
            }
            if (step && !op.fact() && op.cause() == WagonLocationCause.TRANSFER) {
                ops.stream().filter(d -> d.cause() == WagonLocationCause.DETACH && d.dt() != null
                        && d.dt().isAfter(op.dt())).findFirst()
                        .ifPresent(d -> c.block("отцепка в {time} — позже передачи: вагон передаётся после отцепки",
                                "time", d.dt()));
            }
            if (step && op.fact() && op.cause() == WagonLocationCause.TRANSFER && transferMissing(c, m, op)) {
                continue;
            }
            boolean known = op.cause() == WagonLocationCause.TRANSFER ? transfer(c, m, w, op, step && op.fact())
                    : change(c, m, w, op, target, step);
            if (known) {
                WagonPlanner.apply(m, op);
            }
        }
        return c;
    }

    /**
     * Передачу фактом перед прицепкой выполнить пока нельзя: пользователь не может принять вагон (акт ждал бы приёма, а
     * прицепка нужна сразу) - блокер, или передача не оформлена - имущество, сдавший или принявший не указаны.
     */
    private static boolean transferMissing(Check c, WagonModel m, Operation op) {
        if (placesRefusal(m, op.from(), op.to()) != null) {
            return false;
        }
        Long section = m.section(op.from().locationType(), WagonModel.placeId(op.from()));
        if (!TransferService.canTake(m.me, op.to(), section)) {
            c.forbid("нужна передача на станцию {station}: принять вагон может приёмщик участка станции, планировщик "
                    + "вагонов или администратор", "station", m.name(LocationType.STATION, op.to().station()));
            c.transferMissing = true;
        } else if (op.withProperty() == null) {
            c.stepsUnset = true;
            c.transferMissing = true;
        }
        return c.transferMissing;
    }

    private static Msg what(Operation op) {
        return op.cause() == WagonLocationCause.TRANSFER ? Msg.of("передача") : Msg.of("отцепка");
    }

    // --- общее

    /** Ожидание приёма и время операции относительно фактов вагона. */
    private static void wagonTime(Check c, WagonModel m, WagonModel.Wagon w, Operation op, boolean step,
                                  boolean recent) {
        if (w.pendingAct != null && op.cause() == WagonLocationCause.TRANSFER && !step) {
            // окно передачи называет и то, как вагон передаётся по акту, который ждёт приёма
            Msg property = Msg.of(w.pendingWithProperty == null ? "имущество не указано"
                    : w.pendingWithProperty ? "с имуществом" : "без имущества");
            if (op.fact()) {
                c.block("вагон ожидает приёма по акту {act}, {property}: сначала примите вагон, откажите в приёме или "
                        + "отмените акт", "act", w.pendingAct, "property", property);
            } else {
                c.warn("вагон ожидает приёма по акту {act}, {property}", "act", w.pendingAct, "property", property);
            }
        } else if (w.pendingAct != null) {
            if (op.fact()) {
                c.block("вагон ожидает приёма по акту {act}: сначала примите вагон, откажите в приёме или отмените акт",
                        "act", w.pendingAct);
            } else {
                c.warn("вагон ожидает приёма по акту {act}", "act", w.pendingAct);
            }
        }
        if (op.fact() && op.dt().isAfter(m.now.plus(CLOCK_SKEW))) {
            c.block("время операции {time} ещё не наступило: факт не может быть в будущем", "time", op.dt());
        }
        if (op.fact() && recent && op.dt().isBefore(m.now.minus(MAX_AGE))) {
            c.block("Время акта не может быть раньше чем сутки назад");
        }
        OffsetDateTime last = w.lastFact();
        if (last == null || !WagonModel.before(op.dt(), last)) {
            return;
        }
        if (op.fact()) {
            c.block("время операции раньше последнего факта по вагону: {time}", "time", last);
        } else if (step) {
            c.block("{what} в {time} — раньше последнего факта по вагону: {last}", "what", what(op), "time", op.dt(),
                    "last", last);
        } else {
            c.block("план не может быть раньше последнего факта по вагону: {time}", "time", last);
        }
    }

    /** Проверка времени отцепки от поезда вне рейса: ожидание приёма и последний факт вагона. */
    static Check trainDetach(WagonModel m, long wagon, boolean fact, OffsetDateTime time) {
        Check c = new Check(wagon);
        wagonTime(c, m, m.wagon(wagon), Operation.change(WagonLocationCause.DETACH, wagon, fact, time, null, null,
                null, null), false, false);
        return c;
    }

    // --- прицепка и отцепка

    /** @return маршрут рейса и станция операции известны: её можно применить */
    private static boolean change(Check c, WagonModel m, WagonModel.Wagon w, Operation op, Operation target,
                                  boolean step) {
        WagonModel.Route r = op.tripRoute() == null ? null : m.routes.get(op.tripRoute());
        if (r == null || op.routeStation() == null) {
            c.block(step ? "укажите маршрут рейса и станцию отцепки" : "Выберите остановку маршрута рейса");
            return false;
        }
        WagonModel.Stop stop = r.stop(op.routeStation());
        // станцию следования выбирает только отцепка перед прицепкой; записанный план остаётся на своей станции
        if (stop == null || !stop.haveStop() && !step && op.plan() == null) {
            c.block("Выберите остановку маршрута рейса");
            return false;
        }
        if (r.status == TripStatus.CANCELLED) {
            c.block("Маршрут рейса закончен или отменён");
            return false;
        }
        boolean attach = op.cause() == WagonLocationCause.ATTACH;
        right(c, r, op, step);
        wagonTime(c, m, w, op, step, r.inProgress());
        if (r.lastFact != null && WagonModel.before(op.dt(), r.lastFact)) {
            c.block(op.fact() ? "время операции раньше последнего факта маршрута рейса: {time}"
                    : "план не может быть раньше последнего факта маршрута рейса: {time}", "time", r.lastFact);
        }
        if (op.fact()) {
            routeFact(c, m, r, op, stop, target, attach);
        } else {
            routePlan(c, m, r, op, stop, attach);
        }
        if (attach) {
            attach(c, m, w, r, op, stop);
        } else {
            detach(c, m, w, r, op, stop);
        }
        return true;
    }

    private static void right(Check c, WagonModel.Route r, Operation op, boolean step) {
        if (op.mark()) {
            if (!r.rights.mark()) {
                c.forbid("План маршрута рейса отмечает планировщик вагонов или ЛНП рейса");
            }
        } else if (op.fact() && !r.rights.fact()) {
            if (step) {
                c.forbid("отцепить фактом от {trip} может планировщик вагонов, а у маршрута рейса в пути — ещё ЛНП "
                        + "того рейса и мастер депо станции маршрута", "trip", r.ref);
            } else if (r.inProgress()) {
                c.forbid("Состав маршрута рейса в пути меняет планировщик вагонов, ЛНП рейса или мастер депо станции "
                        + "маршрута");
            } else {
                c.forbid("Состав меняет планировщик вагонов");
            }
        } else if (!op.fact() && op.plan() != null) {
            // исправление и возврат плана
            if (!r.rights.mark()) {
                c.forbid("План исправляет планировщик вагонов или ЛНП рейса");
            }
        } else if (!op.fact() && !r.rights.plan()) {
            c.forbid("Состав меняет планировщик вагонов");
        }
    }

    /** Факт: только по отметкам маршрута рейса, расписание не учитывается. */
    private static void routeFact(Check c, WagonModel m, WagonModel.Route r, Operation op, WagonModel.Stop stop,
                                  Operation target, boolean attach) {
        String station = m.name(LocationType.STATION, stop.station());
        boolean departure = stop.index() == index(r.first());
        if (r.arrived != null) {
            if (attach && !r.arrived.isAfter(op.dt())) {
                c.block("маршрут рейса прибыл в {time}: прицепить к нему позже нельзя", "time", r.arrived);
            } else if (!attach && op != target && !Objects.equals(stop.station(), r.arrivalStation)) {
                c.block("{trip} прибыл в {time}: на станции {station} отцепить нельзя", "trip", r.ref,
                        "time", r.arrived, "station", station);
            } else {
                c.block("Маршрут рейса закончен или отменён");
            }
        } else if (r.departed == null) {
            if (!departure) {
                c.block("маршрут рейса к {time} ещё не отправлен: поезда на станции {station} ещё не было",
                        "time", op.dt(), "station", station);
            }
        } else if (departure || stop.index() >= index(r.last())) {
            c.block("Выберите промежуточную остановку маршрута");
        } else if (r.departed.isAfter(op.dt())) {
            c.block("маршрут рейса отправлен в {departed}, позже операции: в {time} поезда на станции {station} ещё "
                    + "не было", "departed", r.departed, "time", op.dt(), "station", station);
        }
    }

    private static void routePlan(Check c, WagonModel m, WagonModel.Route r, Operation op, WagonModel.Stop stop,
                                  boolean attach) {
        if (stop.index() >= index(r.last())) {
            c.block("На станции прибытия изменения состава не планируются");
        }
        if (!attach) {
            return;
        }
        if (r.arrived != null && !r.arrived.isAfter(op.dt())) {
            c.warn("прицепка запланирована после фактического прибытия маршрута рейса в {time}", "time", r.arrived);
        } else if (r.departed != null && stop.index() == index(r.first()) && r.departed.isBefore(op.dt())) {
            c.warn("прицепка запланирована на {attach}, после фактического отправления маршрута рейса со станции "
                            + "{station} в {time}", "attach", op.dt(),
                    "station", m.name(LocationType.STATION, stop.station()), "time", r.departed);
        }
    }

    private static int index(WagonModel.Stop stop) {
        return stop == null ? -1 : stop.index();
    }

    private static void attach(Check c, WagonModel m, WagonModel.Wagon w, WagonModel.Route r, Operation op,
                               WagonModel.Stop stop) {
        working(c, w);
        boolean in = op.fact() ? m.inRouteByFact(w, r.id)
                : m.stays(w).stream().anyMatch(s -> s.route.id == r.id && s.covers(op.dt())
                && (op.plan() == null || !op.plan().equals(s.attach.id())));
        if (in) {
            c.block("вагон уже в составе маршрута рейса");
        }
        if (!op.fact() || c.stepMissing || in) {
            return;
        }
        WagonModel.Stay other = m.factStays(w).stream().filter(s -> s.route.id != r.id).findFirst().orElse(null);
        if (other != null) {
            c.block("вагон по факту в составе {trip}: сначала нужна отцепка", "trip", other.route.ref);
        }
        WagonModel.Spot spot = m.placeAt(w, op.dt(), false);
        if (c.transferMissing || spot.is(LocationType.STATION, stop.station())) {
            return;
        }
        String station = m.name(LocationType.STATION, stop.station());
        if (inSectionOf(m, spot, stop.station())) {
            c.block("нужна передача из {place} на станцию {station}",
                    "place", m.name(spot.type(), spot.place()), "station", station);
        } else {
            c.block("вагон на момент операции {time} не на станции {station}: фактом прицепляется вагон, стоящий на "
                    + "станции", "time", op.dt(), "station", station);
        }
    }

    /** Вагон рабочего парка, в эксплуатации. */
    private static void working(Check c, WagonModel.Wagon w) {
        if (w.retired) {
            c.block("вагон выведен из эксплуатации");
        } else if (w.status == null || !WORKING.contains(w.status)) {
            c.block("вагон не в рабочем парке");
        }
    }

    /** Вагон в депо или парке отстоя участка станции. */
    private static boolean inSectionOf(WagonModel m, WagonModel.Spot spot, long station) {
        if (spot.type() == null || spot.type() != LocationType.DEPOT && spot.type() != LocationType.YARD) {
            return false;
        }
        Long section = m.section(spot.type(), spot.place());
        return section != null && section.equals(m.section((long) LocationType.STATION, station));
    }

    private static void detach(Check c, WagonModel m, WagonModel.Wagon w, WagonModel.Route r, Operation op,
                               WagonModel.Stop stop) {
        if (!op.fact()) {
            boolean in = m.stays(w).stream().anyMatch(s -> s.route.id == r.id && s.covers(op.dt()));
            if (hasOtherDetach(m, w, op)) {
                c.block("у вагона уже запланирована отцепка от этого маршрута рейса");
            } else if (!in && !replacesDetach(m, w, op)) {
                // пребывания - по началу; есть пребывание позже отцепки - вагон в состав ещё не прицеплен
                WagonModel.Stay next = m.stays(w).stream()
                        .filter(s -> s.route.id == r.id && s.beg.isAfter(op.dt())).findFirst().orElse(null);
                if (next != null) {
                    c.block("отцепить в {time} нельзя: вагон ещё не прицеплен к {trip}, прицепка - {attach}",
                            "time", op.dt(), "trip", r.ref, "attach", next.beg);
                } else {
                    c.block("на {time} вагона в составе маршрута рейса по плану уже нет", "time", op.dt());
                }
            }
            return;
        }
        if (r.arrived != null) {
            return;
        }
        if (!m.inRouteByFact(w, r.id)) {
            c.block("на {time} вагона в составе маршрута рейса уже нет", "time", op.dt());
            return;
        }
        WagonModel.Spot spot = m.placeAt(w, op.dt(), false);
        if (r.inProgress()) {
            if (!spot.is(LocationType.TRIP, r.id)) {
                c.block("вагон не едет в этом маршруте рейса");
            }
        } else if (!spot.is(LocationType.STATION, stop.station()) && !inSectionOf(m, spot, stop.station())) {
            c.block("вагон на {time} не на станции отправления: отцепить его можно только там, где он был",
                    "time", op.dt());
        }
    }

    /**
     * У вагона есть другая плановая отцепка от того же маршрута рейса, и между отцепками нет прицепки к нему.
     */
    private static boolean hasOtherDetach(WagonModel m, WagonModel.Wagon w, Operation op) {
        return w.plans(WagonLocationCause.DETACH).stream()
                .filter(e -> Objects.equals(e.tripRoute(), op.tripRoute()) && !Objects.equals(e.id(), op.plan()))
                .anyMatch(e -> {
                    OffsetDateTime from = e.dt().isBefore(op.dt()) ? e.dt() : op.dt();
                    OffsetDateTime to = e.dt().isBefore(op.dt()) ? op.dt() : e.dt();
                    return Stream.concat(w.plans.stream(), w.facts.stream())
                            .noneMatch(a -> a.is(WagonLocationCause.ATTACH) && Objects.equals(a.tripRoute(), op.tripRoute())
                                    && !a.dt().isBefore(from) && !a.dt().isAfter(to));
                });
    }

    /** Исправляемая отцепка переносится позже: до правки пребывание вагона кончает она сама. */
    private static boolean replacesDetach(WagonModel m, WagonModel.Wagon w, Operation op) {
        WagonModel.Event old = WagonPlanner.planOf(m, op);
        if (old == null) {
            return false;
        }
        w.plans.remove(old);
        w.changed();
        boolean in = m.stays(w).stream().anyMatch(s -> s.route.id == op.tripRoute() && s.covers(op.dt()));
        w.plans.add(old);
        w.changed();
        return in;
    }

    // --- формирующие операции

    /** Нужные перед прицепкой отцепка и передача указаны; предупреждения об отцепке. */
    private static void checkSteps(Check c, WagonModel m, WagonModel.Wagon w, Operation op, List<Operation> steps) {
        WagonModel.Route route = op.tripRoute() == null ? null : m.routes.get(op.tripRoute());
        WagonModel.Stop stop = route == null ? null : route.stop(op.routeStation());
        if (stop == null || op.dt() == null) {
            return;
        }
        long station = stop.station();
        String name = m.name(LocationType.STATION, station);
        boolean detaches = steps.stream().anyMatch(s -> s.cause() == WagonLocationCause.DETACH);
        boolean transfers = steps.stream().anyMatch(s -> s.cause() == WagonLocationCause.TRANSFER);
        AttachDetach need = detachOf(m, w, op.tripRoute(), station, op.fact(), op.dt());
        if (need == null) {
            WagonModel.Spot spot = m.placeAt(w, op.dt(), !op.fact());
            if (!op.fact() && !transfers && inSectionOf(m, spot, station)) {
                c.block("нужна передача из {place} на станцию {station}",
                        "place", m.name(spot.type(), spot.place()), "station", name);
            }
            return;
        }
        TripRouteRef trip = m.routes.get(need.getTripRoute().getId()).ref;
        String where = m.name(LocationType.STATION, need.getStation());
        if (!detaches) {
            c.stepMissing = true;
            c.block("нужна отцепка от {trip} на станции {station}", "trip", trip, "station", where);
        }
        if (need.getStation() != station && !transfers) {
            c.stepMissing = true;
            c.block("нужна передача со станции {from} на станцию {station}", "from", where, "station", name);
        }
        if (!need.isHaveStop()) {
            c.warn("у маршрута {trip} нет остановки на станции {station}", "trip", trip, "station", where);
        }
        if (!op.fact() && need.isLate()
                && Duration.between(op.dt(), need.getDt()).toMinutes() > LATE_TOLERANCE_MIN) {
            c.warn("вагон в составе {trip} по расписанию будет на станции {station} только {time} — позже прицепки",
                    "trip", trip, "station", where, "time", need.getDt());
        }
    }

    /**
     * Где вагон пришлось бы отцепить перед прицепкой к маршруту рейса tripRoute на станции station во время time: вагон
     * в это время в составе другого маршрута рейса, который проходит станцию того же узла (кроме своей последней - там
     * вагон освобождает прибытие). Сначала станции с остановкой, затем - где маршрут рейса по расписанию не позже
     * прицепки и ближе к ней. Фактом - ожидающий план отцепки не позже прицепки: его время и станция. Отцепка не нужна -
     * null.
     */
    static AttachDetach detachOf(WagonModel m, WagonModel.Wagon w, long tripRoute, long station, boolean fact,
                                 OffsetDateTime time) {
        AttachDetach best = null;
        for (WagonModel.Stay stay : fact ? m.factStays(w) : m.stays(w)) {
            WagonModel.Route r = stay.route;
            if (r.id == tripRoute || !r.active() || !stay.covers(time)) {
                continue;
            }
            for (WagonModel.Stop stop : r.stops.subList(0, Math.max(0, r.stops.size() - 1))) {
                if (!m.sameNode(stop.station(), station)) {
                    continue;
                }
                AttachDetach d = attachDetach(w, r, stop, fact, time);
                if (best == null || PREFERRED.compare(d, best) < 0) {
                    best = d;
                }
            }
        }
        if (best != null && fact) {
            markWaiting(m, w, best, time);
        }
        return best;
    }

    private static final Comparator<AttachDetach> PREFERRED = Comparator.comparing((AttachDetach d) -> !d.isHaveStop())
            .thenComparing(AttachDetach::isLate)
            .thenComparing((a, b) -> a.isLate() ? a.getDt().compareTo(b.getDt()) : b.getDt().compareTo(a.getDt()));

    private static AttachDetach attachDetach(WagonModel.Wagon w, WagonModel.Route r, WagonModel.Stop stop,
                                             boolean fact, OffsetDateTime time) {
        AttachDetach d = new AttachDetach();
        d.setWagon(new WagonRef(w.id));
        d.setTripRoute(new TripRouteRef(r.id));
        d.setRouteStation(stop.id());
        d.setStation(stop.station());
        d.setDt(fact ? time : stop.dt());
        d.setHaveStop(stop.haveStop());
        d.setLate(!fact && stop.dt().isAfter(time));
        d.setFactDetachAllowed(r.rights.fact());
        d.setArrivedDt(r.arrived);
        d.setArrivalStation(r.stops.get(r.stops.size() - 1).station());
        if (!fact) {
            d.setStopFrom(stop.from());
            d.setStopTo(stop.dt());
        }
        return d;
    }

    /** Отцепка фактом отмечает ожидающий план отцепки от того же маршрута рейса не позже прицепки. */
    private static void markWaiting(WagonModel m, WagonModel.Wagon w, AttachDetach d, OffsetDateTime time) {
        WagonModel.Route r = m.routes.get(d.getTripRoute().getId());
        w.plans(WagonLocationCause.DETACH).stream()
                .filter(e -> Objects.equals(e.tripRoute(), r.id) && !e.dt().isAfter(time))
                .findFirst().ifPresent(e -> {
                    d.setPlan(e.id());
                    d.setDt(e.dt());
                    WagonModel.Stop stop = r.stop(e.routeStation());
                    if (stop != null) {
                        d.setRouteStation(stop.id());
                        d.setStation(stop.station());
                        d.setHaveStop(stop.haveStop());
                    }
                });
    }

    // --- передача

    /** Проверка передачи, у которой «куда» ещё не выбрано: ожидание приёма, время и стоит ли вагон в «откуда». */
    static Check checkFrom(WagonModel m, Operation op) {
        Check c = new Check(op.wagon());
        WagonModel.Wagon w = m.wagon(op.wagon());
        if (w == null) {
            c.block("вагон не найден");
        } else {
            wagonTime(c, m, w, op, false, true);
            if (op.fact()) {
                transferFrom(c, m, w, op);
            }
        }
        return c;
    }

    /** Фактом передаётся вагон, который стоял в «откуда»; иначе блокер называет, где вагон был. */
    private static void transferFrom(Check c, WagonModel m, WagonModel.Wagon w, Operation op) {
        TransferPlace from = op.from();
        WagonModel.Spot spot = m.placeAt(w, op.dt(), false);
        if (spot.is(from.locationType(), WagonModel.placeId(from))) {
            return;
        }
        if (spot.type() == null || spot.place() == null) {
            c.block("Вагон не там, откуда передаётся");
        } else if (spot.type() == LocationType.TRIP) {
            WagonModel.Route r = m.routes.get(spot.place());
            if (r == null) {
                c.block("вагон не там, откуда передаётся: {time} он в рейсе", "time", op.dt());
            } else {
                c.block("вагон не там, откуда передаётся: {time} он в рейсе {trip}", "time", op.dt(), "trip", r.ref);
            }
        } else {
            String name = m.name(spot.type(), spot.place());
            c.block(spot.type() == LocationType.STATION
                    ? "вагон не там, откуда передаётся: {time} он на станции {place}"
                    : spot.type() == LocationType.DEPOT
                    ? "вагон не там, откуда передаётся: {time} он в депо {place}"
                    : "вагон не там, откуда передаётся: {time} он в парке отстоя {place}",
                    "time", op.dt(), "place", name);
        }
    }

    /** @return расположения заданы: передачу можно применить */
    private static boolean transfer(Check c, WagonModel m, WagonModel.Wagon w, Operation op, boolean step) {
        TransferPlace from = op.from();
        TransferPlace to = op.to();
        Msg places = placesRefusal(m, from, to);
        if (places != null) {
            c.block(places);
            return false;
        }
        Long section = m.section(from.locationType(), WagonModel.placeId(from));
        if (!TransferService.canGive(m.me, from, section) && !TransferService.canTake(m.me, to, section)) {
            c.forbid(op.fact() ? "Передачу оформляют приёмщик и мастер депо в участке своего депо и планировщик вагонов"
                    : "Передачу планируют приёмщик и мастер депо в участке своего депо и планировщик вагонов");
        }
        wagonTime(c, m, w, op, step, true);
        if (op.mark() && WagonPlanner.planOf(m, op) == null) {
            c.block("Отмечается только ожидающий план передачи вагона");
        }
        if (op.fact()) {
            transferFrom(c, m, w, op);
            if (op.withProperty() == null) {
                c.block("укажите, передаётся вагон с имуществом или без");
            }
        }
        return true;
    }

    /** Расположения передачи: по одному, разные, одного участка; правильные - null. */
    static Msg placesRefusal(WagonModel m, TransferPlace from, TransferPlace to) {
        if (from == null || from.filled() != 1) {
            return Msg.of("Укажите, откуда передаются вагоны: станция, депо или парк отстоя");
        }
        if (to == null || to.filled() != 1) {
            return Msg.of("Укажите, куда передаются вагоны: станция, депо или парк отстоя");
        }
        if (from.equals(to)) {
            return Msg.of("Откуда и куда - одно и то же расположение");
        }
        Long section = m.section(from.locationType(), WagonModel.placeId(from));
        if (section == null || !section.equals(m.section(to.locationType(), WagonModel.placeId(to)))) {
            return Msg.of("Откуда и куда - расположения разных участков или без участка: между участками вагоны "
                    + "передаются только рейсом");
        }
        return null;
    }

    // --- удаление факта

    /** Почему нельзя удалить факт прицепки или отцепки id: после него у вагона есть другой факт; можно - null. */
    static Msg undoRefusal(WagonModel m, WagonModel.Wagon w, long id) {
        WagonModel.Event fact = w.facts.stream()
                .filter(e -> !e.is(WagonLocationCause.TRANSFER) && Objects.equals(e.id(), id))
                .findFirst().orElseThrow();
        WagonModel.Event later = w.facts.stream()
                .filter(e -> e != fact && (e.is(WagonLocationCause.TRANSFER)
                        // в одно время передача - после отцепки и до прицепки
                        ? WagonModel.before(fact.dt(), e.dt()) || fact.is(WagonLocationCause.DETACH)
                        && !WagonModel.before(e.dt(), fact.dt())
                        : e.dt().isAfter(fact.dt()) || e.dt().isEqual(fact.dt()) && e.order() > fact.order()))
                .reduce((a, b) -> b).orElse(null);
        if (later != null && later.is(WagonLocationCause.TRANSFER)) {
            return Msg.of("После этого вагон {number} передан {time}: сначала отмените передачу", "number", w.number,
                    "time", later.dt());
        }
        if (later != null) {
            return Msg.of("После этого вагон {number} прицепляли или отцепляли - сначала отмените это",
                    "number", w.number);
        }
        WagonModel.Route r = fact.tripRoute() == null ? null : m.routes.get(fact.tripRoute());
        if (r != null && !fact.moved() && r.departed != null && r.departed.isAfter(fact.dt())) {
            return Msg.of("После этого маршрут рейса уже отправился - отменить нельзя");
        }
        if (w.location() != null && WagonModel.before(fact.dt(), w.location().dbeg())) {
            return Msg.of("После этого расположение вагона {number} изменилось {time}: сначала отмените это изменение",
                    "number", w.number, "time", w.location().dbeg());
        }
        return null;
    }
}
