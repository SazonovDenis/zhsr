package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.ref.RefResolver;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.constants.LogChangeType;
import kz.zhsr.app.constants.TripRouteWagonChangeType;
import kz.zhsr.app.constants.TripRouteWagonPlanStatus;
import kz.zhsr.app.constants.TripResponsibleLayer;
import kz.zhsr.app.constants.WagonResponsibleKind;
import kz.zhsr.app.constants.WagonResponsiblePlanStatus;
import kz.zhsr.app.constants.WagonResponsibleTripPoint;
import kz.zhsr.app.dto.ref.UserRef;
import kz.zhsr.app.dto.composition.CompositionChange;
import kz.zhsr.app.dto.ref.WagonRef;
import kz.zhsr.app.dto.trip.TripCrew;
import kz.zhsr.app.dto.trip.TripResponsibles;
import kz.zhsr.app.dto.trip.TripRestorePreview;
import kz.zhsr.app.dto.trip.TripRouteCancelPlans;
import kz.zhsr.app.dto.wagon.ResponsibleCandidate;
import kz.zhsr.core.constants.CrewDuty;
import kz.zhsr.core.constants.LocationType;
import kz.zhsr.core.constants.TripRouteWagonKind;
import kz.zhsr.core.constants.TripStatus;
import org.springframework.stereotype.Service;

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

/**
 * Ответственные за вагоны маршрута рейса (Ф-РЕЙ-08) в журнале ответственных. Бригада - роль на рейсе, а за какие вагоны
 * какого маршрута рейса отвечает сотрудник, хранит только журнал. План связан с маршрутом рейса ссылкой и стадией
 * (wagon_responsible.trip_route, trip_point): план ответственных на маршрут рейса - стадия «отправление», план после
 * маршрута рейса - «прибытие»; начало плана - справочно, время стадии по плану маршрута рейса. План на маршрут рейса
 * выбирают из бригады рейса, план после маршрута рейса - из бригады и сотрудников депо станции прибытия. Отметка
 * отправления отрабатывает план на маршрут рейса, отметка прибытия - план после маршрута рейса. План правится, пока его
 * не отработали. Права проверяет вызывающий ({@link TripService}). В описании ниже «рейс» - маршрут рейса
 * (crew.getTripRoute()).
 */
@Service
public class TripResponsibleService {

    /**
     * Ответственные одного вагона.
     *
     * @param wagon вагон (wagon.id)
     * @param usrs  ответственные; пусто - ответственный не назначен (у плана после рейса - плана нет)
     */
    public record WagonUsrs(long wagon, List<Long> usrs) {
    }

    private final Db db;
    private final WagonJournal wagonJournal;
    private final RefResolver refResolver;
    private final SectionService sectionService;
    private final ActionLog actionLog;

    public TripResponsibleService(Db db, WagonJournal wagonJournal, RefResolver refResolver,
                                  SectionService sectionService, ActionLog actionLog) {
        this.actionLog = actionLog;
        this.db = db;
        this.wagonJournal = wagonJournal;
        this.refResolver = refResolver;
        this.sectionService = sectionService;
    }

    /**
     * Ответственные на рейс по сотрудникам: рейс в статусе «план» - план на рейс, «выполняется» - текущий факт,
     * «выполнен» - факт на момент прибытия.
     *
     * @param wagons вагоны, которые едут в поезде рейса
     * @return сотрудник (usr) - номера вагонов, по номеру
     */
    Map<Long, List<String>> crewWagons(long tripRoute, List<Long> wagons) throws Exception {
        Map<Long, List<String>> res = new HashMap<>();
        if (wagons.isEmpty()) {
            return res;
        }
        Map<String, Object> params = TripLayerSql.params();
        params.put("tripRoute", tripRoute);
        params.put("wagons", wagons);
        for (DbRec r : db.loadSql(TripLayerSql.crewWagons(), params)) {
            res.computeIfAbsent(r.getLong("usr"), k -> new ArrayList<>()).add(r.getString("number"));
        }
        return res;
    }

    /**
     * Ответственные за вагоны рейса.
     *
     * @param crew           рейс с вагонами и бригадой
     * @param layer          что показать: TripResponsibleLayer
     * @param readonlyReason почему пользователь не может менять; null - может
     */
    public TripResponsibles view(TripCrew crew, int layer, String readonlyReason) throws Exception {
        long status = crew.getTripRoute().getTripStatusType();
        boolean plan = isPlan(layer, status);
        TripResponsibles res = new TripResponsibles();
        res.setTripRoute(crew.getTripRoute().getId());
        res.setTrip(crew.getTripRoute().getTrip());
        res.setTripStatusType(status);
        res.setLayer(layer);
        res.setPlan(plan);
        res.setStation(station(crew, layer));

        List<TripCrew.Wagon> wagons = wagons(crew, layer);
        Map<Long, List<Long>> shown = new HashMap<>();
        Map<Long, OffsetDateTime> starts = new HashMap<>();
        long trip = crew.getTripRoute().getId();
        if (plan) {
            OffsetDateTime start = planStart(crew, layer);
            Map<Long, List<Long>> cancelled = status == TripStatus.CANCELLED
                    ? cancelledUsrs(trip, planPoint(layer)) : Map.of();
            for (TripCrew.Wagon w : wagons) {
                List<Long> usrs = status == TripStatus.CANCELLED ? cancelled.get(w.getWagon())
                        : wagonJournal.waitingPlanUsrs(w.getWagon(), trip, planPoint(layer));
                shown.put(w.getWagon(), usrs == null ? List.of() : usrs);
                if (usrs != null) {
                    starts.put(w.getWagon(), start);
                }
            }
        } else {
            shown.putAll(wagonJournal.currentUsrs(wagons.stream().map(TripCrew.Wagon::getWagon).toList()));
            starts.putAll(starts(wagons));
            if (layer == TripResponsibleLayer.ARRIVAL) {
                // у вагона с планом после рейса - план: его и отработает прибытие
                OffsetDateTime start = crew.getTripRoute().getArrival();
                for (TripCrew.Wagon w : wagons) {
                    List<Long> usrs = wagonJournal.waitingPlanUsrs(w.getWagon(), trip,
                            WagonResponsibleTripPoint.ARRIVAL);
                    if (usrs != null) {
                        shown.put(w.getWagon(), usrs);
                        starts.put(w.getWagon(), start);
                    }
                }
            }
        }
        List<TripResponsibles.Wagon> rows = new ArrayList<>();
        for (TripCrew.Wagon w : wagons) {
            TripResponsibles.Wagon row = new TripResponsibles.Wagon();
            row.setWagon(new WagonRef(w.getWagon()));
            row.setSeq(w.getSeq());
            row.setNum(w.getNum());
            row.setDbeg(starts.get(w.getWagon()));
            row.setUsrs(shown.get(w.getWagon()).stream().map(UserRef::new).toList());
            rows.add(row);
        }
        res.setWagons(rows);
        res.setReadonlyReason(readonlyReason == null ? statusReadonly(layer, status) : readonlyReason);
        res.setCandidates(candidates(crew, res.getStation()));

        refResolver.resolve(rows.stream().map(TripResponsibles.Wagon::getWagon).toList());
        refResolver.resolve(rows.stream().flatMap(r -> r.getUsrs().stream()).toList());
        refResolver.resolve(res.getCandidates());
        return res;
    }

    /** Почему слой нельзя менять в этом статусе рейса; можно - null. */
    static String statusReadonly(int layer, long status) {
        if (status == TripStatus.CANCELLED) {
            return "Рейс отменён";
        }
        if (layer == TripResponsibleLayer.AFTER && status != TripStatus.PLANNED && status != TripStatus.IN_PROGRESS) {
            return "План ответственных после рейса правится до прибытия";
        }
        return null;
    }

    /**
     * Записать изменения ответственных слоя layer: план на рейс (рейс в статусе «план») и план после рейса - планом,
     * ответственные на рейс в пути и после прибытия и слой «факт» в любом статусе - фактом временем time. Меняются только вагоны, где состав
     * отличается от показанного. Вызывается внутри транзакции.
     *
     * @param layer   TripResponsibleLayer.TRIP, AFTER или FACT
     * @param time    время факта; у плана не используется
     * @param changes ответственные вагонов; null или пусто - ничего не менять
     * @throws ApiException 400 - вагон не из рейса или сотрудника нельзя назначить; 409 - слой не меняется в этом
     *                      статусе
     */
    public void save(TripCrew crew, int layer, OffsetDateTime time, List<WagonUsrs> changes) throws Exception {
        if (layer != TripResponsibleLayer.TRIP && layer != TripResponsibleLayer.AFTER
                && layer != TripResponsibleLayer.FACT) {
            throw ApiException.badRequest("Неизвестный слой ответственных: {layer}", "layer", layer);
        }
        long status = crew.getTripRoute().getTripStatusType();
        String reason = statusReadonly(layer, status);
        if (reason != null) {
            throw ApiException.conflict(reason);
        }
        if (changes == null || changes.isEmpty()) {
            return;
        }
        Set<Long> wagons = new HashSet<>();
        wagons(crew, layer).forEach(w -> wagons.add(w.getWagon()));
        Set<Long> allowed = new HashSet<>();
        candidates(crew, station(crew, layer)).forEach(c -> allowed.add(c.getId()));
        boolean plan = isPlan(layer, status);
        long trip = crew.getTripRoute().getId();
        OffsetDateTime start = plan ? planStart(crew, layer) : null;
        Map<Long, List<Long>> current = plan ? null
                : wagonJournal.currentUsrs(changes.stream().map(WagonUsrs::wagon).toList());
        for (WagonUsrs change : changes) {
            if (!wagons.contains(change.wagon())) {
                throw ApiException.badRequest("Вагон не из поезда рейса");
            }
            List<Long> usrs = change.usrs() == null ? List.of() : change.usrs();
            List<Long> was = plan ? wagonJournal.waitingPlanUsrs(change.wagon(), trip, planPoint(layer))
                    : current.get(change.wagon());
            if (was == null) {
                was = List.of();
            }
            if (WagonJournal.sameUsrs(usrs, was)) {
                continue;
            }
            // уже назначенных можно оставить, даже если их нет среди тех, кого можно назначить
            for (Long usr : usrs) {
                if (!allowed.contains(usr) && !was.contains(usr)) {
                    throw ApiException.badRequest(layer == TripResponsibleLayer.TRIP && plan
                            ? "На рейс ответственных выбирают из бригады рейса"
                            : "Этого сотрудника нельзя назначить ответственным за вагон");
                }
            }
            if (!plan) {
                wagonJournal.assign(change.wagon(), time, usrs, trip, null);
            } else if (layer == TripResponsibleLayer.AFTER && usrs.isEmpty()) {
                // без ответственных после рейса - плана нет: после прибытия остаются ответственные рейса
                wagonJournal.cancelPlan(change.wagon(), trip, WagonResponsibleTripPoint.ARRIVAL);
            } else {
                wagonJournal.setPlan(change.wagon(), trip, planPoint(layer), start, usrs);
            }
        }
    }

    /**
     * Отработать план на рейс при отправлении: у каждого вагона, который едет в поезде, - факт временем time с
     * составом из правки в окне отметки (overrides), а если её нет - из плана; вагон без плана и без правки остаётся
     * без ответственных: в рейсе отвечает бригада. План - «отработан». Состав совпал с текущим - факт не меняется.
     * Вызывается внутри транзакции после перевода вагонов в рейс.
     *
     * @param crew      рейс после отправления
     * @param overrides правки в окне отметки; null или пусто - только план
     * @throws ApiException 400 - вагон не из рейса или сотрудника нельзя назначить
     */
    public void markDeparture(TripCrew crew, OffsetDateTime time, List<WagonUsrs> overrides) throws Exception {
        mark(crew, wagons(crew, TripResponsibleLayer.TRIP), WagonResponsibleTripPoint.DEPARTURE, null, time, overrides,
                List.of());
    }

    /**
     * Отработать план после рейса при прибытии: у каждого вагона, который доехал, - факт временем time с составом из
     * правки в окне отметки (overrides), а если её нет - из плана после рейса; вагон без плана и без правки не
     * меняется. План - «отработан». Вызывается внутри транзакции после перевода вагонов на станцию прибытия.
     *
     * @param crew рейс после прибытия
     * @throws ApiException 400 - вагон не из рейса или сотрудника нельзя назначить
     */
    public void markArrival(TripCrew crew, OffsetDateTime time, List<WagonUsrs> overrides) throws Exception {
        mark(crew, wagons(crew, TripResponsibleLayer.TRIP), WagonResponsibleTripPoint.ARRIVAL,
                crew.getTripRoute().getArrivalStation(), time, overrides, null);
    }

    /**
     * Отметка по плану стадии point рейса: факты отметки - с рейсом и стадией.
     *
     * @param station  станция, сотрудники депо которой могут быть ответственными; null - только бригада
     * @param fallback состав вагона без плана и без правки; null - вагон не меняется
     */
    private void mark(TripCrew crew, List<TripCrew.Wagon> wagons, int point, Long station,
                      OffsetDateTime time, List<WagonUsrs> overrides, List<Long> fallback) throws Exception {
        Map<Long, List<Long>> edited = new HashMap<>();
        if (overrides != null) {
            overrides.forEach(o -> edited.put(o.wagon(), o.usrs() == null ? List.of() : o.usrs()));
        }
        Set<Long> ids = new HashSet<>();
        wagons.forEach(w -> ids.add(w.getWagon()));
        if (!ids.containsAll(edited.keySet())) {
            throw ApiException.badRequest("Вагон не из поезда рейса");
        }
        Set<Long> allowed = new HashSet<>();
        candidates(crew, station).forEach(c -> allowed.add(c.getId()));
        Map<Long, List<Long>> current = wagonJournal.currentUsrs(List.copyOf(ids));
        long trip = crew.getTripRoute().getId();
        for (TripCrew.Wagon w : wagons) {
            long wagon = w.getWagon();
            List<Long> plan = wagonJournal.waitingPlanUsrs(wagon, trip, point);
            List<Long> usrs = edited.containsKey(wagon) ? edited.get(wagon) : plan != null ? plan : fallback;
            if (plan != null) {
                wagonJournal.switchPlan(wagon, trip, point, WagonResponsiblePlanStatus.WAITING,
                        WagonResponsiblePlanStatus.DONE);
            }
            if (usrs == null || WagonJournal.sameUsrs(usrs, current.get(wagon))) {
                continue;
            }
            for (Long usr : usrs) {
                if (!allowed.contains(usr) && !current.get(wagon).contains(usr)
                        && (plan == null || !plan.contains(usr))) {
                    throw ApiException.badRequest("Этого сотрудника нельзя назначить ответственным за вагон");
                }
            }
            wagonJournal.assign(wagon, time, usrs, trip, point);
        }
    }

    /**
     * Отменить отработку плана при отмене отметки стадии point рейса trip: факты, записанные отметкой, удаляются,
     * прежние снова текущие; план стадии - снова «ожидает». Вызывается внутри транзакции.
     *
     * @param marked время отметки
     */
    public void unmark(long trip, int point, List<Long> wagons, OffsetDateTime marked) throws Exception {
        for (Long wagon : wagons) {
            wagonJournal.unassignMark(wagon, trip, point, marked);
            wagonJournal.switchPlan(wagon, trip, point, WagonResponsiblePlanStatus.DONE,
                    WagonResponsiblePlanStatus.WAITING);
        }
    }

    /** Перенести время фактов ответственных, записанных отметкой стадии point рейса trip, на исправленное время. */
    public void retimeMarks(long trip, int point, List<Long> wagons, OffsetDateTime from, OffsetDateTime to)
            throws Exception {
        for (Long wagon : wagons) {
            wagonJournal.retimeMark(wagon, trip, point, from, to);
        }
    }

    /**
     * Перенести начало ожидающих планов рейса на его новые плановые отправление и прибытие (после правки рейса): начало
     * плана справочное, план ищется по рейсу и стадии. Вызывается внутри транзакции.
     */
    void retimePlans(TripCrew crew) throws Exception {
        long trip = crew.getTripRoute().getId();
        retimePlan(trip, WagonResponsibleTripPoint.DEPARTURE, crew.getTripRoute().getPlannedDt());
        retimePlan(trip, WagonResponsibleTripPoint.ARRIVAL, crew.getTripRoute().getArrival());
    }

    private void retimePlan(long trip, int point, OffsetDateTime dbeg) throws Exception {
        db.updateRec("wagon_responsible", Map.of("dbeg", dbeg), Map.of("trip_route", trip, "trip_point", point,
                "kind", WagonResponsibleKind.PLAN, "plan_status", WagonResponsiblePlanStatus.WAITING));
    }

    /** Ожидающие планы ответственных маршрута рейса - их отменит {@link #cancelPlans}; по номеру вагона и стадии. */
    List<TripRouteCancelPlans.Responsible> waitingPlans(long tripRoute) throws Exception {
        List<DbRec> plans = db.loadList("wagon_responsible", Map.of("trip_route", tripRoute,
                "kind", WagonResponsibleKind.PLAN, "plan_status", WagonResponsiblePlanStatus.WAITING));
        return planRows(plans);
    }

    /** Планы ответственных для показа, по номеру вагона, затем по стадии. */
    private List<TripRouteCancelPlans.Responsible> planRows(List<DbRec> plans) throws Exception {
        if (plans.isEmpty()) {
            return List.of();
        }
        Map<Long, List<UserRef>> usrs = new HashMap<>();
        for (DbRec r : db.loadSql(WagonSql.responsibleUsrs(),
                Map.of("records", plans.stream().map(p -> p.getLong("id")).toList()))) {
            usrs.computeIfAbsent(r.getLong("wagon_responsible"), k -> new ArrayList<>())
                    .add(new UserRef(r.getLong("usr")));
        }
        List<TripRouteCancelPlans.Responsible> res = new ArrayList<>();
        for (DbRec p : plans) {
            TripRouteCancelPlans.Responsible item = new TripRouteCancelPlans.Responsible();
            item.setId(p.getLong("id"));
            item.setWagon(new WagonRef(p.getLong("wagon")));
            item.setTripPoint(p.getInt("trip_point"));
            item.setUsrs(usrs.getOrDefault(item.getId(), List.of()));
            res.add(item);
        }
        refResolver.resolve(res);
        res.sort(Comparator.comparing((TripRouteCancelPlans.Responsible r) -> r.getWagon().getNumber())
                .thenComparing(TripRouteCancelPlans.Responsible::getTripPoint));
        return res;
    }

    /** Ответственные стадии point отменённого маршрута рейса до отмены: вагон - сотрудники; истории нет - пусто. */
    private Map<Long, List<Long>> cancelledUsrs(long tripRoute, int point) throws Exception {
        Map<Long, List<Long>> res = new HashMap<>();
        ActionLog.Author cancelled = actionLog.tripRouteCancellation(tripRoute);
        if (cancelled != null) {
            for (TripRouteCancelPlans.Responsible plan : planRows(cancelledPlans(tripRoute, cancelled.action()))) {
                if (plan.getTripPoint() == point) {
                    res.put(plan.getWagon().getId(), plan.getUsrs().stream().map(UserRef::getId).toList());
                }
            }
        }
        return res;
    }

    /** Планы ответственных маршрута рейса, отменённые тем же действием action, что и сам маршрут рейса. */
    private List<DbRec> cancelledPlans(long tripRoute, long action) throws Exception {
        List<Long> ids = actionLog.records(ActionLog.RESPONSIBLE, action, LogChangeType.CANCELLED);
        return ids.isEmpty() ? List.of() : db.loadList("wagon_responsible", Map.of("id", ids, "trip_route", tripRoute,
                "plan_status", WagonResponsiblePlanStatus.CANCELLED));
    }

    /**
     * Вернуть планы ответственных, отменённые вместе с маршрутом рейса действием action. Не возвращаются план вагона,
     * у которого не вернулся план состава, и план, ни одного ответственного которого уже нельзя назначить; из остальных
     * убираются те, кого назначить нельзя. Вызывается внутри транзакции после возврата планов состава.
     *
     * @param crew     маршрут рейса после возврата
     * @param changes  планы состава: что вернулось ({@link CompositionService#restoreRoutePlans})
     * @param required планы, которые пользователь ждёт возвращёнными: такой не вернуть - ошибка
     */
    List<TripRestorePreview.Responsible> restorePlans(TripCrew crew, long action,
                                                      List<TripRestorePreview.Change> changes, Set<Long> required)
            throws Exception {
        Set<Long> failed = new HashSet<>();
        // станции прицепок и отцепок в пути: ответственных у них выбирают и из сотрудников узла станции
        Map<String, Long> stations = new HashMap<>();
        Long departure = crew.getTripRoute().getDepartureStation();
        for (TripRestorePreview.Change c : changes) {
            CompositionChange change = c.getChange();
            if (change.getWagon() == null) {
                continue;
            }
            if (c.getBlocker() != null) {
                failed.add(change.getWagon().getId());
            }
            boolean attach = change.getChangeType() == TripRouteWagonChangeType.ATTACH;
            if (!attach || !Objects.equals(change.getStopStation(), departure)) {
                stations.put(change.getWagon().getId() + ":" + (attach ? WagonResponsibleTripPoint.DEPARTURE
                        : WagonResponsibleTripPoint.ARRIVAL), change.getStopStation());
            }
        }
        List<TripRestorePreview.Responsible> res = new ArrayList<>();
        for (TripRouteCancelPlans.Responsible plan
                : planRows(cancelledPlans(crew.getTripRoute().getId(), action))) {
            Long station = stations.getOrDefault(plan.getWagon().getId() + ":" + plan.getTripPoint(),
                    plan.getTripPoint() == WagonResponsibleTripPoint.ARRIVAL ? crew.getTripRoute().getArrivalStation()
                            : null);
            Set<Long> allowed = new HashSet<>();
            candidates(crew, station).forEach(c -> allowed.add(c.getId()));
            List<UserRef> kept = plan.getUsrs().stream().filter(u -> allowed.contains(u.getId())).toList();
            TripRestorePreview.Responsible row = new TripRestorePreview.Responsible();
            row.setPlan(plan);
            Msg blocker = failed.contains(plan.getWagon().getId())
                    ? Msg.of("план прицепки или отцепки вагона не возвращается")
                    : kept.isEmpty() && !plan.getUsrs().isEmpty()
                    ? Msg.of("этих сотрудников уже нельзя назначить ответственными") : null;
            if (blocker != null) {
                if (required.contains(plan.getId())) {
                    throw ApiException.conflict("Вагон {number}: {reason}", "number", plan.getWagon().getNumber(),
                            "reason", blocker);
                }
                row.setBlocker(blocker.json());
            } else {
                row.setDropped(plan.getUsrs().stream().filter(u -> !allowed.contains(u.getId())).toList());
                plan.setUsrs(kept);
                wagonJournal.restorePlan(plan.getId(), kept.stream().map(UserRef::getId).toList());
            }
            res.add(row);
        }
        return res;
    }

    /** Отменить ожидающие планы рейса - на рейс и после рейса - у всех вагонов. Вызывается внутри транзакции. */
    void cancelPlans(long tripRoute) throws Exception {
        Map<String, Object> waiting = Map.of("trip_route", tripRoute, "kind", WagonResponsibleKind.PLAN,
                "plan_status", WagonResponsiblePlanStatus.WAITING);
        List<DbRec> plans = db.loadList("wagon_responsible", waiting);
        db.updateRec("wagon_responsible", Map.of("plan_status", WagonResponsiblePlanStatus.CANCELLED), waiting);
        for (DbRec p : plans) {
            actionLog.add(ActionLog.RESPONSIBLE, p.getLong("id"), LogChangeType.CANCELLED);
        }
    }

    /**
     * Убрать сотрудников, которые ушли из бригады, из планов рейса: план на рейс без них - «ответственных нет», план
     * после рейса без них - отменяется. Вызывается внутри транзакции.
     */
    void dropFromPlans(TripCrew crew, Set<Long> usrs) throws Exception {
        if (usrs.isEmpty()) {
            return;
        }
        long trip = crew.getTripRoute().getId();
        for (TripCrew.Wagon w : crew.getWagons()) {
            drop(w.getWagon(), trip, WagonResponsibleTripPoint.DEPARTURE, crew.getTripRoute().getPlannedDt(), usrs,
                    false);
            drop(w.getWagon(), trip, WagonResponsibleTripPoint.ARRIVAL, crew.getTripRoute().getArrival(), usrs, true);
        }
    }

    private void drop(long wagon, long trip, int point, OffsetDateTime dbeg, Set<Long> usrs, boolean cancelEmpty)
            throws Exception {
        List<Long> plan = wagonJournal.waitingPlanUsrs(wagon, trip, point);
        if (plan == null || plan.stream().noneMatch(usrs::contains)) {
            return;
        }
        List<Long> rest = plan.stream().filter(u -> !usrs.contains(u)).toList();
        if (rest.isEmpty() && cancelEmpty) {
            wagonJournal.cancelPlan(wagon, trip, point);
        } else {
            wagonJournal.setPlan(wagon, trip, point, dbeg, rest);
        }
    }

    /**
     * Вагон больше не едет в маршруте рейса: планы маршрута рейса у вагона - на маршрут рейса и после него -
     * отменяются. Вызывается внутри транзакции.
     */
    void releasePlanned(long tripRoute, long wagon) throws Exception {
        wagonJournal.cancelPlan(wagon, tripRoute, WagonResponsibleTripPoint.DEPARTURE);
        wagonJournal.cancelPlan(wagon, tripRoute, WagonResponsibleTripPoint.ARRIVAL);
    }

    /**
     * Вагон ушёл из состава выполняющегося маршрута рейса: план после маршрута рейса у вагона отменяется - вагон не
     * доедет до станции прибытия. Вызывается внутри транзакции.
     */
    void releaseAfter(long tripRoute, long wagon) throws Exception {
        wagonJournal.cancelPlan(wagon, tripRoute, WagonResponsibleTripPoint.ARRIVAL);
    }

    /** Показан ли план: план после рейса всегда, на рейс - до отправления и у отменённого; слой «факт» - никогда. */
    private static boolean isPlan(int layer, long status) {
        return layer == TripResponsibleLayer.AFTER
                || (layer == TripResponsibleLayer.TRIP
                && (status == TripStatus.PLANNED || status == TripStatus.CANCELLED));
    }

    /** Стадия рейса плана слоя: на рейс - отправление, после рейса - прибытие. */
    private static int planPoint(int layer) {
        return layer == TripResponsibleLayer.AFTER ? WagonResponsibleTripPoint.ARRIVAL
                : WagonResponsibleTripPoint.DEPARTURE;
    }

    /** Начало плана: на рейс - плановое отправление, после рейса - плановое прибытие. */
    private static OffsetDateTime planStart(TripCrew crew, int layer) {
        return layer == TripResponsibleLayer.AFTER ? crew.getTripRoute().getArrival() : crew.getTripRoute().getPlannedDt();
    }

    /**
     * Вагоны слоя по позиции. Планы - у вагонов, которые едут в поезде. Факт: у рейса в статусе «план» - вагоны,
     * которые поедут в поезде и ещё не в другом рейсе; у выполняющегося - вагоны, которые едут в поезде; у
     * выполненного - доехавшие и не ушедшие в другой рейс.
     */
    private static List<TripCrew.Wagon> wagons(TripCrew crew, int layer) {
        long trip = crew.getTripRoute().getId();
        long status = crew.getTripRoute().getTripStatusType();
        boolean plan = isPlan(layer, status);
        return crew.getWagons().stream()
                .filter(TripCrew.Wagon::isRiding)
                // вагон, который отцепят в пути, до прибытия не доедет: на стадии "прибытие" у него выбор ответственных
                // плана отцепки (CompositionService)
                .filter(w -> layer != TripResponsibleLayer.AFTER || !detachesOnTheWay(crew, w))
                .filter(w -> plan || (status == TripStatus.IN_PROGRESS
                        ? Objects.equals(w.getLocationType(), LocationType.TRIP) && w.getTripRoute() != null && w.getTripRoute().getId() == trip
                        : !Objects.equals(w.getLocationType(), LocationType.TRIP)))
                .sorted(Comparator.comparingInt(TripCrew.Wagon::getSeq))
                .toList();
    }

    /** У вагона есть ожидающий план отцепки этого рейса на остановке в пути. */
    private static boolean detachesOnTheWay(TripCrew crew, TripCrew.Wagon wagon) {
        Long departure = crew.getTripRoute().getRouteStations().isEmpty() ? null : crew.getTripRoute().getRouteStations().get(0);
        return wagon.getChanges().stream().anyMatch(c -> c.getKind() == TripRouteWagonKind.PLAN
                && c.getPlanStatus() != null && c.getPlanStatus() == TripRouteWagonPlanStatus.WAITING
                && c.getChangeType() != null && c.getChangeType() == TripRouteWagonChangeType.DETACH
                && c.getTripRoute() != null && c.getTripRoute().getId() == crew.getTripRoute().getId()
                && !Objects.equals(c.getRouteStation(), departure));
    }

    /**
     * Станция, сотрудники депо которой могут быть ответственными: после рейса, в окне прибытия и у выполненного рейса
     * - станция прибытия; факт до отправления - станция отправления; на рейс и факт в пути - нет, только бригада.
     */
    private static Long station(TripCrew crew, int layer) {
        if (layer == TripResponsibleLayer.FACT) {
            long status = crew.getTripRoute().getTripStatusType();
            if (status == TripStatus.PLANNED) {
                return crew.getTripRoute().getDepartureStation();
            }
            return status == TripStatus.IN_PROGRESS ? null : crew.getTripRoute().getArrivalStation();
        }
        if (layer == TripResponsibleLayer.TRIP && crew.getTripRoute().getTripStatusType() != TripStatus.DONE) {
            return null;
        }
        return crew.getTripRoute().getArrivalStation();
    }

    /** Бригада рейса, затем сотрудники узла станции; по ФИО. */
    private List<ResponsibleCandidate> candidates(TripCrew crew, Long station) throws Exception {
        Map<Long, ResponsibleCandidate> res = new LinkedHashMap<>();
        for (TripCrew.Member m : crew.getCrew()) {
            ResponsibleCandidate c = res.computeIfAbsent(m.getUsr().getId(), ResponsibleCandidate::candidate);
            // у сотрудника несколько должностей: проводник остаётся проводником - правило проводников к нему применяется
            if (c.getCrewDutyType() == null || m.getCrewDutyType() == CrewDuty.CONDUCTOR) {
                c.setCrewDutyType(m.getCrewDutyType());
            }
            c.setSenior(m.isSenior());
        }
        if (station != null) {
            for (Long usr : sectionService.staff(station)) {
                res.computeIfAbsent(usr, ResponsibleCandidate::candidate).setDepotStaff(true);
            }
        }
        return new ArrayList<>(res.values());
    }

    /** Начало текущих ответственных вагонов: dbeg открытой записи факта. */
    private Map<Long, OffsetDateTime> starts(List<TripCrew.Wagon> wagons) throws Exception {
        Map<Long, OffsetDateTime> res = new HashMap<>();
        List<Long> ids = wagons.stream().map(TripCrew.Wagon::getWagon).toList();
        if (ids.isEmpty()) {
            return res;
        }
        for (DbRec info : db.loadSql(WagonSql.currentResponsibleStarts(), Map.of("wagons", ids))) {
            res.put(info.getLong("wagon"), info.getDateTimeTZ("dbeg"));
        }
        return res;
    }

}
