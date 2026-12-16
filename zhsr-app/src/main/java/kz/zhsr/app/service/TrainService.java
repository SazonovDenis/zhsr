package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kiscore.utils.UtCnv;
import kz.kis.kiscore.utils.UtDb;
import kz.kis.kisdbtools.ref.RefResolver;
import kz.kis.kisdbtools.repository.Db;
import kz.kis.kisdbtools.repository.DbRecMapper;
import kz.zhsr.app.auth.CurrentUser;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.constants.ActiveState;
import kz.zhsr.app.constants.TrainWagonChangeType;
import kz.zhsr.app.constants.TrainWagonPlanStatus;
import kz.zhsr.app.constants.WagonResponsiblePlanStatus;
import kz.zhsr.app.constants.WagonResponsibleTripPoint;
import kz.zhsr.app.dto.common.ListSort;
import kz.zhsr.app.dto.ref.TrainRef;
import kz.zhsr.app.dto.ref.TripRef;
import kz.zhsr.app.dto.ref.UserRef;
import kz.zhsr.app.dto.ref.WagonRef;
import kz.zhsr.app.dto.train.PlanProblem;
import kz.zhsr.app.dto.train.TrainCard;
import kz.zhsr.app.dto.train.TrainChange;
import kz.zhsr.app.dto.train.TrainFilter;
import kz.zhsr.app.dto.train.TrainOption;
import kz.zhsr.app.dto.train.TrainRow;
import kz.zhsr.app.dto.train.TrainRowWagon;
import kz.zhsr.app.dto.train.TrainState;
import kz.zhsr.app.dto.train.TrainTripMark;
import kz.zhsr.app.dto.train.TrainWagon;
import kz.zhsr.app.dto.train.TrainWagonChangeItem;
import kz.zhsr.app.dto.train.WagonBusy;
import kz.zhsr.app.dto.train.WagonProblem;
import kz.zhsr.app.dto.trip.TripCrew;
import kz.zhsr.app.dto.trip.TripFilter;
import kz.zhsr.app.dto.wagon.ResponsibleCandidate;
import kz.zhsr.core.constants.CrewDuty;
import kz.zhsr.core.constants.LocationType;
import kz.zhsr.core.constants.RoleType;
import kz.zhsr.core.constants.TrainWagonKind;
import kz.zhsr.core.constants.TripStatus;
import kz.zhsr.core.constants.WagonStatus;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Поезд (Ф-ПОЕ-00, Ф-ПОЕ-01, Ф-ПОЕ-02), прицепка и отцепка вагонов, порядок и нумерация вагонов: фактом и планом, вне
 * рейса и в рейсе (Ф-РЕЙ-02, Ф-АКТ-01). Состав поезда - техника «журнал и состояние»
 * (doc/db-doc/journal-state-plan-fact.md): журнал поезда (train_wagon_change) хранит события плана и
 * факта, участие вагонов train_wagon - историю состава по факту и ожидаемый состав; строит участие
 * {@link TrainJournal}. Записи двух таблиц сервис обрабатывает как один журнал ({@link TrainJournalStore}). Смена порядка
 * не меняет журналы вагона; рейс, остановка, станция, время, права, отметка, отмена и удаление - как у отцепки.
 * <p>
 * Прицепка и отцепка - одна операция над составом поезда, откуда бы её ни вызвали (состав поезда, формирование рейса,
 * прицепка в рейсе): рейс операции сервер определяет сам - по поезду и выбранной остановке маршрута. Прицепка ставит
 * вагон на позицию: вагоны с неё сдвигаются назад; отцепка сдвигает вагоны за отцепленным вперёд. Факт вносится
 * временем не раньше последнего факта поезда и вагона; удалить можно только факт со временем последнего факта поезда.
 * Поезд в рейсе в статусе «выполняется» меняется фактом только на остановке маршрута этого рейса: вагон выходит из
 * рейса на станцию остановки (или входит в рейс), вносится участок пробега; ответственных выбирает пользователь.
 * <p>
 * Права: поезд создают и меняют планировщик вагонов и администратор; прицепку и отцепку в рейсе в статусе
 * «выполняется» фактом оформляют ещё начальник поезда рейса и мастер депо станции маршрута. План рейса отмечает
 * начальник поезда рейса.
 */
@Service
public class TrainService {

    /** Формат времени в сообщениях. */
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd.MM HH:mm");

    /** Состояние вагона рабочего парка (park_type.tsv: WORKING). */
    private static final Set<Long> WORKING = Set.of(WagonStatus.IN_IDLE, WagonStatus.IN_TRIP, WagonStatus.RESERVE);

    private static final List<Long> ACTIVE = List.of(TripStatus.PLANNED, TripStatus.IN_PROGRESS);

    /**
     * Обозначение поезда.
     */
    public record TrainBody(String name) {
    }

    /**
     * Прицепка или отцепка вагонов или порядок и нумерация вагонов.
     *
     * @param wagons          id вагонов; прицепляются подряд с позиции seq; порядок и нумерация - все вагоны поезда в
     *                        новом порядке
     * @param nums            прицепка, порядок и нумерация: номера вагонов в поезде, по одному на вагон из wagons;
     *                        null (весь список или номер) - номер по порядку; у отцепки не нужны
     * @param fact            true - факт (уже совершилась), false - план
     * @param time            факт: фактическое время, null - сейчас; план: плановое время, у плана в рейсе null - время
     *                        стоянки на остановке по расписанию
     * @param station         вне рейса: станция; на остановке рейса не нужна - станция остановки
     * @param routeStation    остановка маршрута рейса поезда (route_station); рейс сервер находит сам: факт - рейс в
     *                        статусе «выполняется» (или ближайший в статусе «план» - на станции отправления), план -
     *                        рейс, у которого стоянка на этой остановке ближе всего ко времени time; null - вне рейса
     * @param seq             прицепка: позиция первого вагона, с 1; null или больше числа вагонов - в конец
     * @param comment         основания, примечания; может быть пусто
     * @param responsibleUsrs ответственные за вагоны: у факта в рейсе в статусе «выполняется» - пусто, если не назначены;
     *                        у плана в рейсе - выбранные заранее: пусто - «не назначен», null - не выбраны
     */
    public record ChangeBody(List<Long> wagons, List<Integer> nums, boolean fact, OffsetDateTime time, Long station,
                             Long routeStation, Integer seq, String comment, List<Long> responsibleUsrs) {
    }

    /**
     * Отметка исполнения плана прицепки или отцепки.
     *
     * @param time            фактическое время; null - сейчас
     * @param station         фактическая станция плана вне рейса; null - станция плана
     * @param seq             прицепка: фактическая позиция; null - позиция плана
     * @param num             прицепка: номер вагона в поезде; null - номер плана, а занят он - свободный
     * @param comment         основания, примечания факта; null - как у плана
     * @param responsibleUsrs ответственные за вагон - у отметки в рейсе в статусе «выполняется»; пусто - не назначены
     */
    public record MarkBody(OffsetDateTime time, Long station, Integer seq, Integer num, String comment,
                           List<Long> responsibleUsrs) {
    }

    /**
     * Прицепка или отцепка, для которой нужны предупреждения до сохранения.
     *
     * @param wagons       id вагонов
     * @param changeType   константы TrainWagonChangeType
     * @param time         время; null - сейчас
     * @param station      станция; null - у отцепки: станция, на которой вагон сейчас
     * @param routeStation остановка маршрута рейса; null - вне рейса
     * @param plan         исправляемый или отмечаемый план; null - новая запись
     */
    public record ProblemsQuery(List<Long> wagons, int changeType, boolean fact,
                                @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime time,
                                Long station, Long routeStation, Long plan) {
    }

    /**
     * Где совершается прицепка или отцепка.
     *
     * @param trip         рейс; null - вне рейса
     * @param inProgress   рейс в статусе «выполняется»: факт меняет журналы вагона
     * @param routeStation остановка маршрута рейса; null - вне рейса
     * @param station      станция; 0 - не задана
     * @param stopIndex    номер остановки среди остановок маршрута, с 0; вне рейса -1
     * @param stopCount    число остановок маршрута; вне рейса 0
     * @param stopTime     время стоянки на остановке по расписанию рейса; вне рейса null
     */
    private record Place(DbRec trip, boolean inProgress, Long routeStation, long station, int stopIndex, int stopCount,
                         OffsetDateTime stopTime) {
    }

    private final Db db;
    private final CurrentUserService currentUserService;
    private final TrainJournal trainJournal;
    private final WagonJournal wagonJournal;
    private final WagonRun wagonRun;
    private final ResponsibleService responsibleService;
    private final TripResponsibleService tripResponsibleService;
    private final TrainJournalStore journalStore;
    private final RefResolver refResolver;
    private final Visibility visibility;
    private final WagonProblems wagonProblems;

    public TrainService(Db db, CurrentUserService currentUserService, TrainJournal trainJournal,
                        WagonJournal wagonJournal, WagonRun wagonRun, ResponsibleService responsibleService,
                        TripResponsibleService tripResponsibleService, TrainJournalStore journalStore,
                        RefResolver refResolver, Visibility visibility, WagonProblems wagonProblems) {
        this.db = db;
        this.currentUserService = currentUserService;
        this.trainJournal = trainJournal;
        this.wagonJournal = wagonJournal;
        this.wagonRun = wagonRun;
        this.responsibleService = responsibleService;
        this.tripResponsibleService = tripResponsibleService;
        this.journalStore = journalStore;
        this.refResolver = refResolver;
        this.visibility = visibility;
        this.wagonProblems = wagonProblems;
    }

    // --- чтение

    /**
     * Список поездов (GET /trains, Ф-ПОЕ-00): по обозначению.
     */
    public List<TrainRow> list(TrainFilter filter) throws Exception {
        currentUserService.get();
        return rows(filter, TrainRow.class);
    }

    /**
     * Действующие поезда для выбора в рейсе (GET /trains/options): у каждого - рейс, в котором поезд занят в
     * промежутке [from, to); рейс filter.trip не учитывается.
     */
    public List<TrainOption> options(TrainFilter filter) throws Exception {
        currentUserService.get();
        List<TrainOption> res = rows(new TrainFilter(List.of(ActiveState.ACTIVE), filter.search(), null, null, null),
                TrainOption.class);
        if (res.isEmpty() || filter.from() == null || filter.to() == null) {
            return res;
        }
        Map<Long, List<DbRec>> trips = trips(res.stream().map(TrainRow::getId).toList(), ACTIVE);
        for (TrainOption t : res) {
            for (DbRec trip : trips.getOrDefault(t.getId(), List.of())) {
                if (filter.trip() != null && trip.getLong("id").longValue() == filter.trip()) {
                    continue;
                }
                if (trip.getDateTimeTZ("beg").isBefore(filter.to()) && trip.getDateTimeTZ("fin").isAfter(filter.from())) {
                    t.setBusyTrip(new TripRef(trip.getLong("id")));
                    break;
                }
            }
        }
        refResolver.resolve(res.stream().map(TrainOption::getBusyTrip).filter(Objects::nonNull).toList());
        return res;
    }

    /**
     * Поезд с журналом и участием вагонов (GET /trains/{id}, Ф-ПОЕ-02): записи Факта и ожидающие записи Плана журнала,
     * вся история участия обоих слоёв, вагоны с текущим расположением, рейсы.
     */
    public TrainCard card(long id) throws Exception {
        CurrentUser me = currentUserService.get();
        DbRec train = requireTrain(id);
        TrainCard card = DbRecMapper.toObject(train, TrainCard.class);
        fill(List.of(card));
        card.setChanges(changes(journal(id), me));
        List<TrainState> states = new ArrayList<>(db.loadList("train_wagon", Map.of("train", id), TrainState.class));
        states.sort(Comparator.comparingInt(TrainState::getKind).thenComparing(TrainState::getDbeg)
                .thenComparingInt(TrainState::getSeq));
        card.setStates(states);
        Set<Long> wagons = new LinkedHashSet<>();
        states.forEach(s -> wagons.add(s.getWagon()));
        for (TrainChange c : card.getChanges()) {
            if (c.getWagon() != null) {
                wagons.add(c.getWagon().getId());
            }
            c.getTrainWagonChangeItem().forEach(item -> wagons.add(item.getWagon().getId()));
        }
        card.setTrainWagons(wagons(List.copyOf(wagons), TrainWagon.class));
        card.setLastFactDt(trainJournal.lastFact(id));
        List<TrainTripMark> marks = new ArrayList<>();
        for (DbRec r : db.loadSql(TrainSql.tripMarks(), Map.of("train", id,
                "states", List.of(TripStatus.PLANNED, TripStatus.IN_PROGRESS, TripStatus.DONE)))) {
            TrainTripMark mark = DbRecMapper.toObject(r, TrainTripMark.class);
            mark.setTrip(new TripRef(r.getLong("id")));
            marks.add(mark);
        }
        card.setTripMarks(marks);
        card.setCanEdit(isPlanner(me) && train.get("dend") == null);
        // прицеплять и отцеплять: планировщик вагонов (к расформированному поезду - прицеплять, это снова открывает
        // поезд); поезд в рейсе - ещё начальник поезда рейса и мастер депо маршрута
        boolean couple = isPlanner(me);
        if (!couple && train.get("dend") == null) {
            for (DbRec trip : db.loadList("trip", Map.of("train", id, "trip_status_type", TripStatus.IN_PROGRESS))) {
                couple = isChief(trip.getLong("id"), me) || isMaster(trip, me);
            }
        }
        card.setCanCouple(couple);
        refResolver.resolve(card);
        refResolver.resolve(card.getTripMarks());
        return card;
    }

    /**
     * Вагоны поезда рейса на время рейса: до отправления - ожидаемый состав на плановое отправление (не раньше
     * последнего факта поезда) и вагоны, которые прицепят на остановках; в пути - факт с отправления и ожидаемые
     * прицепки до прибытия; после прибытия - факт рейса. Едет ли вагон (riding): до отправления - в составе на
     * отправлении, в пути - сейчас в этом рейсе, после - в составе на прибытии. По позиции: сначала едущие.
     *
     * @param changes прицепки и отцепки рейса (tripChanges): у каждого вагона - свои
     */
    List<TripCrew.Wagon> tripWagons(TripCrew.Trip trip, List<TrainChange> changes) throws Exception {
        if (trip.getTrain() == null) {
            return new ArrayList<>();
        }
        long train = trip.getTrain().getId();
        long status = trip.getTripStatusType();
        OffsetDateTime now = OffsetDateTime.now();
        List<DbRec> recs = new ArrayList<>();
        OffsetDateTime moment;
        if (status == TripStatus.IN_PROGRESS) {
            moment = now;
            recs.addAll(between(train, TrainWagonKind.FACT, trip.getDepartedDt(), now.plusNanos(1000)));
            if (trip.getArrival().isAfter(now)) {
                recs.addAll(between(train, TrainWagonKind.PLAN, now, trip.getArrival()));
            }
        } else if (status == TripStatus.DONE) {
            moment = trip.getArrivedDt();
            recs.addAll(between(train, TrainWagonKind.FACT, trip.getDepartedDt(), moment.plusNanos(1000)));
        } else {
            OffsetDateTime last = trainJournal.lastFact(train);
            moment = last != null && last.isAfter(trip.getPlannedDt()) ? last : trip.getPlannedDt();
            OffsetDateTime to = trip.getArrival().isAfter(moment) ? trip.getArrival() : moment.plusNanos(1000);
            recs.addAll(between(train, TrainWagonKind.PLAN, moment, to));
        }
        // одна строка на вагон: запись на момент moment, иначе первая в промежутке
        Map<Long, DbRec> byWagon = new LinkedHashMap<>();
        Set<Long> atMoment = new HashSet<>();
        for (DbRec r : recs) {
            long wagon = r.getLong("wagon");
            boolean covers = !r.getDateTimeTZ("dbeg").isAfter(moment)
                    && (r.get("dend") == null || r.getDateTimeTZ("dend").isAfter(moment));
            if (covers && atMoment.add(wagon)) {
                byWagon.put(wagon, r);
            } else {
                byWagon.putIfAbsent(wagon, r);
            }
        }
        Map<Long, TripCrew.Wagon> info = new HashMap<>();
        for (TripCrew.Wagon w : wagons(List.copyOf(byWagon.keySet()), TripCrew.Wagon.class)) {
            info.put(w.getWagon(), w);
        }
        List<TripCrew.Wagon> res = new ArrayList<>();
        for (Map.Entry<Long, DbRec> e : byWagon.entrySet()) {
            TripCrew.Wagon w = info.get(e.getKey());
            w.setSeq(e.getValue().getInt("seq"));
            w.setNum(e.getValue().getInt("num"));
            w.setRiding(status == TripStatus.IN_PROGRESS
                    ? Objects.equals(w.getLocationType(), LocationType.TRIP) && w.getTrip() != null
                    && w.getTrip().getId() == trip.getId()
                    : atMoment.contains(e.getKey()));
            w.setChanges(changes.stream()
                    .filter(c -> c.getWagon() != null && c.getWagon().getId() == e.getKey()).toList());
            res.add(w);
        }
        Map<Long, OffsetDateTime> starts = new HashMap<>();
        byWagon.forEach((wagon, r) -> starts.put(wagon, r.getDateTimeTZ("dbeg")));
        res.sort(Comparator.comparing((TripCrew.Wagon w) -> !w.isRiding())
                .thenComparing(w -> w.isRiding() ? OffsetDateTime.MIN : starts.get(w.getWagon()))
                .thenComparingInt(TripCrew.Wagon::getSeq));
        return res;
    }

    private List<DbRec> between(long train, int kind, OffsetDateTime from, OffsetDateTime to) throws Exception {
        return db.loadSql(TrainSql.statesBetween(), Map.of("train", train, "kind", kind, "from", from, "to", to));
    }

    /**
     * Операции с составом в рейсе: записи Факта и ожидающие записи Плана, по времени.
     */
    List<TrainChange> tripChanges(long trip) throws Exception {
        List<DbRec> recs = journalStore.list(Map.of("trip", trip, "kind", TrainWagonKind.FACT));
        recs.addAll(journalStore.list(Map.of("trip", trip, "kind", TrainWagonKind.PLAN,
                "plan_status", TrainWagonPlanStatus.WAITING)));
        recs.sort(TrainJournalStore.JOURNAL_ORDER);
        return changes(recs, currentUserService.get());
    }

    /**
     * Планы рейса со статусом status, по времени: отменённые (их можно вернуть, restorePlan) или отработанные.
     *
     * @param status статус плана - TrainWagonPlanStatus
     */
    List<TrainChange> tripPlans(long trip, int status) throws Exception {
        List<DbRec> recs = journalStore.list(Map.of("trip", trip, "kind", TrainWagonKind.PLAN, "plan_status", status));
        CurrentUser me = currentUserService.get();
        List<TrainChange> res = changes(recs, me);
        if (status == TrainWagonPlanStatus.DONE && !res.isEmpty()) {
            // отработанный план: факт, который его отработал; отменить подтверждение - удалить этот факт (undo)
            Map<Long, TrainChange> byPlan = new HashMap<>();
            for (TrainChange f : changes(journalStore.list(Map.of("plan", res.stream().map(TrainChange::getId).toList(),
                    "kind", TrainWagonKind.FACT)), me)) {
                byPlan.put(f.getPlan(), f);
            }
            for (TrainChange c : res) {
                TrainChange f = byPlan.get(c.getId());
                if (f == null) {
                    continue;
                }
                c.setFact(f.getId());
                // права на удаление факта; последний ли он у поезда - видно по lastFactDt рейса
                c.setCanUndo(f.isCanUndo());
            }
        }
        return res;
    }

    /**
     * Перенести ожидающие планы прицепок и отцепок рейса trip вслед за его расписанием (после правки планового
     * отправления рейса, TripService.update): время каждого плана сдвигается на shift - на сколько сдвинулось плановое
     * отправление; ожидаемый состав поезда перестраивается. Вызывается внутри транзакции.
     */
    void shiftTripPlans(long trip, long train, Duration shift) throws Exception {
        List<DbRec> plans = journalStore.list(Map.of("trip", trip, "kind", TrainWagonKind.PLAN,
                "plan_status", TrainWagonPlanStatus.WAITING));
        if (plans.isEmpty()) {
            return;
        }
        for (DbRec p : plans) {
            journalStore.update(Map.of("id", p.getLong("id"),
                    "dt", p.getDateTimeTZ("dt").plus(shift)));
        }
        trainJournal.rebuildPlan(train);
        evictTrainCrew(train);
    }

    /**
     * Отменить ожидающие планы прицепок и отцепок рейса trip у поезда train (после смены поезда или маршрута рейса,
     * TripService.update: планы ссылаются на рейс прежнего поезда или на остановки прежнего маршрута) - как отмена
     * плана (cancelPlan): ожидаемый состав перестраивается, вагоны отменённых прицепок освобождаются от планов
     * ответственных, поезд без вагонов и планов расформировывается. Вызывается внутри транзакции.
     */
    void cancelTripPlans(long trip, long train) throws Exception {
        List<DbRec> plans = journalStore.list(Map.of("trip", trip, "train", train,
                "kind", TrainWagonKind.PLAN, "plan_status", TrainWagonPlanStatus.WAITING));
        if (plans.isEmpty()) {
            return;
        }
        for (DbRec p : plans) {
            journalStore.update(Map.of("id", p.getLong("id"),
                    "plan_status", TrainWagonPlanStatus.CANCELLED));
        }
        trainJournal.rebuildPlan(train);
        boolean attach = false;
        for (DbRec p : plans) {
            if (TrainJournalStore.isType(p, TrainWagonChangeType.ATTACH)) {
                tripResponsibleService.releasePlanned(train, p.getLong("wagon"), null);
                attach = true;
            }
        }
        if (attach) {
            dissolveIfEmpty(train, OffsetDateTime.now());
        }
        evictTrainCrew(train);
    }

    /**
     * Ожидающие планы поезда, которые должны быть отмечены или отменены до отправления рейса: рейса на станции
     * отправления и вне рейса не позже планового отправления.
     */
    List<TrainChange> pendingBefore(long train, long trip, long departureRouteStation, OffsetDateTime departure)
            throws Exception {
        List<DbRec> recs = new ArrayList<>();
        for (DbRec c : waiting(train)) {
            Long changeTrip = c.getLong("trip");
            boolean atDeparture = changeTrip != null && changeTrip == trip
                    && c.getLong("route_station").longValue() == departureRouteStation;
            boolean before = changeTrip == null && !c.getDateTimeTZ("dt").isAfter(departure);
            if (atDeparture || before) {
                recs.add(c);
            }
        }
        return changes(recs, currentUserService.get());
    }

    /**
     * Занятость вагонов в поездах с времени from (GET /trains/busy): ожидаемый состав поездов (в нём и вагоны поезда
     * по факту), который не закончился к from; у каждого - рейс поезда в это время.
     */
    public List<WagonBusy> busy(List<Long> wagons, OffsetDateTime from) throws Exception {
        currentUserService.get();
        return busyOf(wagons, from == null ? OffsetDateTime.now() : from);
    }

    /** Занятость вагонов по факту: поезда, в которых вагоны находятся сейчас. */
    List<WagonBusy> factBusy(List<Long> wagons) throws Exception {
        return wagonProblems.factBusy(wagons).stream().map(p -> {
            WagonBusy b = new WagonBusy();
            b.setNumber(p.getWagon().getNumber());
            b.setTrain(p.getTrain());
            b.setDbeg(p.getDbeg());
            b.setDend(p.getDend());
            b.setTrip(p.getTrip());
            return b;
        }).toList();
    }

    /**
     * Что будет мешать будущим планам вагонов, если сохранить прицепку или отцепку (GET /trains/{id}/wagon-problems) -
     * предупреждения диалогов до сохранения ({@link WagonProblems#preview}). Только сведения: можно ли сохранить,
     * проверяет сохранение.
     */
    public List<PlanProblem> wagonProblems(long id, ProblemsQuery query) throws Exception {
        currentUserService.get();
        requireTrain(id);
        return wagonProblems.preview(new WagonProblems.Change(id, query.changeType(), query.fact(),
                query.time() == null ? OffsetDateTime.now() : query.time(), query.station(), query.routeStation(),
                query.plan()), query.wagons() == null ? List.of() : query.wagons());
    }

    /**
     * Предупреждения перед действием над записью журнала (GET /train-journal/{id}/wagon-problems): что будет
     * мешать планам вагона после отмены плана, возврата плана или удаления факта. У порядка и нумерации пусто.
     *
     * @param action cancel - отмена плана, restore - возврат плана, undo - удаление факта
     */
    public List<PlanProblem> journalProblems(long changeId, String action) throws Exception {
        currentUserService.get();
        DbRec change = requireChange(changeId);
        if (TrainJournalStore.isSeq(change)) {
            return new ArrayList<>();
        }
        return switch (action) {
            case "cancel" -> wagonProblems.previewCancel(change);
            case "restore" -> wagonProblems.previewRestore(change);
            case "undo" -> wagonProblems.previewUndo(change);
            default -> throw ApiException.badRequest("Неизвестное действие над записью журнала");
        };
    }

    private List<WagonBusy> busyOf(List<Long> wagons, OffsetDateTime from) throws Exception {
        if (wagons.isEmpty()) {
            return new ArrayList<>();
        }
        List<DbRec> rows = db.loadSql(TrainSql.busy(), Map.of("wagons", wagons, "from", from,
                "plan", TrainWagonKind.PLAN));
        Map<Long, List<DbRec>> trips = rows.isEmpty() ? Map.of()
                : trips(rows.stream().map(r -> r.getLong("train")).distinct().toList(),
                List.of(TripStatus.PLANNED, TripStatus.IN_PROGRESS, TripStatus.DONE));
        List<WagonBusy> res = new ArrayList<>();
        for (DbRec r : rows) {
            WagonBusy b = new WagonBusy();
            b.setNumber(r.getString("number"));
            b.setTrain(new TrainRef(r.getLong("train")));
            b.setDbeg(r.getDateTimeTZ("beg"));
            b.setDend(r.get("fin") == null ? null : r.getDateTimeTZ("fin"));
            OffsetDateTime start = b.getDbeg().isAfter(from) ? b.getDbeg() : from;
            for (DbRec trip : trips.getOrDefault(r.getLong("train"), List.of())) {
                if (trip.getDateTimeTZ("fin").isAfter(start)
                        && (b.getDend() == null || trip.getDateTimeTZ("beg").isBefore(b.getDend()))) {
                    b.setTrip(new TripRef(trip.getLong("id")));
                    break;
                }
            }
            res.add(b);
        }
        refResolver.resolve(res);
        return res;
    }

    // --- поезд

    /**
     * Удалить поезд (DELETE /trains/{id}): планировщик вагонов и администратор. В поезде есть или были вагоны, у него
     * есть рейсы - удалить не даст внешний ключ (сообщение - FkMessages).
     */
    @Transactional
    public void delete(long id) throws Exception {
        requirePlanner(currentUserService.get());
        requireTrain(id);
        try {
            db.deleteRec("train", id);
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
    }

    /**
     * Создать поезд без вагонов (POST /trains, Ф-ПОЕ-01).
     */
    @Transactional
    public TrainRow create(TrainBody body) throws Exception {
        requirePlanner(currentUserService.get());
        String name = name(body);
        long id;
        try {
            id = db.insertRec("train", Map.of("name", name, "dbeg", OffsetDateTime.now()));
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        return row(id);
    }

    /**
     * Исправить обозначение действующего поезда (PUT /trains/{id}, Ф-ПОЕ-01).
     */
    @Transactional
    public TrainRow rename(long id, TrainBody body) throws Exception {
        requirePlanner(currentUserService.get());
        requireActive(id);
        try {
            db.updateRec("train", Map.of("id", id, "name", name(body)));
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        return row(id);
    }

    // --- прицепка и отцепка

    /**
     * Прицепить вагоны к поезду фактом или планом (POST /trains/{id}/attach): подряд с позиции body.seq. Прицепка к
     * расформированному поезду снова открывает его; обозначение не должно повторять обозначение действующего поезда.
     */
    @Transactional
    public TrainCard attach(long id, ChangeBody body) throws Exception {
        CurrentUser me = currentUserService.get();
        reopen(id);
        Place place = placeFor(id, body);
        requireRight(me, place, body.fact());
        List<Long> wagons = wagons(body);
        Map<Long, Integer> chosenNums = nums(body);
        OffsetDateTime time = time(body, place);
        if (place.trip() == null && place.station() == 0) {
            throw ApiException.badRequest("Укажите станцию прицепки");
        }
        if (body.fact() && place.inProgress()) {
            responsibleService.check(body.responsibleUsrs(), place.station(), place.trip().getLong("id"));
        }
        try {
            int kind = body.fact() ? TrainWagonKind.FACT : TrainWagonKind.PLAN;
            int seq = position(id, kind, time, body.seq());
            List<Integer> nums = attachNums(composition(id, body.fact(), time), wagons, chosenNums, seq);
            for (int i = 0; i < wagons.size(); i++) {
                DbRec wagon = requireWagon(wagons.get(i));
                if (body.fact()) {
                    insertFact(id, wagon, TrainWagonChangeType.ATTACH, time, seq + i, nums.get(i), place, null,
                            body.comment(), body.responsibleUsrs(), me);
                } else {
                    requireWorking(wagon);
                    requireNotIn(id, wagon, TrainWagonKind.PLAN, time);
                    journalStore.insert(changeValues(id, TrainWagonKind.PLAN, time, place, null, me, body.comment()),
                            wagon.getLong("id"), TrainWagonChangeType.ATTACH, seq + i, nums.get(i), Map.of());
                    setPlanResponsibles(id, wagon.getLong("id"), TrainWagonChangeType.ATTACH, place, time,
                            body.responsibleUsrs());
                }
            }
            if (body.fact()) {
                trainJournal.applyFact(id, time);
            }
            trainJournal.rebuildPlan(id);
            if (!body.fact()) {
                for (long wagonId : wagons) {
                    requireConsistent(id, requireWagon(wagonId), TrainWagonChangeType.ATTACH, time);
                }
            }
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        evictTrainCrew(id);
        return card(id);
    }

    /**
     * Отцепить вагоны от поезда фактом или планом (POST /trains/{id}/detach).
     */
    @Transactional
    public TrainCard detach(long id, ChangeBody body) throws Exception {
        CurrentUser me = currentUserService.get();
        requireActive(id);
        Place place = placeFor(id, body);
        requireRight(me, place, body.fact());
        List<Long> wagons = wagons(body);
        OffsetDateTime time = time(body, place);
        if (body.fact() && place.inProgress()) {
            responsibleService.check(body.responsibleUsrs(), place.station(), place.trip().getLong("id"));
        }
        try {
            for (long wagonId : wagons) {
                DbRec wagon = requireWagon(wagonId);
                String number = wagon.getString("number");
                if (body.fact()) {
                    Place p = place.trip() == null ? stationOf(wagon, time) : place;
                    insertFact(id, wagon, TrainWagonChangeType.DETACH, time, null, null, p, null, body.comment(),
                            body.responsibleUsrs(), me);
                } else {
                    if (trainJournal.at(id, TrainWagonKind.PLAN, time).stream()
                            .noneMatch(r -> r.getLong("wagon").longValue() == wagonId)) {
                        throw ApiException.conflict("На момент " + format(time) + " вагона " + number
                                + " в поезде по плану уже нет");
                    }
                    if (waitingOf(id, wagonId, TrainWagonChangeType.DETACH) != null) {
                        throw ApiException.conflict("У вагона " + number + " уже запланирована отцепка");
                    }
                    Place p = place.trip() == null && place.station() == 0 ? currentStationOf(wagon, time) : place;
                    journalStore.insert(changeValues(id, TrainWagonKind.PLAN, time, p, null, me, body.comment()),
                            wagonId, TrainWagonChangeType.DETACH, null, null, Map.of());
                    tripResponsibleService.releasePlanned(id, wagonId, time);
                    setPlanResponsibles(id, wagonId, TrainWagonChangeType.DETACH, p, time, body.responsibleUsrs());
                }
            }
            if (body.fact()) {
                trainJournal.applyFact(id, time);
            }
            trainJournal.rebuildPlan(id);
            if (body.fact()) {
                dissolveIfEmpty(id, time);
            } else {
                for (long wagonId : wagons) {
                    requireConsistent(id, requireWagon(wagonId), TrainWagonChangeType.DETACH, time);
                }
            }
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        evictTrainCrew(id);
        return card(id);
    }

    /**
     * Задать порядок и нумерацию вагонов поезда фактом или планом (POST /trains/{id}/seq): body.wagons - все вагоны
     * поезда в новом порядке, body.nums - их номера: факт - вагоны текущего состава, план - ожидаемого состава на
     * плановое время.
     */
    @Transactional
    public TrainCard seq(long id, ChangeBody body) throws Exception {
        CurrentUser me = currentUserService.get();
        requireActive(id);
        Place place = placeFor(id, body);
        requireRight(me, place, body.fact());
        List<TrainJournalStore.Item> items = seqItems(body);
        OffsetDateTime time = time(body, place);
        try {
            if (body.fact()) {
                requireTrainFactTime(id, time);
            }
            List<TrainJournalStore.Item> composition = composition(id, body.fact(), time);
            requireNewSeqNum(composition, items);
            Place where = place.trip() == null && place.station() == 0
                    ? currentStationOf(requireWagon(composition.get(0).wagon()), time) : place;
            if (body.fact()) {
                insertSeqFact(id, items, time, where, null, body.comment(), me);
                trainJournal.applyFact(id, time);
            } else {
                journalStore.insertSeq(changeValues(id, TrainWagonKind.PLAN, time, where, null, me, body.comment()),
                        items);
            }
            trainJournal.rebuildPlan(id);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        evictTrainCrew(id);
        return card(id);
    }

    /**
     * Отметить исполнение плана прицепки или отцепки (POST /train-journal/{id}/done): факт по плану, план -
     * «отработан». Время, станцию плана вне рейса и позицию прицепки можно исправить.
     */
    @Transactional
    public TrainCard mark(long changeId, MarkBody body) throws Exception {
        CurrentUser me = currentUserService.get();
        DbRec plan = requireChange(changeId);
        if (plan.getInt("kind") != TrainWagonKind.PLAN
                || plan.getInt("plan_status") != TrainWagonPlanStatus.WAITING) {
            throw ApiException.conflict("Отмечается только ожидающий план прицепки или отцепки");
        }
        long train = plan.getLong("train");
        requireActive(train);
        Place place = place(train, plan.getLong("trip"), plan.getLong("route_station"),
                plan.getLong("station"));
        boolean reorder = TrainJournalStore.isSeq(plan);
        if (!canMark(me, place) && !isChiefBefore(me, plan)) {
            String what = reorder ? "Порядок и нумерацию вагонов" : "Прицепку и отцепку";
            throw ApiException.forbidden(place.trip() == null
                    ? what + " вне рейса отмечает планировщик вагонов или начальник поезда рейса, отправлению "
                            + "которого план мешает"
                    : what + " рейса отмечает начальник поезда рейса");
        }
        if (place.trip() != null && !place.inProgress() && place.stopIndex() != 0) {
            throw ApiException.conflict("Изменение состава на остановке в пути отмечается после отправления рейса");
        }
        OffsetDateTime time = place.inProgress() ? ActTime.check(body.time()) : notFuture(body.time());
        if (place.trip() == null && body.station() != null) {
            place = place(train, null, null, body.station());
        }
        if (reorder) {
            return markOrder(plan, place, time, body.comment(), me);
        }
        if (place.trip() != null) {
            responsibleService.check(body.responsibleUsrs(), place.station(), place.trip().getLong("id"));
        }
        DbRec wagon = db.loadRec("wagon", plan.getLong("wagon"));
        boolean attach = plan.getInt("change_type") == TrainWagonChangeType.ATTACH;
        try {
            Integer seq = attach ? (body.seq() != null ? body.seq() : Integer.valueOf(plan.getInt("seq"))) : null;
            Integer num = attach ? markNum(composition(train, true, time), body.num(), plan.getInt("num"), seq) : null;
            insertFact(train, wagon, plan.getInt("change_type"), time, seq, num, place, changeId,
                    body.comment() != null ? body.comment() : plan.getString("comment"), body.responsibleUsrs(), me);
            journalStore.update(Map.of("id", changeId, "plan_status", TrainWagonPlanStatus.DONE));
            trainJournal.applyFact(train, time);
            trainJournal.rebuildPlan(train);
            if (!attach) {
                dissolveIfEmpty(train, time);
            }
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        evictTrainCrew(train);
        return card(train);
    }

    /**
     * Исправить запись журнала (PUT /train-journal/{id}). Ожидающий план - целиком: плановое время, место (станция или
     * остановка рейса), позиция прицепки, основания; проверки - как у нового плана на новое время. Факт - только
     * основания и примечания: время и место факта меняют журналы вагона, ошибочный факт удаляется и вносится заново.
     * Права: план - как у отмены плана (и на новое место - как у нового плана), факт - как у удаления факта.
     *
     * @param body у плана - время, станция или остановка, позиция, номер прицепки (nums - один номер) и основания
     *             (wagons и fact не используются; у порядка и нумерации wagons и nums - как при создании); у факта -
     *             только comment
     */
    @Transactional
    public TrainCard edit(long changeId, ChangeBody body) throws Exception {
        CurrentUser me = currentUserService.get();
        DbRec change = requireChange(changeId);
        long train = change.getLong("train");
        Map<Long, DbRec> tripsById = new HashMap<>();
        Long tripId = change.getLong("trip");
        Place old = tripId == null ? new Place(null, false, null, change.getLong("station"), -1, 0, null)
                : placeOf(tripId, change.getLong("route_station"), tripsById);
        String comment = body.comment() == null || body.comment().isBlank() ? null : body.comment().trim();
        if (change.getInt("kind") == TrainWagonKind.FACT) {
            if (!canUndo(me, old)) {
                throw ApiException.forbidden("Основания факта исправляет тот, кто может удалить факт");
            }
            Map<String, Object> values = new HashMap<>();
            values.put("id", changeId);
            values.put("comment", comment);
            try {
                journalStore.update(values);
            } catch (Exception e) {
                throw DbErrors.translate(e);
            }
            return card(train);
        }
        if (change.getInt("plan_status") != TrainWagonPlanStatus.WAITING) {
            throw ApiException.conflict("Исправляется только ожидающий план прицепки или отцепки");
        }
        if (!canCancelPlan(me, old)) {
            throw ApiException.forbidden("План исправляет планировщик вагонов или начальник поезда рейса");
        }
        ChangeBody plan = new ChangeBody(List.of(), null, false, body.time(), body.station(), body.routeStation(),
                body.seq(), comment, List.of());
        Place place = placeFor(train, plan);
        requireRight(me, place, false);
        OffsetDateTime time = time(plan, place);
        if (TrainJournalStore.isSeq(change)) {
            return editSeq(changeId, train, seqItems(body), place, time, comment);
        }
        DbRec wagon = db.loadRec("wagon", change.getLong("wagon"));
        long wagonId = wagon.getLong("id");
        boolean attach = change.getInt("change_type") == TrainWagonChangeType.ATTACH;
        try {
            // выбор ответственных прежнего места снимается; новый записывается после изменения плана
            switchPlanResponsibles(change, old, WagonResponsiblePlanStatus.WAITING,
                    WagonResponsiblePlanStatus.CANCELLED);
            // проверки - по ожидаемому составу без исправляемого плана: он на время проверок отменён
            journalStore.update(Map.of("id", changeId, "plan_status", TrainWagonPlanStatus.CANCELLED));
            trainJournal.rebuildPlan(train);
            Integer seq = null;
            Place where = place;
            if (attach) {
                if (place.trip() == null && place.station() == 0) {
                    throw ApiException.badRequest("Укажите станцию прицепки");
                }
                requireWorking(wagon);
                requireNotIn(train, wagon, TrainWagonKind.PLAN, time);
                seq = position(train, TrainWagonKind.PLAN, time, body.seq());
            } else {
                if (trainJournal.at(train, TrainWagonKind.PLAN, time).stream()
                        .noneMatch(r -> r.getLong("wagon").longValue() == wagonId)) {
                    throw ApiException.conflict("На момент " + format(time) + " вагона " + wagon.getString("number")
                            + " в поезде по плану уже нет");
                }
                if (place.trip() == null && place.station() == 0) {
                    where = currentStationOf(wagon, time);
                }
            }
            Map<String, Object> values = new HashMap<>();
            values.put("id", changeId);
            values.put("plan_status", TrainWagonPlanStatus.WAITING);
            values.put("dt", time);
            values.put("station", where.station());
            values.put("trip", where.trip() == null ? null : where.trip().getLong("id"));
            values.put("route_station", where.routeStation());
            values.put("comment", comment);
            if (attach) {
                Integer chosen = body.nums() == null || body.nums().isEmpty() ? null : body.nums().get(0);
                journalStore.updateAttach(changeId, seq,
                        attachNums(composition(train, false, time), List.of(wagonId),
                                Collections.singletonMap(wagonId, chosen), seq).get(0));
            }
            journalStore.update(values);
            if (!attach) {
                tripResponsibleService.releasePlanned(train, wagonId, time);
            }
            setPlanResponsibles(train, wagonId, change.getInt("change_type"), where, time, body.responsibleUsrs());
            trainJournal.rebuildPlan(train);
            requireConsistent(train, wagon, change.getInt("change_type"), time);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        evictTrainCrew(train);
        return card(train);
    }

    /**
     * Отменить план прицепки или отцепки (POST /train-journal/{id}/cancel): статус «отменён», ожидаемый состав
     * перестраивается.
     */
    @Transactional
    public TrainCard cancelPlan(long changeId) throws Exception {
        CurrentUser me = currentUserService.get();
        DbRec plan = requireChange(changeId);
        if (plan.getInt("kind") != TrainWagonKind.PLAN
                || plan.getInt("plan_status") != TrainWagonPlanStatus.WAITING) {
            throw ApiException.conflict("Отменяется только ожидающий план прицепки или отцепки");
        }
        long train = plan.getLong("train");
        Place place = place(train, plan.getLong("trip"), plan.getLong("route_station"),
                plan.getLong("station"));
        if (!canCancelPlan(me, place) && !isChiefBefore(me, plan)) {
            throw ApiException.forbidden("План отменяет планировщик вагонов или начальник поезда рейса");
        }
        try {
            switchPlanResponsibles(plan, place, WagonResponsiblePlanStatus.WAITING,
                    WagonResponsiblePlanStatus.CANCELLED);
            journalStore.update(Map.of("id", changeId, "plan_status", TrainWagonPlanStatus.CANCELLED));
            trainJournal.rebuildPlan(train);
            if (TrainJournalStore.isType(plan, TrainWagonChangeType.ATTACH)) {
                tripResponsibleService.releasePlanned(train, plan.getLong("wagon"), null);
                dissolveIfEmpty(train, OffsetDateTime.now());
            }
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        evictTrainCrew(train);
        return card(train);
    }

    /**
     * Вернуть отменённый план прицепки или отцепки (POST /train-journal/{id}/restore): статус снова «ожидает», ожидаемый
     * состав перестраивается. Проверки - как у нового плана на его время: прицепка - вагон рабочего парка, не в поезде и
     * свободен (расформированный поезд снова открывается); отцепка - вагон в ожидаемом составе, другой отцепки у вагона
     * не запланировано. План с прошедшим плановым временем не возвращается: он стал бы ожидающим задним числом (раньше
     * уже отправленных рейсов) - нужен новый план. Права - как у отмены плана.
     */
    @Transactional
    public TrainCard restorePlan(long changeId) throws Exception {
        CurrentUser me = currentUserService.get();
        DbRec plan = requireChange(changeId);
        if (plan.getInt("kind") != TrainWagonKind.PLAN
                || plan.getInt("plan_status") != TrainWagonPlanStatus.CANCELLED) {
            throw ApiException.conflict("Возвращается только отменённый план прицепки или отцепки");
        }
        long train = plan.getLong("train");
        Place place = place(train, plan.getLong("trip"), plan.getLong("route_station"),
                plan.getLong("station"));
        if (!canCancelPlan(me, place)) {
            throw ApiException.forbidden("План возвращает планировщик вагонов или начальник поезда рейса");
        }
        if (!plan.getDateTimeTZ("dt").isAfter(OffsetDateTime.now())) {
            throw ApiException.conflict("Плановое время прошло: внесите новый план");
        }
        boolean reorder = TrainJournalStore.isSeq(plan);
        DbRec wagon = reorder ? null : db.loadRec("wagon", plan.getLong("wagon"));
        long wagonId = reorder ? 0 : wagon.getLong("id");
        // план раньше последнего факта действует с последнего факта
        OffsetDateTime last = trainJournal.lastFact(train);
        OffsetDateTime time = plan.getDateTimeTZ("dt");
        if (last != null && time.isBefore(last)) {
            time = last;
        }
        try {
            if (reorder) {
                requireActive(train);
            } else if (plan.getInt("change_type") == TrainWagonChangeType.ATTACH) {
                reopen(train);
                requireWorking(wagon);
                requireNotIn(train, wagon, TrainWagonKind.PLAN, time);
            } else {
                requireActive(train);
                if (trainJournal.at(train, TrainWagonKind.PLAN, time).stream()
                        .noneMatch(r -> r.getLong("wagon").longValue() == wagonId)) {
                    throw ApiException.conflict("На момент " + format(time) + " вагона " + wagon.getString("number")
                            + " в поезде по плану уже нет");
                }
                if (waitingOf(train, wagonId, TrainWagonChangeType.DETACH) != null) {
                    throw ApiException.conflict("У вагона " + wagon.getString("number")
                            + " уже запланирована отцепка");
                }
            }
            journalStore.update(Map.of("id", changeId, "plan_status", TrainWagonPlanStatus.WAITING));
            trainJournal.rebuildPlan(train);
            if (!reorder) {
                requireConsistent(train, wagon, plan.getInt("change_type"), time);
            }
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        evictTrainCrew(train);
        return card(train);
    }

    /**
     * Удалить ошибочный факт прицепки или отцепки без истории (DELETE /train-journal/{id}): факт, после которого вагон
     * больше не прицепляли и не отцепляли (ни в каком поезде); прицепки и отцепки других вагонов не мешают. Записи
     * журналов вагона, которые открыл факт, удаляются, прежние снова текущие (они должны быть ещё текущими); участие
     * поезда с этого времени строится заново по оставшимся фактам; отработанный фактом план - снова «ожидает».
     */
    @Transactional
    public TrainCard undo(long changeId) throws Exception {
        CurrentUser me = currentUserService.get();
        DbRec change = requireChange(changeId);
        if (change.getInt("kind") != TrainWagonKind.FACT) {
            throw ApiException.conflict("Удаляется только факт прицепки или отцепки");
        }
        long train = change.getLong("train");
        Long trip = change.getLong("trip");
        Place place = place(train, trip, change.getLong("route_station"), change.getLong("station"));
        if (!canUndo(me, place)) {
            throw ApiException.forbidden(trip == null
                    ? "Прицепку и отцепку вне рейса отменяет планировщик вагонов"
                    : "Прицепку и отцепку рейса отменяет начальник поезда рейса");
        }
        if (TrainJournalStore.isSeq(change)) {
            return undoOrder(change);
        }
        undoWagonFact(change);
        return card(train);
    }

    /**
     * Отменить факт прицепки или отцепки вагона: проверки порядка фактов, журналы вагона, участие поезда. Права не
     * проверяет - их проверяет вызывающий.
     */
    private void undoWagonFact(DbRec change) throws Exception {
        long changeId = change.getLong("id");
        long train = change.getLong("train");
        Long trip = change.getLong("trip");
        long wagon = change.getLong("wagon");
        OffsetDateTime dt = change.getDateTimeTZ("dt");
        // более поздние факты этого же вагона - в этом поезде или в другом (там вагон оказался бы в двух поездах сразу)
        for (DbRec r : journalStore.wagonChanges(Map.of("wagon", wagon, "kind", TrainWagonKind.FACT))) {
            OffsetDateTime rdt = r.getDateTimeTZ("dt");
            boolean after = rdt.isAfter(dt) || (rdt.isEqual(dt) && r.getLong("id") > changeId);
            if (r.getLong("train").longValue() != train && !rdt.isBefore(dt)) {
                throw ApiException.conflict("После этого вагон прицепляли или отцепляли в другом поезде - сначала "
                        + "отмените это");
            }
            if (r.getLong("train").longValue() == train && after) {
                throw ApiException.conflict("После этого вагон " + db.loadRec("wagon", wagon).getString("number")
                        + " прицепляли или отцепляли - сначала отмените это");
            }
        }
        WagonJournal.Opened opened = opened(change);
        boolean attach = change.getInt("change_type") == TrainWagonChangeType.ATTACH;
        try {
            if (opened == null) {
                requireNoTripSince(train, dt);
            }
            if (!attach && trip != null && opened != null) {
                Long attachChange = trainJournal.attachOf(train, wagon, dt);
                if (attachChange != null) {
                    wagonRun.removeSegment(trip, attachChange);
                }
            }
            if (attach) {
                tripResponsibleService.releasePlanned(train, wagon, null);
                if (trip != null && opened != null) {
                    tripResponsibleService.releaseAfter(trip, wagon);
                }
            }
            // запись журнала ссылается на записи журналов вагона: сначала она, затем они
            journalStore.delete(changeId);
            if (opened != null) {
                wagonJournal.undo(opened);
            } else if (change.get("wagon_responsible") != null || change.get("closed_wagon_responsible") != null) {
                // отцепка на станции отправления меняла только ответственных
                wagonJournal.unassign(wagon, new WagonJournal.Responsibles(change.getLong("wagon_responsible"),
                        change.getLong("closed_wagon_responsible")));
            }
            Long plan = change.getLong("plan");
            if (plan != null) {
                journalStore.update(Map.of("id", plan, "plan_status", TrainWagonPlanStatus.WAITING));
                switchPlanResponsibles(plan, WagonResponsiblePlanStatus.DONE, WagonResponsiblePlanStatus.WAITING);
            }
            trainJournal.applyFact(train, dt);
            trainJournal.rebuildPlan(train);
            Map<String, Object> reopen = new HashMap<>();
            reopen.put("id", train);
            reopen.put("dend", null);
            db.updateRec("train", reopen);
            dissolveIfEmpty(train, OffsetDateTime.now());
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        evictTrainCrew(train);
    }

    /**
     * Вагон принятой передачи в депо уходит из поезда: если вагон в составе поезда по факту, записывается факт отцепки
     * временем передачи на станции, где вагон стоял. Прав не проверяет: отцепку делает сама передача. Вызывается до
     * смены расположения вагона. Вагон не на станции (в депо, парке отстоя) отцепляет только планировщик вагонов.
     */
    @Transactional
    public void detachOnTransfer(long wagonId, OffsetDateTime time) throws Exception {
        DbRec state = openState(wagonId);
        if (state == null) {
            return;
        }
        long train = state.getLong("train");
        DbRec wagon = requireWagon(wagonId);
        Long station = stationAt(wagonId, time);
        if (station == null) {
            return;
        }
        Place place = new Place(null, false, null, station, -1, 0, null);
        try {
            insertFact(train, wagon, TrainWagonChangeType.DETACH, time, null, null, place, null, "Передача в депо",
                    null, currentUserService.get());
            trainJournal.applyFact(train, time);
            trainJournal.rebuildPlan(train);
            dissolveIfEmpty(train, time);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        evictTrainCrew(train);
    }

    /** Открытая запись Факта участия вагона в любом поезде; нет - null. */
    private DbRec openState(long wagon) throws Exception {
        Map<String, Object> params = new HashMap<>();
        params.put("wagon", wagon);
        params.put("kind", TrainWagonKind.FACT);
        params.put("dend", null);
        return db.loadRec("train_wagon", params);
    }

    /**
     * Отменить отцепку, которую записала передача в депо (см. {@link #detachOnTransfer}): факт отцепки вагона временем
     * передачи. Такой отцепки нет - ничего не делает. Прав не проверяет.
     */
    @Transactional
    public void undoDetachOnTransfer(long wagonId, OffsetDateTime time) throws Exception {
        for (DbRec r : journalStore.wagonChanges(Map.of("wagon", wagonId, "kind", TrainWagonKind.FACT,
                "change_type", TrainWagonChangeType.DETACH))) {
            if (r.getDateTimeTZ("dt").isEqual(time) && r.getLong("trip") == null) {
                undoWagonFact(r);
                return;
            }
        }
    }

    // --- внутреннее: порядок и нумерация

    /**
     * Отметить исполнение плана порядка и нумерации: порядок и номера плана - по текущему составу поезда
     * ({@link TrainJournal#applied}).
     */
    private TrainCard markOrder(DbRec plan, Place place, OffsetDateTime time, String comment, CurrentUser me)
            throws Exception {
        long train = plan.getLong("train");
        try {
            requireTrainFactTime(train, time);
            List<TrainJournalStore.Item> composition = composition(train, true, time);
            if (composition.isEmpty()) {
                throw ApiException.conflict("В поезде нет вагонов");
            }
            insertSeqFact(train, TrainJournal.applied(composition, TrainJournalStore.items(plan)), time, place,
                    plan.getLong("id"), comment != null ? comment : plan.getString("comment"), me);
            trainJournal.applyFact(train, time);
            trainJournal.rebuildPlan(train);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        evictTrainCrew(train);
        return card(train);
    }

    /** Исправить ожидающий план порядка и нумерации: порядок, номера, время, место и основания. */
    private TrainCard editSeq(long id, long train, List<TrainJournalStore.Item> items, Place place,
                              OffsetDateTime time, String comment) throws Exception {
        try {
            // проверки - по ожидаемому составу без исправляемого плана: он на время проверок отменён
            journalStore.update(Map.of("id", id, "plan_status", TrainWagonPlanStatus.CANCELLED));
            trainJournal.rebuildPlan(train);
            List<TrainJournalStore.Item> composition = composition(train, false, time);
            requireNewSeqNum(composition, items);
            Place where = place.trip() == null && place.station() == 0
                    ? currentStationOf(requireWagon(composition.get(0).wagon()), time) : place;
            Map<String, Object> values = new HashMap<>();
            values.put("id", id);
            values.put("plan_status", TrainWagonPlanStatus.WAITING);
            values.put("dt", time);
            values.put("station", where.station());
            values.put("trip", where.trip() == null ? null : where.trip().getLong("id"));
            values.put("route_station", where.routeStation());
            values.put("comment", comment);
            journalStore.update(values);
            journalStore.setItems(id, items);
            trainJournal.rebuildPlan(train);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        evictTrainCrew(train);
        return card(train);
    }

    /**
     * Удалить ошибочный факт порядка и нумерации: участие поезда с этого времени строится заново по оставшимся фактам,
     * отработанный фактом план - снова «ожидает». Права проверяет вызывающий. Факт вне рейса или до отправления не
     * удаляется, если поезд после него уходил в рейс.
     */
    private TrainCard undoOrder(DbRec change) throws Exception {
        long id = change.getLong("id");
        long train = change.getLong("train");
        OffsetDateTime dt = change.getDateTimeTZ("dt");
        try {
            requireNoTripSince(train, dt);
            journalStore.delete(id);
            Long plan = change.getLong("plan");
            if (plan != null) {
                journalStore.update(Map.of("id", plan, "plan_status", TrainWagonPlanStatus.WAITING));
            }
            trainJournal.applyFact(train, dt);
            trainJournal.rebuildPlan(train);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        evictTrainCrew(train);
        return card(train);
    }

    /**
     * Внести запись Факта порядка и нумерации. Участие поезда применяет вызывающий ({@link TrainJournal#applyFact}).
     *
     * @param plan отработанный план; null - факт без плана: тогда факт отрабатывает первый по времени ожидающий план
     *             порядка и нумерации того же рейса или с временем не позже факта, если он есть
     */
    private void insertSeqFact(long train, List<TrainJournalStore.Item> items, OffsetDateTime time, Place place,
                               Long plan, String comment, CurrentUser me) throws Exception {
        if (plan == null) {
            for (DbRec w : waiting(train).stream().filter(TrainJournalStore::isSeq).toList()) {
                Long planTrip = w.getLong("trip");
                boolean sameTrip = planTrip != null && place.trip() != null
                        && planTrip.longValue() == place.trip().getLong("id");
                if (sameTrip || !w.getDateTimeTZ("dt").isAfter(time)) {
                    plan = w.getLong("id");
                    break;
                }
            }
        }
        if (plan != null) {
            journalStore.update(Map.of("id", plan, "plan_status", TrainWagonPlanStatus.DONE));
        }
        journalStore.insertSeq(changeValues(train, TrainWagonKind.FACT, time, place, plan, me, comment), items);
    }

    /** Состав поезда по позициям с номерами: факт - текущий, план - ожидаемый на время time. */
    private List<TrainJournalStore.Item> composition(long train, boolean fact, OffsetDateTime time) throws Exception {
        List<DbRec> states = fact
                ? db.loadSql(TrainSql.openStates(), Map.of("train", train, "kind", TrainWagonKind.FACT))
                : trainJournal.at(train, TrainWagonKind.PLAN, time);
        return states.stream()
                .map(r -> new TrainJournalStore.Item(r.getLong("wagon"), r.getInt("seq"), r.getInt("num")))
                .toList();
    }

    /** Те же вагоны, что в составе, и другой порядок или другие номера. */
    private static void requireNewSeqNum(List<TrainJournalStore.Item> composition,
                                         List<TrainJournalStore.Item> items) {
        if (composition.size() != items.size()
                || !composition.stream().map(TrainJournalStore.Item::wagon).collect(Collectors.toSet())
                .equals(items.stream().map(TrainJournalStore.Item::wagon).collect(Collectors.toSet()))) {
            throw ApiException.conflict("Состав поезда на это время другой: откройте окно заново");
        }
        boolean same = true;
        for (int i = 0; i < items.size(); i++) {
            same &= composition.get(i).wagon() == items.get(i).wagon()
                    && composition.get(i).num() == items.get(i).num();
        }
        if (same) {
            throw ApiException.badRequest("Порядок и номера вагонов не изменены");
        }
    }

    // --- внутреннее: номера

    /** Номера из запроса по вагонам; вагон без номера в map не входит. */
    private static Map<Long, Integer> nums(ChangeBody body) {
        Map<Long, Integer> res = new HashMap<>();
        if (body.nums() == null) {
            return res;
        }
        if (body.nums().size() != body.wagons().size()) {
            throw ApiException.badRequest("Номера не соответствуют вагонам");
        }
        for (int i = 0; i < body.nums().size(); i++) {
            Integer num = body.nums().get(i);
            if (num == null) {
                continue;
            }
            if (num < 1) {
                throw ApiException.badRequest("Номер вагона в поезде - с 1");
            }
            res.put(body.wagons().get(i), num);
        }
        return res;
    }

    private static ApiException numBusy(int num) {
        return ApiException.conflict("Номер " + num + " в поезде уже занят: укажите другой");
    }

    /**
     * Номера прицепляемых вагонов: заданные не повторяются между собой и с номерами состава; вагон без номера получает
     * номер по порядку ({@link TrainJournal#freeNum}) своей позиции.
     */
    private static List<Integer> attachNums(List<TrainJournalStore.Item> composition, List<Long> wagons,
                                            Map<Long, Integer> chosen, int seq) {
        Set<Integer> used = composition.stream().map(TrainJournalStore.Item::num).collect(Collectors.toSet());
        for (Long wagon : wagons) {
            Integer num = chosen.get(wagon);
            if (num != null && !used.add(num)) {
                throw numBusy(num);
            }
        }
        List<Integer> res = new ArrayList<>();
        for (int i = 0; i < wagons.size(); i++) {
            Integer num = chosen.get(wagons.get(i));
            if (num == null) {
                num = TrainJournal.freeNum(used, seq + i);
                used.add(num);
            }
            res.add(num);
        }
        return res;
    }

    /** Номер прицепки при отметке плана: заданный (должен быть свободен), иначе номер плана или свободный. */
    private static int markNum(List<TrainJournalStore.Item> composition, Integer chosen, int planned, int seq) {
        Set<Integer> used = composition.stream().map(TrainJournalStore.Item::num).collect(Collectors.toSet());
        if (chosen != null) {
            if (chosen < 1) {
                throw ApiException.badRequest("Номер вагона в поезде - с 1");
            }
            if (used.contains(chosen)) {
                throw numBusy(chosen);
            }
            return chosen;
        }
        return used.contains(planned) ? TrainJournal.freeNum(used, seq) : planned;
    }

    /**
     * Вагоны порядка и нумерации из запроса: позиция - по порядку wagons; вагон без номера получает номер по порядку;
     * номера не повторяются.
     */
    private static List<TrainJournalStore.Item> seqItems(ChangeBody body) {
        List<Long> wagons = wagons(body);
        Map<Long, Integer> chosen = nums(body);
        Set<Integer> used = new HashSet<>();
        for (Integer num : chosen.values()) {
            if (!used.add(num)) {
                throw ApiException.badRequest("Номер " + num + " задан двум вагонам");
            }
        }
        List<TrainJournalStore.Item> res = new ArrayList<>();
        for (int i = 0; i < wagons.size(); i++) {
            Integer num = chosen.get(wagons.get(i));
            if (num == null) {
                num = TrainJournal.freeNum(used, i + 1);
                used.add(num);
            }
            res.add(new TrainJournalStore.Item(wagons.get(i), i + 1, num));
        }
        return res;
    }

    // --- внутреннее: прицепка и отцепка

    /**
     * Внести запись Факта прицепки или отцепки вагона: проверки, журналы вагона в рейсе в статусе «выполняется»,
     * участок пробега отцепки в рейсе, снятие планов ответственных. Участие поезда применяет вызывающий
     * ({@link TrainJournal#applyFact}).
     *
     * @param seq  прицепка: позиция
     * @param num  прицепка: номер вагона в поезде
     * @param plan отработанный план; null - факт без плана: тогда факт отрабатывает ожидающий план того же вида у
     *             вагона того же рейса или с временем не позже факта, если он есть
     */
    private void insertFact(long train, DbRec wagon, int type, OffsetDateTime time, Integer seq, Integer num,
                            Place place, Long plan, String comment, List<Long> responsibles, CurrentUser me)
            throws Exception {
        long wagonId = wagon.getLong("id");
        String number = wagon.getString("number");
        requireFactTime(train, wagonId, time);
        boolean attach = type == TrainWagonChangeType.ATTACH;
        if (attach) {
            requireWorking(wagon);
            requireNotIn(train, wagon, TrainWagonKind.FACT, time);
            requireNotElsewhere(train, wagon);
            requireAtStation(train, wagon, place, time);
        } else {
            if (inTrain(train, wagonId) == null) {
                throw ApiException.conflict("На момент " + format(time) + " вагона " + number
                        + " в поезде уже нет");
            }
            if (!place.inProgress()) {
                if (isInProgressTrip(train)) {
                    throw ApiException.conflict("Поезд в рейсе: отцепка оформляется в рейсе");
                }
                requireDetachStation(wagon, place, time);
            }
        }
        boolean marked = plan != null;
        // факт без плана отрабатывает ожидающий план того же вида у вагона - того же рейса или уже наступивший (не
        // позже факта): план не остаётся просроченным; будущий план другого рейса или вне рейса остаётся ожидающим
        if (plan == null) {
            DbRec waiting = waitingOf(train, wagonId, type);
            Long planTrip = waiting == null ? null : waiting.getLong("trip");
            boolean sameTrip = planTrip != null && place.trip() != null
                    && planTrip.longValue() == place.trip().getLong("id");
            if (waiting != null && (sameTrip || !waiting.getDateTimeTZ("dt").isAfter(time))) {
                plan = waiting.getLong("id");
                journalStore.update(Map.of("id", plan, "plan_status", TrainWagonPlanStatus.DONE));
            }
        }
        // до отправления отметка отцепки на станции отправления назначает вагону выбранных; читается до отработки выбора
        List<Long> afterDetach = plan != null && !attach && !place.inProgress()
                ? departureDetachResponsibles(plan, marked ? responsibles : null) : null;
        // выбор ответственных плана отработан - до изменения журналов вагона: отцепка отменяет ожидающий план на прибытие
        if (plan != null) {
            switchPlanResponsibles(plan, WagonResponsiblePlanStatus.WAITING, WagonResponsiblePlanStatus.DONE);
        }
        Map<String, Object> values = changeValues(train, TrainWagonKind.FACT, time, place, plan, me, comment);
        // что факт изменил в журналах вагона
        Map<String, Object> effect = new HashMap<>();
        if (place.inProgress()) {
            long trip = place.trip().getLong("id");
            if (attach) {
                putOpened(effect, wagonJournal.move(wagonId, time, LocationType.TRIP, null, trip, WagonStatus.IN_TRIP,
                        responsibles));
            } else {
                DbRec info = db.loadRec("wagon_info", Map.of("wagon", wagonId));
                Long infoTrip = info.getLong("trip");
                if (UtCnv.toLong(info.get("location_type")) != LocationType.TRIP || infoTrip == null || infoTrip != trip) {
                    throw ApiException.conflict("Вагон " + number + " не едет в поезде рейса");
                }
                putOpened(effect, wagonJournal.move(wagonId, time, LocationType.STATION, place.station(), null,
                        WagonStatus.IN_IDLE, responsibles));
            }
        }
        if (afterDetach != null
                && !WagonJournal.sameUsrs(afterDetach, wagonJournal.currentUsrs(List.of(wagonId)).get(wagonId))) {
            Long planTrip = db.loadRec("train_wagon_change", plan.longValue()).getLong("trip");
            WagonJournal.Responsibles changed = wagonJournal.assign(wagonId, time, afterDetach, planTrip, null);
            effect.put("wagon_responsible", changed.opened());
            effect.put("closed_wagon_responsible", changed.closed());
        }
        journalStore.insert(values, wagonId, type, seq, num, effect);
        if (!attach) {
            if (place.inProgress()) {
                long trip = place.trip().getLong("id");
                Long attachChange = trainJournal.attachOf(train, wagonId, time);
                if (attachChange != null) {
                    wagonRun.addSegment(trip, attachChange, place.routeStation());
                }
                tripResponsibleService.releaseAfter(trip, wagonId);
            }
            tripResponsibleService.releasePlanned(train, wagonId, null);
        }
    }

    /**
     * Позиция прицепки: заданная (не больше числа вагонов плюс 1) или в конец - по составу слоя kind на время time.
     */
    private int position(long train, int kind, OffsetDateTime time, Integer seq) throws Exception {
        int size = kind == TrainWagonKind.FACT
                ? db.loadSql(TrainSql.openStates(), Map.of("train", train, "kind", kind)).size()
                : trainJournal.at(train, kind, time).size();
        if (seq == null || seq > size + 1) {
            return size + 1;
        }
        if (seq < 1) {
            throw ApiException.badRequest("Позиция в поезде - с 1");
        }
        return seq;
    }

    /** Открытая запись Факта участия вагона в поезде; вагон не в поезде - null. */
    private DbRec inTrain(long train, long wagon) throws Exception {
        Map<String, Object> params = new HashMap<>();
        params.put("train", train);
        params.put("wagon", wagon);
        params.put("kind", TrainWagonKind.FACT);
        params.put("dend", null);
        return db.loadRec("train_wagon", params);
    }

    /** Вагон ещё не в поезде: по факту сейчас или в ожидаемом составе на время time. */
    private void requireNotIn(long train, DbRec wagon, int kind, OffsetDateTime time) throws Exception {
        long wagonId = wagon.getLong("id");
        boolean in = kind == TrainWagonKind.FACT ? inTrain(train, wagonId) != null
                : trainJournal.at(train, kind, time).stream().anyMatch(r -> r.getLong("wagon").longValue() == wagonId);
        if (in) {
            throw ApiException.conflict("Вагон " + wagon.getString("number") + " уже в поезде");
        }
    }

    /** Время факта - не раньше последнего факта поезда. */
    private void requireTrainFactTime(long train, OffsetDateTime time) throws Exception {
        OffsetDateTime last = trainJournal.lastFact(train);
        if (last != null && time.isBefore(last)) {
            throw ApiException.badRequest("Время должно быть не раньше последнего изменения состава поезда: "
                    + format(last));
        }
    }

    /** Время факта - не раньше последнего факта поезда и вагона. */
    private void requireFactTime(long train, long wagon, OffsetDateTime time) throws Exception {
        requireTrainFactTime(train, time);
        OffsetDateTime wagonLast = trainJournal.lastWagonFact(wagon);
        if (wagonLast != null && time.isBefore(wagonLast)) {
            throw ApiException.badRequest("Время должно быть не раньше последней прицепки или отцепки вагона: "
                    + format(wagonLast));
        }
    }

    /**
     * Место новой прицепки или отцепки по выбору пользователя: остановка маршрута - рейс поезда находится сам (см.
     * ChangeBody.routeStation); остановки нет - вне рейса, на станции station.
     */
    private Place placeFor(long train, ChangeBody body) throws Exception {
        if (body.routeStation() == null) {
            if (body.fact() && isInProgressTrip(train)) {
                throw ApiException.badRequest("Поезд в рейсе: выберите станцию маршрута рейса");
            }
            return place(train, null, null, body.station());
        }
        DbRec rs = db.loadRec("route_station", body.routeStation());
        if (rs == null || !rs.getBoolean("have_stop")) {
            throw ApiException.badRequest("Выберите остановку маршрута рейса");
        }
        List<DbRec> trips = db.loadList("trip", Map.of("train", train, "route", rs.getLong("route"))).stream()
                .filter(t -> ACTIVE.contains(t.getLong("trip_status_type")))
                .sorted(Comparator.comparing(t -> t.getDateTimeTZ("planned_dt")))
                .toList();
        if (trips.isEmpty()) {
            throw ApiException.badRequest("У поезда нет рейса по маршруту этой остановки");
        }
        if (body.fact()) {
            DbRec trip = trips.stream().filter(t -> t.getLong("trip_status_type") == TripStatus.IN_PROGRESS)
                    .findFirst().orElse(trips.get(0));
            return place(train, trip.getLong("id"), body.routeStation(), body.station());
        }
        Place best = null;
        for (DbRec trip : trips) {
            Place p = place(train, trip.getLong("id"), body.routeStation(), body.station());
            if (body.time() == null) {
                return p;
            }
            if (best == null || Math.abs(java.time.Duration.between(p.stopTime(), body.time()).toMinutes())
                    < Math.abs(java.time.Duration.between(best.stopTime(), body.time()).toMinutes())) {
                best = p;
            }
        }
        return best;
    }

    /**
     * Место прицепки или отцепки: рейс и остановка или станция вне рейса.
     */
    private Place place(long train, Long tripId, Long routeStation, Long station) throws Exception {
        if (tripId == null) {
            return new Place(null, false, null, station == null ? 0 : station, -1, 0, null);
        }
        DbRec trip = db.loadRec("trip", tripId);
        if (trip == null) {
            throw ApiException.notFound("Рейс не найден");
        }
        Long tripTrain = trip.getLong("train");
        if (tripTrain == null || tripTrain != train) {
            throw ApiException.badRequest("Поезд не назначен на этот рейс");
        }
        long status = trip.getLong("trip_status_type");
        if (status != TripStatus.PLANNED && status != TripStatus.IN_PROGRESS) {
            throw ApiException.conflict("Рейс закончен или отменён");
        }
        if (routeStation == null) {
            throw ApiException.badRequest("Выберите остановку маршрута");
        }
        DbRec rs = db.loadRec("route_station", routeStation);
        if (rs == null || rs.getLong("route").longValue() != trip.getLong("route") || !rs.getBoolean("have_stop")) {
            throw ApiException.badRequest("Выберите остановку маршрута рейса");
        }
        List<DbRec> stops = db.loadList("route_station", Map.of("route", trip.getLong("route"), "have_stop", true));
        stops = stops.stream().sorted(Comparator.comparingInt(a -> a.getInt("seq"))).toList();
        int index = 0;
        for (int i = 0; i < stops.size(); i++) {
            if (stops.get(i).getLong("id").longValue() == routeStation) {
                index = i;
            }
        }
        OffsetDateTime start = trip.getDateTimeTZ("planned_dt");
        Integer minutes = rs.get("departure_min") != null ? Integer.valueOf(rs.getInt("departure_min"))
                : rs.get("arrival_min") != null ? Integer.valueOf(rs.getInt("arrival_min")) : null;
        DbRec first = stops.isEmpty() ? null : stops.get(0);
        int firstMin = first == null || first.get("departure_min") == null ? 0 : first.getInt("departure_min");
        OffsetDateTime stopTime = minutes == null ? start : start.plusMinutes(minutes - firstMin);
        return new Place(trip, status == TripStatus.IN_PROGRESS, routeStation, rs.getLong("station"), index,
                stops.size(), stopTime);
    }

    /**
     * Место планового изменения состава вне рейса без выбранной станции: станция, где вагон сейчас.
     *
     * @param time плановое время изменения
     */
    private Place currentStationOf(DbRec wagon, OffsetDateTime time) throws Exception {
        DbRec rec = db.loadSqlRec(stationSql(), Map.of("wagon", wagon.getLong("id")));
        Long station = rec == null ? null : rec.getLong("station");
        if (station == null && rec != null && isYardOrDepot(rec.getLong("location_type"))) {
            throw ApiException.conflict("Вагон " + wagon.getString("number") + " сейчас в депо или парке отстоя, "
                    + "не на станции: сначала передайте его на станцию");
        }
        if (station == null) {
            throw ApiException.conflict("Вагон " + wagon.getString("number") + " сейчас в "
                    + tripStayText(wagon.getLong("id"), OffsetDateTime.now())
                    + ". Для изменения состава вне рейса на " + format(time)
                    + " станция берётся по текущему расположению вагона, а у вагона в рейсе станции нет: "
                    + "выберите остановку маршрута рейса");
        }
        return new Place(null, false, null, station, -1, 0, null);
    }

    /**
     * Рейс, в котором вагон был на время по журналу расположения, и период пребывания вагона в этом рейсе - для
     * сообщения об отказе. Записи на это время нет - берётся текущая запись журнала.
     */
    private String tripStayText(long wagon, OffsetDateTime time) throws Exception {
        List<DbRec> journal = db.loadList("wagon_location", Map.of("wagon", wagon));
        DbRec stay = journal.stream()
                .filter(r -> !r.getDateTimeTZ("dbeg").isAfter(time)
                        && (r.getDateTimeTZ("dend") == null || r.getDateTimeTZ("dend").isAfter(time)))
                .findFirst()
                .or(() -> journal.stream().filter(r -> r.getDateTimeTZ("dend") == null).findFirst())
                .orElse(null);
        Long tripId = stay == null ? null : stay.getLong("trip");
        if (tripId == null) {
            return "рейсе";
        }
        TripRef trip = new TripRef(tripId);
        refResolver.resolve(List.of(trip));
        OffsetDateTime end = stay.getDateTimeTZ("dend");
        return "рейсе " + trip.getTrainNumber() + " " + trip.getName() + " (с " + format(stay.getDateTimeTZ("dbeg"))
                + (end == null ? ", рейс для вагона не закончен)" : " по " + format(end) + ")");
    }

    private static String stationSql() {
        return """
                select wagon_info.location_type, %s as station
                from wagon_info
                where wagon_info.wagon = :wagon
                """.formatted(TrainSql.WAGON_STATION);
    }

    /**
     * Время изменения: факт - не в будущем (в рейсе в статусе «выполняется» - не раньше суток назад), сейчас по
     * умолчанию; план - в будущем: указанное, а в рейсе по умолчанию - время стоянки на остановке.
     */
    private OffsetDateTime time(ChangeBody body, Place place) {
        if (body.fact()) {
            if (place.trip() != null && !place.inProgress() && place.stopIndex() != 0) {
                throw ApiException.badRequest("До отправления состав фактом меняют только на станции отправления");
            }
            if (place.inProgress() && (place.stopIndex() <= 0 || place.stopIndex() >= place.stopCount() - 1)) {
                throw ApiException.badRequest("Выберите промежуточную остановку маршрута");
            }
            return place.inProgress() ? ActTime.check(body.time()) : notFuture(body.time());
        }
        if (place.trip() != null && place.stopIndex() >= place.stopCount() - 1) {
            throw ApiException.badRequest("На станции прибытия изменения состава не планируются");
        }
        if (place.inProgress() && place.stopIndex() <= 0) {
            throw ApiException.badRequest("Рейс отправлен: выберите остановку в пути");
        }
        OffsetDateTime time = body.time() != null ? body.time() : place.stopTime();
        if (time == null) {
            throw ApiException.badRequest("Укажите плановое время");
        }
        if (!time.isAfter(OffsetDateTime.now())) {
            throw ApiException.badRequest("Плановое время должно быть в будущем");
        }
        return time;
    }

    private static OffsetDateTime notFuture(OffsetDateTime time) {
        OffsetDateTime now = OffsetDateTime.now();
        if (time == null) {
            return now;
        }
        if (time.isAfter(now.plusMinutes(1))) {
            throw ApiException.badRequest("Время не может быть в будущем");
        }
        return time.isAfter(now) ? now : time;
    }

    private static boolean isYardOrDepot(Long locationType) {
        return locationType != null && (locationType == LocationType.DEPOT || locationType == LocationType.YARD);
    }

    /** Расположение вагона на время по журналу; записи на это время нет - текущее; нет и его - null. */
    private DbRec locationAt(long wagon, OffsetDateTime time) throws Exception {
        DbRec rec = db.loadSqlRec(TrainSql.wagonStationAt(), Map.of("wagon", wagon, "time", time));
        return rec != null ? rec : db.loadSqlRec(stationSql(), Map.of("wagon", wagon));
    }

    /**
     * Станция, на которой вагон стоял на время по журналу расположения; записи на это время нет - станция, где вагон
     * сейчас; null - вагон был в рейсе, в депо или парке отстоя.
     */
    private Long stationAt(long wagon, OffsetDateTime time) throws Exception {
        DbRec rec = locationAt(wagon, time);
        return rec == null ? null : rec.getLong("station");
    }

    /** Отказ: вагон на время был не на станции - в депо или парке отстоя либо в рейсе. */
    private ApiException notOnStation(DbRec wagon, OffsetDateTime time) throws Exception {
        DbRec rec = locationAt(wagon.getLong("id"), time);
        if (rec != null && isYardOrDepot(rec.getLong("location_type"))) {
            return ApiException.conflict("Вагон " + wagon.getString("number") + " на " + format(time)
                    + " в депо или парке отстоя, не на станции: сначала передайте его на станцию");
        }
        return detachOnTrip(wagon, time);
    }

    /** Место отцепки вне рейса - станция, на которой вагон был на время отцепки. */
    private Place stationOf(DbRec wagon, OffsetDateTime time) throws Exception {
        Long station = stationAt(wagon.getLong("id"), time);
        if (station == null) {
            throw notOnStation(wagon, time);
        }
        return new Place(null, false, null, station, -1, 0, null);
    }

    /** Отказ в отцепке вне рейса: на время отцепки вагон был в рейсе. */
    private ApiException detachOnTrip(DbRec wagon, OffsetDateTime time) throws Exception {
        return ApiException.conflict("Вагон " + wagon.getString("number") + ": отцепка вне рейса на " + format(time)
                + " невозможна - в это время вагон был в " + tripStayText(wagon.getLong("id"), time)
                + ". Укажите время, когда вагон не был в рейсе, или оформите отцепку в этом рейсе");
    }

    /**
     * Фактом вне рейса и до отправления вагон отцепляется только там, где он был на время отцепки: отцепка расположение
     * вагона не меняет, и с другой станцией журналы поезда и расположения разошлись бы.
     */
    private void requireDetachStation(DbRec wagon, Place place, OffsetDateTime time) throws Exception {
        Long station = stationAt(wagon.getLong("id"), time);
        if (station == null) {
            throw notOnStation(wagon, time);
        }
        if (station != place.station()) {
            String where = "на станции " + db.loadRec("station", station).getString("name");
            throw ApiException.conflict("Вагон " + wagon.getString("number") + " на " + format(time) + " " + where
                    + ": отцепить его можно только там, где он был");
        }
    }

    /**
     * Фактом прицепляется вагон на станции прицепки: в рейсе - на самой станции; вне рейса - на станции, в её депо или
     * парке отстоя на время прицепки, и только к поезду, вагоны которого стояли там же (или у поезда вагонов нет).
     */
    private void requireAtStation(long train, DbRec wagon, Place place, OffsetDateTime time) throws Exception {
        DbRec info = db.loadRec("wagon_info", Map.of("wagon", wagon.getLong("id")));
        String number = wagon.getString("number");
        if (place.inProgress()) {
            Long station = info.getLong("station");
            if (UtCnv.toLong(info.get("location_type")) != LocationType.STATION || station == null
                    || station != place.station()) {
                throw ApiException.conflict("Вагон " + number + " должен стоять на станции прицепки; вагон в депо или "
                        + "парке отстоя сначала передаётся на станцию");
            }
            return;
        }
        if (isInProgressTrip(train)) {
            throw ApiException.conflict("Поезд в рейсе: прицепка оформляется в рейсе");
        }
        if (place.station() == 0) {
            throw ApiException.badRequest("Укажите станцию");
        }
        Long station = stationAt(wagon.getLong("id"), time);
        if (station == null || station != place.station()) {
            throw ApiException.conflict("Вагон " + number + " не на станции прицепки: его можно прицепить только планом");
        }
        List<Long> inTrain = db.loadSql(TrainSql.openStates(), Map.of("train", train, "kind", TrainWagonKind.FACT))
                .stream().map(r -> r.getLong("wagon")).toList();
        for (long other : inTrain) {
            Long at = stationAt(other, time);
            if (at == null || at != place.station()) {
                throw ApiException.conflict("Вагоны поезда не на станции прицепки: вагон " + number
                        + " можно прицепить только планом");
            }
        }
    }

    /** Вагон рабочего парка, в эксплуатации. */
    private void requireWorking(DbRec wagon) throws Exception {
        if (wagon.get("dend") != null) {
            throw ApiException.conflict("Вагон " + wagon.getString("number") + " выведен из эксплуатации");
        }
        DbRec info = db.loadRec("wagon_info", Map.of("wagon", wagon.getLong("id")));
        if (!WORKING.contains(info.getLong("wagon_status_type"))) {
            throw ApiException.conflict("Вагон " + wagon.getString("number") + " не в рабочем парке");
        }
    }

    /**
     * Фактом прицепляется вагон, который по факту не в другом поезде. Планы других поездов факту не мешают: их
     * пересечения показывает расчёт неготовности вагонов ({@link WagonProblems}).
     */
    private void requireNotElsewhere(long train, DbRec wagon) throws Exception {
        Map<String, Object> params = new HashMap<>();
        params.put("wagon", wagon.getLong("id"));
        params.put("kind", TrainWagonKind.FACT);
        params.put("dend", null);
        for (DbRec r : db.loadList("train_wagon", params)) {
            if (r.getLong("train") != train) {
                throw ApiException.conflict("Вагон " + wagon.getString("number")
                        + " нельзя прицепить: по факту вагон в поезде "
                        + db.loadRec("train", r.getLong("train")).getString("name"));
            }
        }
    }

    /**
     * План не противоречит планам других поездов - проверка после перестройки ожидаемого состава: пребывание вагона в
     * поезде, которое начинает прицепка или кончает отцепка со временем time, не пересекается с пребыванием в другом
     * поезде так, что это не исправить новой отцепкой ({@link WagonProblems#contradicts}). Нарушение откатывает
     * изменение.
     */
    private void requireConsistent(long train, DbRec wagon, int changeType, OffsetDateTime time) throws Exception {
        OffsetDateTime last = trainJournal.lastFact(train);
        OffsetDateTime at = last != null && time.isBefore(last) ? last : time;
        WagonProblems.Need need = wagonProblems.stay(wagon.getLong("id"), train, at);
        if (need == null) {
            return;
        }
        for (WagonProblem p : wagonProblems.find(List.of(need)).get(0)) {
            // отцепка виновата только в пересечении с пребыванием, которое начинается не раньше отцепляемого
            if (!WagonProblems.contradicts(need, p)
                    || (changeType == TrainWagonChangeType.DETACH && p.getDbeg().isBefore(need.from()))) {
                continue;
            }
            String number = wagon.getString("number");
            String what = changeType == TrainWagonChangeType.ATTACH
                    ? "Вагон " + number + " нельзя прицепить с " + format(need.from())
                    + (need.to() == null ? "" : " по " + format(need.to()))
                    : "Вагон " + number + " нельзя отцепить так поздно, " + format(at);
            throw ApiException.conflict(what + ": " + WagonProblems.busyText(p));
        }
    }

    private static String format(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.systemDefault()).format(TIME);
    }

    /** Поезд не ходил в рейс после времени since: иначе изменение до рейса уже не отменить. */
    private void requireNoTripSince(long train, OffsetDateTime since) throws Exception {
        for (DbRec trip : db.loadList("trip", Map.of("train", train))) {
            OffsetDateTime departed = trip.getDateTimeTZ("departed_dt");
            if (departed != null && departed.isAfter(since)) {
                throw ApiException.conflict("После этого поезд уже ходил в рейс - отменить нельзя");
            }
        }
    }

    /** Поезд расформировывается, если в нём нет вагонов по факту и ожидающих плановых прицепок. */
    private void dissolveIfEmpty(long train, OffsetDateTime time) throws Exception {
        DbRec alive = db.loadSqlRec(TrainSql.alive(), Map.of("train", train, "fact", TrainWagonKind.FACT,
                "plan", TrainWagonKind.PLAN, "waiting", TrainWagonPlanStatus.WAITING,
                "attach", TrainWagonChangeType.ATTACH));
        if (alive.getLong("cnt") == 0) {
            db.updateRec("train", Map.of("id", train, "dend", time));
        }
    }

    private boolean isInProgressTrip(long train) throws Exception {
        return !db.loadList("trip", Map.of("train", train, "trip_status_type", TripStatus.IN_PROGRESS)).isEmpty();
    }

    private static Map<String, Object> changeValues(long train, int kind, OffsetDateTime time, Place place,
                                                    Long plan, CurrentUser me, String comment) {
        Map<String, Object> values = new HashMap<>();
        values.put("train", train);
        values.put("kind", kind);
        values.put("plan_status", kind == TrainWagonKind.PLAN ? Integer.valueOf(TrainWagonPlanStatus.WAITING) : null);
        values.put("dt", time);
        values.put("station", place.station());
        values.put("trip", place.trip() == null ? null : place.trip().getLong("id"));
        values.put("route_station", place.routeStation());
        values.put("plan", plan);
        values.put("usr", me.id());
        values.put("comment", comment == null || comment.isBlank() ? null : comment.trim());
        return values;
    }

    /** Ожидающий план прицепки или отцепки вагона в поезде; нет - null. */
    private DbRec waitingOf(long train, long wagon, int changeType) throws Exception {
        List<DbRec> plans = journalStore.wagonChanges(Map.of("train", train, "wagon", wagon, "kind",
                TrainWagonKind.PLAN, "plan_status", TrainWagonPlanStatus.WAITING, "change_type", changeType));
        return plans.isEmpty() ? null : plans.get(0);
    }

    private static void putOpened(Map<String, Object> values, WagonJournal.Opened opened) {
        values.put("wagon_location", opened.location());
        values.put("wagon_status", opened.status());
        values.put("wagon_responsible", opened.responsibles().opened());
        values.put("closed_wagon_responsible", opened.responsibles().closed());
    }

    /** Записи журналов вагона, открытые фактом; не открывал - null. */
    private static WagonJournal.Opened opened(DbRec change) {
        Long location = change.getLong("wagon_location");
        Long status = change.getLong("wagon_status");
        return location == null || status == null ? null
                : new WagonJournal.Opened(location, status, new WagonJournal.Responsibles(
                        change.getLong("wagon_responsible"), change.getLong("closed_wagon_responsible")));
    }

    private static List<Long> wagons(ChangeBody body) {
        List<Long> wagons = body.wagons() == null ? List.of() : new ArrayList<>(new LinkedHashSet<>(body.wagons()));
        if (wagons.isEmpty()) {
            throw ApiException.badRequest("Отметьте вагоны");
        }
        return wagons;
    }

    // --- права

    private static boolean isPlanner(CurrentUser me) {
        return me.hasRole(RoleType.WAGON_PLANNER) || me.hasRole(RoleType.ADMIN);
    }

    private static void requirePlanner(CurrentUser me) {
        if (!isPlanner(me)) {
            throw ApiException.forbidden("Поезд меняет планировщик вагонов");
        }
    }

    private boolean isChief(long trip, CurrentUser me) throws Exception {
        return db.loadSqlRec(TripSql.duty(), Map.of("trip", trip, "usr", me.id(), "duty", CrewDuty.LNP)) != null;
    }

    /** Мастер депо участка, через станцию которого идёт маршрут рейса. */
    private boolean isMaster(DbRec trip, CurrentUser me) throws Exception {
        if (!me.hasRole(RoleType.MASTER) || me.section() == null) {
            return false;
        }
        return db.loadSqlRec(TrainSql.routeStopInSection(),
                Map.of("route", trip.getLong("route"), "section", me.section())) != null;
    }

    /**
     * Право на прицепку или отцепку: планировщик вагонов и администратор; факт в рейсе в статусе «выполняется» - ещё
     * начальник поезда рейса и мастер депо станции маршрута.
     */
    private void requireRight(CurrentUser me, Place place, boolean fact) throws Exception {
        if (me.hasRole(RoleType.ADMIN)) {
            return;
        }
        if (fact && place.inProgress()) {
            if (!isPlanner(me) && !isChief(place.trip().getLong("id"), me) && !isMaster(place.trip(), me)) {
                throw ApiException.forbidden("Состав поезда в рейсе меняет планировщик вагонов, начальник "
                        + "поезда рейса или мастер депо станции маршрута");
            }
            return;
        }
        if (place.inProgress() && isChief(place.trip().getLong("id"), me)) {
            return;
        }
        requirePlanner(me);
    }

    /** Может ли сотрудник отметить план: план вне рейса - планировщик; план рейса - начальник поезда рейса, в пути -
     * ещё мастер депо станции маршрута. */
    private boolean canMark(CurrentUser me, Place place) throws Exception {
        if (me.hasRole(RoleType.ADMIN)) {
            return true;
        }
        if (place.trip() == null) {
            return isPlanner(me);
        }
        return isChief(place.trip().getLong("id"), me) || (place.inProgress() && isMaster(place.trip(), me));
    }

    /**
     * Начальник поезда рейса, отправлению которого мешает ожидающий план вне рейса (plan - запись журнала): рейс того же
     * поезда в статусе «план», плановое отправление не раньше времени плана. Такой план он отмечает и отменяет.
     */
    private boolean isChiefBefore(CurrentUser me, DbRec plan) throws Exception {
        if (plan.getLong("trip") != null || plan.getInt("kind") != TrainWagonKind.PLAN
                || plan.getInt("plan_status") != TrainWagonPlanStatus.WAITING) {
            return false;
        }
        return db.loadSqlRec(TrainSql.chiefBefore(), Map.of("train", plan.getLong("train"), "usr", me.id(),
                "duty", CrewDuty.LNP, "planned", TripStatus.PLANNED, "dt", plan.getDateTimeTZ("dt"))) != null;
    }

    /** Может ли сотрудник отменить план: кто может отметить его, и планировщик вагонов - и в рейсе. */
    private boolean canCancelPlan(CurrentUser me, Place place) throws Exception {
        return canMark(me, place) || isPlanner(me);
    }

    /**
     * Может ли сотрудник удалить факт прицепки или отцепки (train_wagon_change.id): журнал вагона.
     */
    boolean canUndo(CurrentUser me, long changeId) throws Exception {
        DbRec change = db.loadRec("train_wagon_change", changeId);
        if (change == null || change.getInt("kind") != TrainWagonKind.FACT) {
            return false;
        }
        Long trip = change.getLong("trip");
        Place place = trip == null ? new Place(null, false, null, change.getLong("station"), -1, 0, null)
                : placeOf(trip, change.getLong("route_station"), new HashMap<>());
        return canUndo(me, place);
    }

    /** Может ли сотрудник удалить факт: так же, как отметить; факт рейса до отправления - ещё планировщик. */
    private boolean canUndo(CurrentUser me, Place place) throws Exception {
        if (place.trip() != null && !place.inProgress() && isPlanner(me)) {
            return true;
        }
        return canMark(me, place);
    }

    // --- общее

    /** Журнал поезда: записи Факта и ожидающие записи Плана, по времени. */
    private List<DbRec> journal(long train) throws Exception {
        List<DbRec> recs = new ArrayList<>(journalStore.list(Map.of("train", train, "kind", TrainWagonKind.FACT)));
        recs.addAll(waiting(train));
        recs.sort(TrainJournalStore.JOURNAL_ORDER);
        return recs;
    }

    /** Ожидающие записи Плана поезда, по времени. */
    private List<DbRec> waiting(long train) throws Exception {
        return journalStore.list(Map.of("train", train, "kind", TrainWagonKind.PLAN,
                "plan_status", TrainWagonPlanStatus.WAITING));
    }

    /**
     * Записи журнала для показа: время и станция отработанного плана - вторым проходом, просрочка плана, права
     * текущего сотрудника.
     */
    private List<TrainChange> changes(List<DbRec> recs, CurrentUser me) throws Exception {
        List<TrainChange> res = DbRecMapper.toList(recs, TrainChange.class);
        Map<Long, DbRec> planById = new HashMap<>();
        List<Long> planIds = res.stream().map(TrainChange::getPlan).filter(Objects::nonNull).toList();
        if (!planIds.isEmpty()) {
            for (DbRec p : db.loadList("train_wagon_change", Map.of("id", planIds))) {
                planById.put(p.getLong("id"), p);
            }
        }
        Map<Long, OffsetDateTime> lastFacts = new HashMap<>();
        OffsetDateTime now = OffsetDateTime.now();
        Map<Long, DbRec> tripsById = new HashMap<>();
        for (int i = 0; i < res.size(); i++) {
            TrainChange c = res.get(i);
            DbRec rec = recs.get(i);
            if (TrainJournalStore.isSeq(rec)) {
                c.setTrainWagonChangeItem(showItems(TrainJournalStore.items(rec)));
            }
            DbRec plan = c.getPlan() == null ? null : planById.get(c.getPlan());
            if (plan != null) {
                c.setPlanDt(plan.getDateTimeTZ("dt"));
                c.setPlanStation(plan.getLong("station"));
            }
            boolean waiting = c.getKind() == TrainWagonKind.PLAN && c.getPlanStatus() != null
                    && c.getPlanStatus() == TrainWagonPlanStatus.WAITING;
            c.setOverdue(waiting && c.getDt().isBefore(now));
            describeSeqNum(c, rec, waiting, lastFacts);
            Long trip = rec.getLong("trip");
            Place place = trip == null ? new Place(null, false, null, c.getStation(), -1, 0, null)
                    : placeOf(trip, c.getRouteStation(), tripsById);
            // план вне рейса, мешающий отправлению рейса, - ещё начальник поезда этого рейса: отметить и отменить
            boolean chiefBefore = waiting && trip == null && isChiefBefore(me, rec);
            c.setCanMark(waiting && (canMark(me, place) || chiefBefore));
            c.setCanCancel(waiting && (canCancelPlan(me, place) || chiefBefore));
            c.setCanUndo(c.getKind() == TrainWagonKind.FACT && canUndo(me, place));
            // исправить: ожидающий план - кто может его отменить (без права начальника поезда на план вне рейса),
            // факт (только основания) - кто может его удалить
            c.setCanEdit(waiting ? canCancelPlan(me, place) : c.isCanUndo());
            boolean cancelled = c.getKind() == TrainWagonKind.PLAN && c.getPlanStatus() != null
                    && c.getPlanStatus() == TrainWagonPlanStatus.CANCELLED;
            // вернуть можно только план с плановым временем в будущем
            c.setCanRestore(cancelled && c.getDt().isAfter(now) && canCancelPlan(me, place));
            if (waiting && holdsResponsibles(rec, place)) {
                List<Long> chosen = wagonJournal.waitingPlanUsrs(rec.getLong("wagon"), trip,
                        responsiblePoint(rec.getInt("change_type")));
                if (chosen != null) {
                    c.setResponsibleChosen(true);
                    c.setResponsibleUsrs(chosen.stream().map(UserRef::new).toList());
                }
            }
        }
        refResolver.resolve(res);
        return res;
    }

    // --- ответственные, выбранные заранее у плана в рейсе
    //
    // Хранятся планом ответственных вагона (wagon_responsible, слой "план") на рейс плана: у прицепки - на стадию
    // "отправление", у отцепки - на стадию "прибытие" (с поездом вагон не доедет, и отметка прибытия этот план не
    // обрабатывает). Нет плана - не выбирали, план без сотрудников - "ответственный не назначен". У прицепки на станции
    // отправления это обычный план на рейс: его отрабатывает отметка отправления. У прицепки в пути вагона на
    // отправлении в поезде нет, и отметка отправления этот план не трогает.

    /** Стадия рейса, на которую записан выбор у плана вида changeType. */
    private static int responsiblePoint(int changeType) {
        return changeType == TrainWagonChangeType.ATTACH ? WagonResponsibleTripPoint.DEPARTURE
                : WagonResponsibleTripPoint.ARRIVAL;
    }

    /** Остановка routeStation - станция отправления рейса: первая остановка маршрута. */
    private boolean isDepartureStop(DbRec trip, Long routeStation) throws Exception {
        return db.loadList("route_station", Map.of("route", trip.getLong("route"), "have_stop", true)).stream()
                .min(Comparator.comparingInt(r -> r.getInt("seq")))
                .map(r -> r.getLong("id").equals(routeStation))
                .orElse(true);
    }

    /**
     * Принадлежит ли выбору плана план ответственных своей стадии: на станции отправления - у рейса в статусе "план"; у
     * прицепки в пути - если вагона нет в поезде на отправлении (иначе на стадии "отправление" - его план на рейс).
     */
    private boolean holdsResponsibles(long train, long wagon, int changeType, Place place) throws Exception {
        if (place.trip() == null) {
            return false;
        }
        boolean planned = place.trip().getLong("trip_status_type") == TripStatus.PLANNED;
        if (isDepartureStop(place.trip(), place.routeStation())) {
            return planned;
        }
        return changeType != TrainWagonChangeType.ATTACH || !planned
                || trainJournal.at(train, TrainWagonKind.PLAN, place.trip().getDateTimeTZ("planned_dt")).stream()
                .noneMatch(r -> r.getLong("wagon") == wagon);
    }

    /** То же по записи плана прицепки или отцепки (train_wagon_change). */
    private boolean holdsResponsibles(DbRec change, Place place) throws Exception {
        return !TrainJournalStore.isSeq(change) && holdsResponsibles(change.getLong("train"),
                change.getLong("wagon"), change.getInt("change_type"), place);
    }

    /**
     * Записать выбранных заранее ответственных плана в рейсе; у плана вне рейса прицепка и отцепка ответственных не
     * меняют.
     *
     * @param time плановое время прицепки или отцепки
     * @param usrs ответственные; пусто - "не назначен", null - не выбраны
     * @throws ApiException 400 - сотрудника нельзя назначить; 409 - у прицепки в пути вагон на отправлении уже в поезде
     */
    private void setPlanResponsibles(long train, long wagon, int changeType, Place place, OffsetDateTime time,
                                     List<Long> usrs) throws Exception {
        if (place.trip() == null) {
            return;
        }
        boolean departure = isDepartureStop(place.trip(), place.routeStation());
        if (!holdsResponsibles(train, wagon, changeType, place)) {
            if (usrs != null && !departure) {
                throw ApiException.conflict("Вагон на отправлении рейса уже в поезде: ответственных для прицепки в пути "
                        + "выбирают при отметке выполнения");
            }
            return;
        }
        long trip = place.trip().getLong("id");
        if (usrs == null) {
            wagonJournal.cancelPlan(wagon, trip, responsiblePoint(changeType));
            return;
        }
        if (departure && changeType == TrainWagonChangeType.ATTACH) {
            requireCrew(usrs, trip);
        } else {
            responsibleService.check(usrs, place.station(), trip);
        }
        wagonJournal.setPlan(wagon, trip, responsiblePoint(changeType), time, usrs);
    }

    /** На рейс ответственных выбирают только из бригады рейса. */
    private void requireCrew(List<Long> usrs, long trip) throws Exception {
        Set<Long> crew = responsibleService.candidates(null, trip, List.of()).stream()
                .filter(c -> c.getCrewDutyType() != null)
                .map(ResponsibleCandidate::getId)
                .collect(Collectors.toSet());
        if (!crew.containsAll(usrs)) {
            throw ApiException.badRequest("На рейс ответственных выбирают из бригады рейса");
        }
    }

    /**
     * Кто станет ответственным за вагон при отцепке на станции отправления до отправления: выбранные при отметке, а без
     * них - выбранные в плане; не выбирали или план plan другой - null: ответственные не меняются.
     *
     * @param plan  запись плана (train_wagon_change.id)
     * @param marked выбранные при отметке; null - не выбраны
     */
    private List<Long> departureDetachResponsibles(long plan, List<Long> marked) throws Exception {
        DbRec change = journalStore.load(plan);
        if (change.get("trip") == null || change.getInt("change_type") != TrainWagonChangeType.DETACH) {
            return null;
        }
        long trip = change.getLong("trip");
        DbRec t = db.loadRec("trip", trip);
        if (!isDepartureStop(t, change.getLong("route_station"))) {
            return null;
        }
        return marked != null ? marked
                : wagonJournal.waitingPlanUsrs(change.getLong("wagon"), trip, WagonResponsibleTripPoint.ARRIVAL);
    }

    /** То же по id записи плана прицепки или отцепки (train_wagon_change). */
    private void switchPlanResponsibles(long plan, int status, int newStatus) throws Exception {
        DbRec change = journalStore.load(plan);
        // у прицепки на станции отправления это план на рейс: его отрабатывает отметка отправления
        if (change.get("trip") != null && !(change.getInt("change_type") == TrainWagonChangeType.ATTACH
                && isDepartureStop(db.loadRec("trip", change.getLong("trip")),
                change.getLong("route_station")))) {
            switchPlanResponsibles(change, placeOf(change.getLong("trip"), change.getLong("route_station"),
                    new HashMap<>()), status, newStatus);
        }
    }

    /** Перевести выбор плана change из статуса status в newStatus (WagonResponsiblePlanStatus); выбора нет - ничего. */
    private void switchPlanResponsibles(DbRec change, Place place, int status, int newStatus) throws Exception {
        if (holdsResponsibles(change, place)) {
            wagonJournal.switchPlan(change.getLong("wagon"), place.trip().getLong("id"),
                    responsiblePoint(change.getInt("change_type")), status, newStatus);
        }
    }

    /** Вагоны порядка и нумерации для показа, по позиции. */
    private static List<TrainWagonChangeItem> showItems(List<TrainJournalStore.Item> items) {
        List<TrainWagonChangeItem> res = new ArrayList<>();
        for (TrainJournalStore.Item i : items) {
            TrainWagonChangeItem item = new TrainWagonChangeItem();
            item.setWagon(new WagonRef(i.wagon()));
            item.setSeq(i.seq());
            item.setNum(i.num());
            res.add(item);
        }
        return res;
    }

    /**
     * Сведения о номерах и порядке, которые зависят от состава на время записи: у порядка и нумерации - что изменено
     * относительно состава до неё; у ожидающего плана - номера, которые вагоны получат вместо заданных, если заданные
     * заняты.
     */
    private void describeSeqNum(TrainChange c, DbRec rec, boolean waiting, Map<Long, OffsetDateTime> lastFacts)
            throws Exception {
        boolean fact = c.getKind() == TrainWagonKind.FACT;
        boolean seqNum = TrainJournalStore.isSeq(rec);
        if (!(fact && seqNum) && !(waiting && (seqNum || TrainJournalStore.isType(rec, TrainWagonChangeType.ATTACH)))) {
            return;
        }
        long train = rec.getLong("train");
        OffsetDateTime time = c.getDt();
        if (!fact) {
            // просроченный план действует с последнего факта поезда
            if (!lastFacts.containsKey(train)) {
                lastFacts.put(train, trainJournal.lastFact(train));
            }
            OffsetDateTime last = lastFacts.get(train);
            if (last != null && time.isBefore(last)) {
                time = last;
            }
        }
        int kind = fact ? TrainWagonKind.FACT : TrainWagonKind.PLAN;
        if (seqNum) {
            List<DbRec> before = db.loadSql(TrainSql.statesBefore(), Map.of("train", train, "kind", kind,
                    "time", time));
            Map<Long, Integer> items = new LinkedHashMap<>();
            TrainJournalStore.items(rec).forEach(i -> items.put(i.wagon(), i.num()));
            List<Long> was = before.stream().map(r -> r.getLong("wagon")).filter(items::containsKey).toList();
            List<Long> became = items.keySet().stream().filter(was::contains).toList();
            c.setSeqChanged(!was.equals(became));
            c.setNumChanged(before.stream().anyMatch(r -> items.containsKey(r.getLong("wagon").longValue())
                    && items.get(r.getLong("wagon").longValue()) != r.getInt("num")));
            Map<Long, Integer> prevNums = new HashMap<>();
            before.forEach(r -> prevNums.put(r.getLong("wagon"), r.getInt("num")));
            c.getTrainWagonChangeItem().forEach(item -> item.setPrevNum(prevNums.get(item.getWagon().getId())));
        }
        if (!waiting) {
            return;
        }
        Map<Long, Integer> expected = new HashMap<>();
        trainJournal.at(train, kind, time).forEach(r -> expected.put(r.getLong("wagon"), r.getInt("num")));
        if (seqNum) {
            for (TrainWagonChangeItem item : c.getTrainWagonChangeItem()) {
                Integer num = expected.get(item.getWagon().getId());
                if (num != null && num != item.getNum()) {
                    item.setExpectedNum(num);
                }
            }
        } else {
            Integer num = expected.get(rec.getLong("wagon").longValue());
            if (num != null && num != rec.getInt("num")) {
                c.setExpectedNum(num);
            }
        }
    }

    private Place placeOf(long trip, Long routeStation, Map<Long, DbRec> tripsById) throws Exception {
        DbRec t = tripsById.get(trip);
        if (t == null) {
            t = db.loadRec("trip", trip);
            tripsById.put(trip, t);
        }
        return new Place(t, t.getLong("trip_status_type") == TripStatus.IN_PROGRESS, routeStation, 0, 0, 0, null);
    }

    /** Вагоны с текущими расположением и состоянием; пассажирский - по типу вагона. */
    private <T extends TrainWagon> List<T> wagons(List<Long> wagons, Class<T> clazz) throws Exception {
        if (wagons.isEmpty()) {
            return new ArrayList<>();
        }
        List<DbRec> recs = db.loadSql(TrainSql.wagons(), Map.of("wagons", wagons));
        List<T> res = new ArrayList<>();
        for (DbRec r : recs) {
            T w = DbRecMapper.toObject(r, clazz);
            w.setPassenger(!TripService.NOT_PASSENGER.contains(r.getString("code")));
            res.add(w);
        }
        addResponsibles(res);
        refResolver.resolve(res);
        return res;
    }

    /** Текущие ответственные за вагоны - по текущей записи журнала ответственных вагона. */
    private void addResponsibles(List<? extends TrainWagon> list) throws Exception {
        Map<Long, TrainWagon> byRecord = new HashMap<>();
        for (TrainWagon w : list) {
            if (w.getWagonResponsible() != null) {
                byRecord.put(w.getWagonResponsible(), w);
            }
        }
        if (byRecord.isEmpty()) {
            return;
        }
        for (DbRec rec : db.loadSql(WagonSql.responsibleUsrs(), Map.of("records", List.copyOf(byRecord.keySet())))) {
            byRecord.get(rec.getLong("wagon_responsible")).getResponsibleUsrs().add(new UserRef(rec.getLong("usr")));
        }
        refResolver.resolve(list.stream().flatMap(w -> w.getResponsibleUsrs().stream()).toList());
    }

    private <T extends TrainRow> List<T> rows(TrainFilter filter, Class<T> clazz) throws Exception {
        SqlWhere where = new SqlWhere();
        List<Integer> states = filter.states() == null ? List.of() : filter.states();
        if (states.contains(ActiveState.ACTIVE) != states.contains(ActiveState.CLOSED)) {
            where.add(states.contains(ActiveState.ACTIVE) ? "train.dend is null" : "train.dend is not null");
        }
        String search = filter.search() == null ? "" : filter.search().trim();
        if (!search.isEmpty()) {
            where.add("(strpos(lower(train.name), lower(:search)) > 0 or train.id in (" + TrainSql.byWagonNumber()
                    + "))", "search", search);
            where.param("fact", TrainWagonKind.FACT);
        }
        SqlQuery q = where.query(TrainSql.trains(), "order by train.name, train.dbeg");
        List<T> res = db.loadSql(q.sql(), q.params(), clazz);
        fill(res);
        return res;
    }

    /** Вычисляемые поля строк поездов: вагоны сейчас по факту, их место, число ожидающих планов, рейсы. */
    private void fill(List<? extends TrainRow> rows) throws Exception {
        if (rows.isEmpty()) {
            return;
        }
        List<Long> ids = rows.stream().map(TrainRow::getId).toList();
        Map<Long, List<DbRec>> wagons = UtDb.collectGroupBy_records(db.loadSql(TrainSql.openWagons(),
                Map.of("trains", ids, "kind", TrainWagonKind.FACT)), "train");
        Map<Long, Integer> counts = new HashMap<>();
        for (DbRec r : db.loadSql(TrainSql.waitingCounts(), Map.of("trains", ids, "plan", TrainWagonKind.PLAN,
                "waiting", TrainWagonPlanStatus.WAITING))) {
            counts.merge(r.getLong("train"), r.getInt("cnt"), Integer::sum);
        }
        Map<Long, List<DbRec>> trips = trips(ids, ACTIVE);
        CurrentUser me = currentUserService.get();
        for (TrainRow row : rows) {
            List<TrainRowWagon> refs = new ArrayList<>();
            Set<Long> stations = new HashSet<>();
            // вид и место расположения вагонов: «вид:место»; одно на всех - вагоны в одном месте
            Set<String> places = new HashSet<>();
            Long locationType = null;
            Long place = null;
            boolean away = false;
            for (DbRec w : wagons.getOrDefault(row.getId(), List.of())) {
                TrainRowWagon ref = new TrainRowWagon();
                ref.setId(w.getLong("wagon"));
                ref.setNumber(w.getString("number"));
                ref.setNum(w.getInt("num"));
                ref.setWagonType(w.getLong("wagon_type"));
                ref.setModelType(w.getLong("model_type"));
                refs.add(ref);
                locationType = w.getLong("location_type");
                place = w.getLong("place");
                places.add(locationType + ":" + place);
                Long station = w.getLong("station");
                if (station == null) {
                    away = true;
                } else {
                    stations.add(station);
                }
            }
            row.setWagons(refs);
            if (places.size() == 1) {
                row.setLocationType(locationType);
                row.setPlace(place);
            }
            row.setStation(!away && stations.size() == 1 ? stations.iterator().next() : null);
            row.setPlannedCount(counts.getOrDefault(row.getId(), 0));
            // рейсы поезда видны тому, кому виден поезд (Visibility.trainVisible), - для просмотра
            List<TripRef> rowTrips = new ArrayList<>();
            boolean trainVisible = visibility.trainVisible(me, row.getId());
            for (DbRec trip : trips.getOrDefault(row.getId(), List.of())) {
                if (!trainVisible) {
                    continue;
                }
                TripRef ref = new TripRef(trip.getLong("id"));
                rowTrips.add(ref);
                if (trip.getLong("trip_status_type") == TripStatus.IN_PROGRESS) {
                    row.setTrip(ref);
                } else if (row.getNextTrip() == null) {
                    row.setNextTrip(ref);
                }
            }
            row.setTrips(rowTrips);
        }
        refResolver.resolve(rows);
        refResolver.resolve(rows.stream().flatMap(r -> r.getTrips().stream()).toList());
    }

    private Map<Long, List<DbRec>> trips(List<Long> trains, List<Long> states) throws Exception {
        return UtDb.collectGroupBy_records(db.loadSql(TrainSql.trainTrips(), Map.of("trains", trains,
                "states", states)), "train");
    }

    private TrainRow row(long id) throws Exception {
        TrainRow row = DbRecMapper.toObject(requireTrain(id), TrainRow.class);
        fill(List.of(row));
        return row;
    }

    private static String name(TrainBody body) {
        if (body == null || body.name() == null || body.name().isBlank()) {
            throw ApiException.badRequest("Укажите обозначение поезда");
        }
        String name = body.name().trim();
        if (name.length() > 50) {
            throw ApiException.badRequest("Обозначение поезда - не длиннее 50 символов");
        }
        return name;
    }

    DbRec requireTrain(long id) throws Exception {
        DbRec train = db.loadRec("train", id);
        if (train == null) {
            throw ApiException.notFound("Поезд не найден");
        }
        return train;
    }

    /** Расформированный поезд снова открыть: прицепка возвращает его в действующие (в транзакции прицепки). */
    private void reopen(long id) throws Exception {
        DbRec train = requireTrain(id);
        if (train.get("dend") == null) {
            return;
        }
        Map<String, Object> same = new HashMap<>();
        same.put("name", train.getString("name"));
        same.put("dend", null);
        if (db.loadRec("train", same) != null) {
            throw ApiException.conflict("Поезд " + train.getString("name")
                    + " уже действует: расформированный поезд с этим обозначением снова не открыть");
        }
        Map<String, Object> values = new HashMap<>();
        values.put("id", id);
        values.put("dend", null);
        try {
            db.updateRec("train", values);
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
    }

    private DbRec requireActive(long id) throws Exception {
        DbRec train = requireTrain(id);
        if (train.get("dend") != null) {
            throw ApiException.conflict("Поезд расформирован");
        }
        return train;
    }

    private DbRec requireChange(long id) throws Exception {
        DbRec change = journalStore.load(id);
        if (change == null) {
            throw ApiException.notFound("Запись журнала поезда не найдена");
        }
        return change;
    }

    private DbRec requireWagon(long id) throws Exception {
        DbRec wagon = db.loadRec("wagon", id);
        if (wagon == null) {
            throw ApiException.badRequest("Вагон не найден");
        }
        return wagon;
    }

    /** Сбросить кэш сотрудников бригад рейсов поезда: их вагоны могли поменяться. */
    private void evictTrainCrew(long train) throws Exception {
        for (DbRec trip : db.loadList("trip", Map.of("train", train, "trip_status_type", ACTIVE))) {
            for (DbRec r : db.loadList("trip_crew", Map.of("trip", trip.getLong("id")))) {
                currentUserService.evict(r.getLong("usr"));
            }
        }
    }

}
