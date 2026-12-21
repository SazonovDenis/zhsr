package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.constants.TripRouteWagonChangeType;
import kz.zhsr.app.constants.WagonLocationCause;
import kz.zhsr.app.dto.composition.WagonCheck;
import kz.zhsr.app.dto.composition.AttachDetach;
import kz.zhsr.app.dto.composition.AttachPreview;
import kz.zhsr.app.dto.composition.PlanProblem;
import kz.zhsr.app.dto.wagon.WagonPlace;
import kz.zhsr.core.constants.LocationType;
import kz.zhsr.core.constants.WagonStatus;
import kz.zhsr.app.dto.composition.TripComposition;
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
 * составленный окном, - формирующие операции и сама прицепка. Всё записывается в одной транзакции, каждую операцию -
 * её собственный сервис с его проверками: отцепку - {@link CompositionService}, передачу - {@link TransferService},
 * прицепку - {@link CompositionService}. Ошибка любой операции откатывает всё.
 * <p>
 * Формирующие операции:
 * <ul>
 * <li>отцепка от другого маршрута рейса на станции прицепки - планом и фактом;</li>
 * <li>передача из депо или парка отстоя участка станции прицепки на станцию - только планом, тем же временем, что и
 * прицепка: факт передачи требует сдавшего и принявшего, их окно прицепки не вводит.</li>
 * </ul>
 * План на вагон не делается раньше последнего факта по вагону.
 */
@Service
public class AttachBatchService {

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
     *                     время ожидающего плана отцепки, который она отмечает, нет плана - null: время прицепки; у
     *                     передачи - заданное пользователем, null - время прицепки
     * @param tripRoute    отцепка: маршрут рейса, от которого отцепляют
     * @param routeStation отцепка: станция маршрута (route_station), на которой отцепляют
     * @param fromDepot    передача: депо, откуда (одно из трёх полей)
     * @param fromYard     передача: парк отстоя, откуда
     * @param fromStation  передача: станция узла, откуда (вагон отцеплен на другой станции узла)
     */
    public record AttachStep(int cause, OffsetDateTime dt, Long tripRoute, Long routeStation, Long fromDepot,
                             Long fromYard, Long fromStation) {
    }

    private final Db db;
    private final CurrentUserService currentUserService;
    private final CompositionService compositionService;
    private final TransferService transferService;
    private final TripRouteJournal journal;
    private final WagonProblems wagonProblems;
    private final ListService listService;
    private final DryRun dryRun;

    /** Состояния рабочего парка: прицепить можно только такой вагон. */
    private static final Set<Long> WORKING = Set.of(WagonStatus.IN_IDLE, WagonStatus.IN_TRIP, WagonStatus.RESERVE);

    /** Расхождение времени по расписанию с временем прицепки, мин, которое не считается опозданием. */
    private static final long LATE_TOLERANCE_MIN = 10;

    public AttachBatchService(Db db, CurrentUserService currentUserService, CompositionService compositionService,
                              TransferService transferService, TripRouteJournal journal, WagonProblems wagonProblems,
                              ListService listService, DryRun dryRun) {
        this.listService = listService;
        this.dryRun = dryRun;
        this.db = db;
        this.currentUserService = currentUserService;
        this.compositionService = compositionService;
        this.transferService = transferService;
        this.journal = journal;
        this.wagonProblems = wagonProblems;
    }

    /** Выполнить пакетную прицепку: формирующие операции (отцепки, затем передачи) и прицепку. */
    @Transactional
    public TripComposition attach(long tripRoute, AttachBody body) throws Exception {
        currentUserService.get();
        List<AttachWagon> wagons = requireWagons(body);
        CompositionService.AttachAt at = compositionService.attachAt(tripRoute, body.routeStation(), body.fact(),
                body.time());
        // те же правила, что у проверки окна (check): блокер отклоняет всё
        for (RuleCheck c : check(tripRoute, body)) {
            if (c.stepsUnset()) {
                throw ApiException.badRequest("Вагон {number}: укажите время предварительного шага",
                        "number", number(c.wagon()));
            }
            if (!c.blockers().isEmpty()) {
                throw ApiException.conflict("Вагон {number}: {reason}", "number", number(c.wagon()),
                        "reason", c.blockers().get(0));
            }
        }
        for (AttachWagon w : wagons) {
            for (AttachStep step : steps(w)) {
                if (step.cause() == WagonLocationCause.DETACH) {
                    detach(w.wagon(), step, body, at);
                }
            }
        }
        // передачи из одного места в одно время - одним актом плана
        Map<String, List<Long>> transfers = new LinkedHashMap<>();
        Map<String, AttachStep> transferFrom = new HashMap<>();
        Map<String, OffsetDateTime> transferAt = new HashMap<>();
        for (AttachWagon w : wagons) {
            for (AttachStep step : steps(w)) {
                if (step.cause() != WagonLocationCause.TRANSFER) {
                    continue;
                }
                // время передачи - заданное пользователем, иначе время прицепки
                OffsetDateTime dt = step.dt() == null ? at.time() : step.dt();
                String key = step.fromStation() + "/" + step.fromDepot() + "/" + step.fromYard() + "/"
                        + dt.toInstant();
                transfers.computeIfAbsent(key, k -> new ArrayList<>()).add(w.wagon());
                transferFrom.put(key, step);
                transferAt.put(key, dt);
            }
        }
        for (Map.Entry<String, List<Long>> e : transfers.entrySet()) {
            AttachStep from = transferFrom.get(e.getKey());
            transferService.create(new TransferService.TransferBody(from.fromStation(), from.fromDepot(),
                    from.fromYard(),
                    at.station(), null, null, false, transferAt.get(e.getKey()), null, null, body.comment(),
                    e.getValue().stream().map(id -> new TransferService.WagonItem(id, null, null)).toList(), null));
        }
        CompositionService.ChangeBody change = new CompositionService.ChangeBody(
                wagons.stream().map(AttachWagon::wagon).toList(),
                wagons.stream().map(AttachWagon::num).toList(),
                body.fact(), body.time(), body.routeStation(), body.seq(), body.comment(), body.responsibleUsrs());
        return compositionService.attach(tripRoute, change);
    }

    /**
     * Что будет мешать будущим планам вагонов, если сохранить пакетную прицепку (POST
     * /trip-routes/{id}/attach-problems): формирующие операции и прицепка применяются к данным в памяти. Можно ли
     * сохранить, проверяет сохранение.
     */
    private List<PlanProblem> problems(long tripRoute, AttachBody body) throws Exception {
        currentUserService.get();
        if (body.wagons() == null || body.wagons().isEmpty()) {
            return new ArrayList<>();
        }
        Long station = stationOf(body.routeStation());
        OffsetDateTime time = body.time() == null ? OffsetDateTime.now() : body.time();
        Map<Long, WagonProblems.Change> detaches = new HashMap<>();
        Map<Long, DbRec> transfers = new HashMap<>();
        for (AttachWagon w : body.wagons()) {
            for (AttachStep step : steps(w)) {
                // отцепка планом без времени - пользователь его ещё не задал: не применяется
                if (step.cause() == WagonLocationCause.DETACH && step.tripRoute() != null
                        && (body.fact() || step.dt() != null)) {
                    OffsetDateTime dt = step.dt() == null ? time : step.dt();
                    detaches.put(w.wagon(), new WagonProblems.Change(step.tripRoute(),
                            TripRouteWagonChangeType.DETACH, body.fact(), dt, stationOf(step.routeStation()), null));
                } else if (step.cause() == WagonLocationCause.TRANSFER && !body.fact() && station != null) {
                    DbRec t = new DbRec();
                    t.put("wagon", w.wagon());
                    t.put("dt", step.dt() == null ? time : step.dt());
                    t.put("from_station", step.fromStation());
                    t.put("from_depot", step.fromDepot());
                    t.put("from_yard", step.fromYard());
                    t.put("to_station", station);
                    t.put("to_depot", null);
                    t.put("to_yard", null);
                    transfers.put(w.wagon(), t);
                }
            }
        }
        return wagonProblems.preview(new WagonProblems.Change(tripRoute, TripRouteWagonChangeType.ATTACH,
                body.fact(), time, station, null), body.wagons().stream().map(AttachWagon::wagon).toList(),
                detaches, transfers);
    }

    /** Отцепка от другого маршрута рейса: план - не позже прицепки; факт - во время прицепки. */
    private void detach(long wagon, AttachStep step, AttachBody body, CompositionService.AttachAt at)
            throws Exception {
        // проверено check: маршрут рейса, станция и время заданы
        OffsetDateTime dt = body.fact() && step.dt() == null ? at.time() : step.dt();
        compositionService.detachBeforeAttach(step.tripRoute(), step.routeStation(), wagon, body.fact(), dt,
                body.comment());
    }

    /** Проверка вагона: блокеры, предупреждения, не задано время предварительного шага. */
    private record RuleCheck(long wagon, List<Msg> blockers, List<Msg> warnings, boolean stepsUnset) {
    }

    /**
     * Проверка пакетной прицепки перед сохранением (POST /trip-routes/{id}/attach-problems): блокеры и предупреждения
     * каждого вагона - те же правила, что у сохранения, - и конфликты планов, которые создаст прицепка.
     */
    public AttachPreview preview(long tripRoute, AttachBody body) throws Exception {
        currentUserService.get();
        AttachPreview res = new AttachPreview();
        if (body.wagons() == null || body.wagons().isEmpty()) {
            return res;
        }
        Map<Long, AttachWagon> byId = new HashMap<>();
        for (AttachWagon w : body.wagons()) {
            byId.put(w.wagon(), w);
        }
        for (RuleCheck c : check(tripRoute, body)) {
            WagonCheck dto = new WagonCheck();
            dto.setWagon(c.wagon());
            List<Msg> blockers = new ArrayList<>(c.blockers());
            // правила прошли - пробная прицепка вагона: отказ операций (отцепки, передачи, прицепки) - тоже блокер
            if (blockers.isEmpty() && !c.stepsUnset()) {
                AttachBody one = new AttachBody(body.fact(), body.time(), body.routeStation(), body.seq(),
                        body.comment(), body.responsibleUsrs(), List.of(byId.get(c.wagon())));
                Msg refusal = dryRun.refusal(() -> attach(tripRoute, one));
                if (refusal != null) {
                    blockers.add(refusal);
                }
            }
            dto.setBlockers(blockers.stream().map(Msg::json).toList());
            dto.setWarnings(c.warnings().stream().map(Msg::json).toList());
            dto.setStepsUnset(c.stepsUnset());
            res.getWagons().add(dto);
        }
        res.setProblems(problems(tripRoute, body));
        return res;
    }

    /**
     * Правила пакетной прицепки - единственное место, где они записаны: их показывает окно (preview) и по ним
     * сохранение (attach) отклоняет операции.
     * <p>
     * Блокеры - выполнить нельзя: факт в будущем; маршрут рейса прибыл (фактом); фактом на промежуточной станции -
     * маршрут рейса не отправлен к времени прицепки; вагон не в рабочем парке или выведен из эксплуатации; план раньше
     * последнего факта по вагону; фактом - вагон не на станции прицепки и не в маршруте рейса, от которого его
     * отцепляют; передача фактом; отцепка от маршрута рейса, который уже прибыл, не на его станции прибытия; время
     * шага позже прицепки или (план) раньше последнего факта; отцепка фактом без права; нужная отцепка или передача не
     * указана. Предупреждения - план после фактического прибытия или после отправления со станции отправления; у того
     * маршрута нет остановки на станции отцепки; тот поезд по расписанию на станции позже прицепки больше чем на 10
     * минут. Время по расписанию блокером не бывает: только отметки и журналы.
     */
    private List<RuleCheck> check(long tripRoute, AttachBody body) throws Exception {
        List<AttachWagon> wagons = requireWagons(body);
        boolean fact = body.fact();
        OffsetDateTime now = OffsetDateTime.now();
        List<Msg> common = new ArrayList<>();
        List<Msg> commonWarnings = new ArrayList<>();
        Long attachStation = stationOf(body.routeStation());
        OffsetDateTime time;
        try {
            CompositionService.AttachAt at = compositionService.attachAt(tripRoute, body.routeStation(), fact,
                    body.time());
            time = at.time();
            attachStation = at.station();
        } catch (ApiException e) {
            common.add(e.getMsg());
            time = body.time() == null ? now : body.time();
        }
        String station = attachStation == null ? "" : name("station", attachStation);

        // факт - не в будущем (минута - запас на часы клиента)
        if (fact && time.isAfter(now.plusMinutes(1)) && common.isEmpty()) {
            common.add(Msg.of("время операции {time} ещё не наступило: факт не может быть в будущем", "time", time));
        }
        // маршрут рейса прицепки - только по отметкам; время прохождения станции по расписанию не угадывается
        DbRec trip = db.loadRec("trip_route", tripRoute);
        if (trip != null && attachStation != null) {
            OffsetDateTime arrived = trip.get("arrived_dt") == null ? null : trip.getDateTimeTZ("arrived_dt");
            OffsetDateTime departed = trip.get("departed_dt") == null ? null : trip.getDateTimeTZ("departed_dt");
            boolean departure = attachStation == departureStation(trip.getLong("route"));
            if (arrived != null && !arrived.isAfter(time)) {
                if (fact) {
                    common.add(Msg.of("маршрут рейса прибыл в {time}: прицепить к нему позже нельзя", "time", arrived));
                } else {
                    commonWarnings.add(Msg.of("прицепка запланирована после фактического прибытия маршрута рейса в "
                            + "{time}", "time", arrived));
                }
            } else if (!fact && departed != null && departure && departed.isBefore(time)) {
                commonWarnings.add(Msg.of("прицепка запланирована на {attach}, после фактического отправления "
                        + "маршрута рейса со станции {station} в {time}", "attach", time, "station", station,
                        "time", departed));
            }
            if (fact && !departure && (departed == null || departed.isAfter(time))) {
                common.add(departed != null
                        ? Msg.of("маршрут рейса отправлен в {departed}, позже операции прицепки: в {time} поезда на "
                        + "станции {station} ещё не было", "departed", departed, "time", time, "station", station)
                        : Msg.of("маршрут рейса к {time} ещё не отправлен: поезда на станции {station} ещё не было",
                        "time", time, "station", station));
            }
        }

        List<Long> ids = wagons.stream().map(AttachWagon::wagon).toList();
        Map<Long, AttachDetach> detaches = new HashMap<>();
        if (body.routeStation() != null) {
            for (AttachDetach d : compositionService.attachDetaches(tripRoute, new CompositionService.ProblemsQuery(
                    ids, TripRouteWagonChangeType.ATTACH, fact, time, body.routeStation(), null))) {
                detaches.put(d.getWagon().getId(), d);
            }
        }
        Map<Long, WagonPlace> places = listService.placesAt(ids, time, !fact || time.isAfter(now));

        List<RuleCheck> res = new ArrayList<>();
        for (AttachWagon w : wagons) {
            List<Msg> blockers = new ArrayList<>(common);
            List<Msg> warnings = new ArrayList<>(commonWarnings);
            boolean unset = false;
            long wagonId = w.wagon();
            DbRec wagon = db.loadRec("wagon", wagonId);
            DbRec info = db.loadRec("wagon_info", Map.of("wagon", wagonId));
            OffsetDateTime last = lastFact(wagonId, info);
            WagonPlace loc = places.get(wagonId);
            AttachDetach detach = detaches.get(wagonId);
            AttachStep detachStep = steps(w).stream().filter(st -> st.cause() == WagonLocationCause.DETACH)
                    .findFirst().orElse(null);
            AttachStep transferStep = steps(w).stream().filter(st -> st.cause() == WagonLocationCause.TRANSFER)
                    .findFirst().orElse(null);

            if (wagon != null && wagon.get("dend") != null) {
                blockers.add(Msg.of("вагон выведен из эксплуатации"));
            } else if (info == null || !WORKING.contains(info.getLong("wagon_status_type"))) {
                blockers.add(Msg.of("вагон не в рабочем парке"));
            }
            if (!fact && last != null && time.isBefore(last)) {
                blockers.add(Msg.of("план не может быть раньше последнего факта по вагону: {time}", "time", last));
            }

            if (detach != null) {
                String where = name("station", detach.getStation());
                // тот маршрут рейса прибыл не позже прицепки - отцепить можно только на его станции прибытия
                if (detach.getArrivedDt() != null && !detach.getArrivedDt().isAfter(time)
                        && detach.getStation() != detach.getArrivalStation()) {
                    blockers.add(Msg.of("{trip} прибыл в {time}: на станции {station} отцепить нельзя",
                            "trip", detach.getTripRoute(), "time", detach.getArrivedDt(), "station", where));
                }
                // фактом: вагон по факту в том маршруте рейса или уже на станции прицепки
                if (fact && !inTrip(loc, detach.getTripRoute().getId()) && !atStation(loc, attachStation)) {
                    blockers.add(notAtStation(time, station));
                }
                if (detachStep == null) {
                    blockers.add(Msg.of("нужна отцепка от {trip} на станции {station}",
                            "trip", detach.getTripRoute(), "station", where));
                } else {
                    boolean mark = fact && detach.getPlan() != null;
                    OffsetDateTime dt = fact && !mark && detachStep.dt() == null ? time : detachStep.dt();
                    if (detachStep.tripRoute() == null || detachStep.routeStation() == null) {
                        blockers.add(Msg.of("укажите маршрут рейса и станцию отцепки"));
                    } else if (dt == null) {
                        unset = true;
                    } else {
                        stepTime(blockers, Msg.of("отцепка"), dt, time, fact, last);
                    }
                    // отцепка на другой станции участка: фактом нужна передача, её окно не оформляет
                    if (fact && attachStation != null && detach.getStation() != attachStation) {
                        blockers.add(Msg.of("передачу со станции {from} на станцию {station} фактом в этом окне "
                                + "оформить нельзя: в ней указывают, кто сдал и кто принял вагон — оформите отцепку, "
                                + "передачу и прицепку отдельно", "from", where, "station", station));
                    }
                }
                if (!detach.isHaveStop()) {
                    warnings.add(Msg.of("у маршрута {trip} нет остановки на станции {station}",
                            "trip", detach.getTripRoute(), "station", where));
                }
                if (!fact && detach.isLate()
                        && java.time.Duration.between(time, detach.getDt()).toMinutes() > LATE_TOLERANCE_MIN) {
                    warnings.add(Msg.of("вагон в составе {trip} по расписанию будет на станции {station} только "
                            + "{time} — позже прицепки", "trip", detach.getTripRoute(), "station", where,
                            "time", detach.getDt()));
                }
                if (fact && !detach.isFactDetachAllowed()) {
                    blockers.add(Msg.of("отцепить фактом от {trip} может планировщик вагонов, а у маршрута рейса в "
                            + "пути — ещё ЛНП того рейса и мастер депо станции маршрута", "trip", detach.getTripRoute()));
                }
                if (!fact && attachStation != null && detach.getStation() != attachStation && transferStep == null) {
                    blockers.add(Msg.of("нужна передача со станции {from} на станцию {station}",
                            "from", where, "station", station));
                }
            } else if (loc != null && (loc.getLocationType() == LocationType.DEPOT
                    || loc.getLocationType() == LocationType.YARD)) {
                String table = loc.getLocationType() == LocationType.DEPOT ? "depot" : "yard";
                String place = name(table, loc.getPlace());
                if (attachStation != null && sameSection(table, loc.getPlace(), attachStation)) {
                    if (fact) {
                        blockers.add(Msg.of("передачу из {place} на станцию {station} фактом в этом окне оформить "
                                + "нельзя: в ней указывают, кто сдал и кто принял вагон — оформите передачу и "
                                + "прицепку отдельно", "place", place, "station", station));
                    } else if (transferStep == null) {
                        blockers.add(Msg.of("нужна передача из {place} на станцию {station}",
                                "place", place, "station", station));
                    }
                } else if (fact) {
                    blockers.add(notAtStation(time, station));
                }
            } else if (fact && !atStation(loc, attachStation)) {
                blockers.add(notAtStation(time, station));
            }

            if (transferStep != null && !fact) {
                OffsetDateTime dt = transferStep.dt() == null ? time : transferStep.dt();
                stepTime(blockers, Msg.of("передача"), dt, time, false, last);
            }
            res.add(new RuleCheck(wagonId, blockers, warnings, unset));
        }
        return res;
    }

    /** Время формирующей операции: не позже прицепки; у плана - не раньше последнего факта по вагону. */
    private static void stepTime(List<Msg> blockers, Msg what, OffsetDateTime dt, OffsetDateTime time, boolean fact,
                                 OffsetDateTime last) {
        if (dt.isAfter(time)) {
            blockers.add(Msg.of("{what} в {time} — позже прицепки: предварительный шаг должен быть не позже неё",
                    "what", what, "time", dt));
        }
        if (!fact && last != null && dt.isBefore(last)) {
            blockers.add(Msg.of("{what} в {time} — раньше последнего факта по вагону: {last}",
                    "what", what, "time", dt, "last", last));
        }
    }

    private static Msg notAtStation(OffsetDateTime time, String station) {
        return Msg.of("вагон на момент операции {time} не на станции {station}: фактом прицепляется вагон, стоящий "
                + "на станции", "time", time, "station", station);
    }

    private static boolean inTrip(WagonPlace loc, long tripRoute) {
        return loc != null && loc.getLocationType() == LocationType.TRIP && loc.getTripRoute() != null
                && loc.getTripRoute().getId() == tripRoute;
    }

    private static boolean atStation(WagonPlace loc, Long station) {
        return loc != null && station != null && loc.getLocationType() == LocationType.STATION
                && loc.getPlace() == station;
    }

    /** Депо или парк отстоя - на участке станции. */
    private boolean sameSection(String table, long place, long station) throws Exception {
        DbRec p = db.loadRec(table, place);
        DbRec s = db.loadRec("station", station);
        return p != null && s != null && p.get("section") != null
                && Objects.equals(p.getLong("section"), s.getLong("section"));
    }

    /** Последний факт по вагону: прицепка, отцепка или смена расположения; нет - null. */
    private OffsetDateTime lastFact(long wagon, DbRec info) throws Exception {
        OffsetDateTime last = journal.lastWagonFact(wagon);
        if (info != null && info.get("dbeg_location") != null) {
            OffsetDateTime located = info.getDateTimeTZ("dbeg_location");
            if (last == null || located.isAfter(last)) {
                last = located;
            }
        }
        return last;
    }

    /** Название записи справочника (station, depot, yard); нет - пусто. */
    private String name(String table, long id) throws Exception {
        DbRec rec = db.loadRec(table, id);
        return rec == null ? "" : rec.getString("name");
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

    private Long stationOf(Long routeStation) throws Exception {
        if (routeStation == null) {
            return null;
        }
        DbRec rs = db.loadRec("route_station", routeStation);
        return rs == null ? null : rs.getLong("station");
    }

    /** Станция отправления маршрута: первая остановка. */
    private long departureStation(long route) throws Exception {
        return db.loadList("route_station", Map.of("route", route, "have_stop", true)).stream()
                .min(Comparator.comparingInt(r -> r.getInt("seq"))).map(r -> r.getLong("station")).orElse(0L);
    }

    private String number(long wagon) throws Exception {
        DbRec rec = db.loadRec("wagon", wagon);
        return rec == null ? String.valueOf(wagon) : rec.getString("number");
    }
}
