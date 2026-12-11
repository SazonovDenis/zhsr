package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kiscore.utils.UtDb;
import kz.kis.kisdbtools.ref.RefResolver;
import kz.kis.kisdbtools.repository.Db;
import kz.kis.kisdbtools.repository.DbRecMapper;
import kz.zhsr.app.auth.CurrentUser;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.constants.CategoryCode;
import kz.zhsr.app.constants.CheckTemplateCode;
import kz.zhsr.app.constants.TrainWagonPlanStatus;
import kz.zhsr.app.constants.TripReadyRole;
import kz.zhsr.app.constants.TripResponsibleLayer;
import kz.zhsr.app.constants.WagonResponsibleKind;
import kz.zhsr.app.constants.WagonResponsibleTripPoint;
import kz.zhsr.app.dto.common.ListSort;
import kz.zhsr.app.dto.ref.TrainRef;
import kz.zhsr.app.dto.ref.TripRef;
import kz.zhsr.app.dto.ref.UserRef;
import kz.zhsr.app.dto.train.TrainChange;
import kz.zhsr.app.dto.trip.ConductorCandidate;
import kz.zhsr.app.dto.trip.CrewDutyCandidate;
import kz.zhsr.app.dto.trip.StaffCandidate;
import kz.zhsr.app.dto.trip.TripCrew;
import kz.zhsr.app.dto.trip.TripCrewDuties;
import kz.zhsr.app.dto.trip.TripFilter;
import kz.zhsr.app.dto.trip.TripReadiness;
import kz.zhsr.app.dto.trip.TripResponsibles;
import kz.zhsr.app.dto.trip.TripRow;
import kz.zhsr.core.constants.CrewDuty;
import kz.zhsr.core.constants.LocationType;
import kz.zhsr.core.constants.RoleType;
import kz.zhsr.core.constants.TrainWagonKind;
import kz.zhsr.core.constants.TripStatus;
import kz.zhsr.core.constants.WagonStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Рейс: создание (Ф-РЕЙ-01), правка (Ф-РЕЙ-07), отмена (Ф-РЕЙ-05), вагоны поезда и бригада (Ф-РЕЙ-02, Ф-РЕЙ-06),
 * отправление (Ф-РЕЙ-03) и прибытие (Ф-РЕЙ-04), готовность рейса по ролям (Ф-РЕЙ-09, {@link TripReadyService}).
 * <p>
 * Права: рейс создают, исправляют и отменяют планировщик вагонов и администратор. В рейсе в статусе «план»
 * начальника поезда и ПЭМ меняют планировщик вагонов и администратор, список проводников - планировщик проводников и
 * администратор. Распределение по вагонам - ответственные на рейс в журнале ответственных ({@link
 * TripResponsibleService}): в статусе «план» - план на рейс (планировщик проводников и начальник поезда этого рейса),
 * в статусе «выполняется» - факт (начальник поезда этого рейса); администратор - всегда. Отправление и прибытие
 * отмечает начальник поезда этого рейса. Администратор может всё. Смотреть формирование может тот, кому рейс виден в
 * списке рейсов. Вагоны поезда меняет {@link TrainService}.
 * <p>
 * Отправление и прибытие закрывают текущие записи журналов вагонов поезда и открывают новые в одной транзакции с кэшем
 * wagon_info. Записи, открытые отметкой, - текущие записи вагонов поезда с dbeg, равным времени отметки.
 */
@Service
public class TripService {

    // типы вагонов (wagon_type.code), для которых норма проводников не требуется
    public static final Set<String> NOT_PASSENGER = Set.of("RESTAURANT", "STAFF");

    static final List<Long> ACTIVE = List.of(TripStatus.PLANNED, TripStatus.IN_PROGRESS);

    /** Время в сообщении о занятости сотрудника. */
    private static final DateTimeFormatter BUSY_UNTIL =
            DateTimeFormatter.ofPattern("dd.MM HH:mm");

    /** Рейсы, которые занимают сотрудника: ещё не прибывшие и прибывшие - до фактического прибытия. */
    private static final List<Long> BUSY = List.of(TripStatus.PLANNED, TripStatus.IN_PROGRESS, TripStatus.DONE);

    /**
     * Атрибуты рейса.
     *
     * @param route     маршрут (route)
     * @param plannedDt плановое отправление, ISO с часовым поясом
     * @param train     поезд (train); null - поезд не назначен
     */
    public record TripBody(Long route, OffsetDateTime plannedDt, Long train) {
    }

    /**
     * Поездная бригада рейса.
     *
     * @param lnp           начальник поезда (usr.id); null - не назначен
     * @param pem           ПЭМ (usr.id); null - не назначен
     * @param lnpNotRequired начальник поезда не требуется: строка бригады без сотрудника; вместе с lnp не задаётся
     * @param pemNotRequired ПЭМ не требуется: строка бригады без сотрудника; вместе с pem не задаётся
     * @param conductors    проводники (usr.id); пусто - проводников нет
     */
    public record CrewBody(Long lnp, Long pem, boolean lnpNotRequired, boolean pemNotRequired,
                           List<Long> conductors) {
    }

    /**
     * Смена начальника поезда и ПЭМ.
     *
     * @param time время смены, ISO с часовым поясом; null - сейчас; у плана (рейс в статусе «план») не используется
     * @param lnp  начальник поезда после смены (usr.id); null - не назначен
     * @param pem  ПЭМ после смены (usr.id); null - не назначен
     */
    public record CrewDutiesBody(OffsetDateTime time, Long lnp, Long pem) {
    }

    /**
     * Отметка отправления или прибытия.
     *
     * @param time         фактическое время, ISO с часовым поясом; null - сейчас
     * @param responsibles ответственные за вагоны, сохранённые в окне отметки: записываются временем отметки у вагонов,
     *                     где отличаются от текущих; null - не менять. Исправление времени их не использует
     */
    public record MarkBody(OffsetDateTime time, List<TripResponsibleService.WagonUsrs> responsibles) {
    }

    /**
     * Ответственные за вагоны рейса (Ф-РЕЙ-08).
     *
     * @param layer  что меняется: TripResponsibleLayer.TRIP, AFTER или FACT; null - TRIP
     * @param time   время изменения факта, ISO с часовым поясом; null - сейчас; у плана не используется
     * @param wagons ответственные изменённых вагонов
     */
    public record ResponsiblesBody(Integer layer, OffsetDateTime time,
                                   List<TripResponsibleService.WagonUsrs> wagons) {
    }

    /**
     * Отметка готовности рейса ролью.
     *
     * @param role  роль (role_type) - одна из TripReadyRole.ORDER
     * @param ready true - отметить готовность, false - отменить отметку
     */
    public record ReadyBody(long role, boolean ready) {
    }

    private final Db db;
    private final CurrentUserService currentUserService;
    private final Visibility visibility;
    private final RouteService routeService;
    private final ListService listService;
    private final WagonJournal wagonJournal;
    private final TripResponsibleService tripResponsibleService;
    private final WagonRun wagonRun;
    private final TrainService trainService;
    private final TrainJournal trainJournal;
    private final RefResolver refResolver;
    private final SectionService sectionService;
    private final UsrLocationJournal usrLocationJournal;
    private final TripReadyService tripReadyService;
    private final OurOrganization ourOrganization;

    public TripService(Db db, CurrentUserService currentUserService, Visibility visibility, RouteService routeService,
                       ListService listService, WagonJournal wagonJournal,
                       TripResponsibleService tripResponsibleService,
                       WagonRun wagonRun, TrainService trainService, TrainJournal trainJournal,
                       RefResolver refResolver, SectionService sectionService,
                       UsrLocationJournal usrLocationJournal, TripReadyService tripReadyService,
                       OurOrganization ourOrganization) {
        this.db = db;
        this.ourOrganization = ourOrganization;
        this.tripReadyService = tripReadyService;
        this.currentUserService = currentUserService;
        this.visibility = visibility;
        this.routeService = routeService;
        this.sectionService = sectionService;
        this.usrLocationJournal = usrLocationJournal;
        this.listService = listService;
        this.wagonJournal = wagonJournal;
        this.tripResponsibleService = tripResponsibleService;
        this.wagonRun = wagonRun;
        this.trainService = trainService;
        this.trainJournal = trainJournal;
        this.refResolver = refResolver;
    }

    /**
     * Создать рейс в статусе «план» (Ф-РЕЙ-01). Создают планировщик вагонов и администратор. Новый рейс ждёт
     * формирования: сообщение в Telegram ({@link TripReadyService#created}).
     */
    @Transactional
    public TripRow create(TripBody body) throws Exception {
        requirePlanner();
        Map<String, Object> values = tripValues(body, null);
        values.put("trip_status_type", TripStatus.PLANNED);
        long id;
        try {
            id = db.insertRec("trip", values);
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        tripReadyService.created(id, currentUserService.get().id());
        return row(id);
    }

    /**
     * Удалить рейс (DELETE /trips/{id}): планировщик вагонов и администратор. Бригада рейса удаляется каскадом;
     * на рейс ссылаются вагоны, заявки, чек-листы... - удалить не даст внешний ключ (сообщение - FkMessages).
     */
    @Transactional
    public void delete(long id) throws Exception {
        requireTrip(id);
        requirePlanner();
        try {
            cancelResponsiblePlans(load(id));
            db.deleteRec("trip", id);
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
    }

    /**
     * Исправить маршрут, поезд и плановое отправление рейса в статусе «план» (Ф-РЕЙ-07). Исправляют планировщик
     * вагонов и администратор. Планы ответственных рейса - на рейс и после рейса - связаны с рейсом ссылкой: их
     * справочное начало переносится на новые плановые отправление и прибытие; при смене поезда они отменяются: бригада
     * остаётся без вагонов. Ожидающие планы прицепок и отцепок рейса при том же поезде и маршруте сдвигаются на столько
     * же, на сколько сдвинулось плановое отправление; при смене поезда или маршрута отменяются (cancelTripPlans).
     */
    @Transactional
    public TripRow update(long id, TripBody body) throws Exception {
        DbRec trip = requireTrip(id);
        requirePlanner();
        if (trip.getLong("trip_status_type") != TripStatus.PLANNED) {
            throw ApiException.conflict("Рейс исправляется только в статусе «План»");
        }
        Map<String, Object> values = tripValues(body, id);
        values.put("id", id);
        try {
            db.updateRec("trip", values);
            // планы прицепок и отцепок рейса: при том же поезде и маршруте - вслед за плановым отправлением, при смене
            // поезда или маршрута - отменяются
            Long oldTrain = trip.getLong("train");
            boolean sameRoute = trip.getLong("route").longValue() == body.route();
            if (oldTrain != null) {
                if (!oldTrain.equals(body.train()) || !sameRoute) {
                    trainService.cancelTripPlans(id, oldTrain);
                } else {
                    Duration shift = Duration.between(trip.getDateTimeTZ("planned_dt"), body.plannedDt());
                    if (!shift.isZero()) {
                        trainService.shiftTripPlans(id, oldTrain, shift);
                    }
                }
            }
            if (Objects.equals(trip.getLong("train"), body.train())) {
                tripResponsibleService.retimePlans(load(id));
            } else {
                tripResponsibleService.cancelPlans(id);
            }
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        evictCrew(load(id));
        return row(id);
    }

    /**
     * Отменить рейс в статусе «план» (Ф-РЕЙ-05): расположение вагонов не меняется. Отменяют планировщик вагонов и
     * администратор.
     */
    @Transactional
    public TripRow cancel(long id) throws Exception {
        DbRec trip = requireTrip(id);
        if (!isWagonPlanner(currentUserService.get())) {
            throw ApiException.forbidden("Рейс отменяет планировщик вагонов");
        }
        if (trip.getLong("trip_status_type") != TripStatus.PLANNED) {
            throw ApiException.conflict("Отменяется только рейс в статусе «План»");
        }
        cancelResponsiblePlans(load(id));
        db.updateRec("trip", Map.of("id", id, "trip_status_type", TripStatus.CANCELLED));
        evictCrew(load(id));
        return row(id);
    }

    /**
     * Рейс, вагоны поезда, бригада и прицепки и отцепки (GET /trips/{id}/crew).
     */
    public TripCrew crew(long id) throws Exception {
        requireReadable(id);
        return load(id);
    }

    /**
     * Проводники для набора в бригаду: узла станции отправления и уже назначенные. Занятый в пересекающемся по времени
     * рейсе - в списке с пометкой busy, этим рейсом и временем его прибытия; назначить его не даст requireFree. У
     * остальных - рейс, после которого они освободятся к отправлению, и время его прибытия.
     */
    public List<ConductorCandidate> conductorCandidates(long id) throws Exception {
        requireVisible(id);
        TripCrew crew = load(id);
        DbRec trip = tripRec(id);
        Map<String, Object> params = new HashMap<>();
        params.put("trip", id);
        params.put("staff", sectionService.staff(crew.getTrip().getDepartureStation()));
        params.put("duty", CrewDuty.CONDUCTOR);
        params.put("role", RoleType.CONDUCTOR);
        params.put("senior", CategoryCode.SENIOR);
        params.put("ourOrganization", ourOrganization.id());
        List<ConductorCandidate> candidates = db.loadSql(TripSql.conductorCandidates(), params,
                ConductorCandidate.class);
        if (candidates.isEmpty()) {
            return List.of();
        }
        Map<Long, List<DbRec>> others = otherTrips(candidates.stream().map(ConductorCandidate::getId).toList(), id);
        OffsetDateTime start = trip.getDateTimeTZ("planned_dt");
        OffsetDateTime end = trip.getDateTimeTZ("arrival");

        List<ConductorCandidate> res = new ArrayList<>();
        for (ConductorCandidate c : candidates) {
            long usr = c.getId();
            boolean assigned = crew.getCrew().stream()
                    .anyMatch(m -> m.getUsr().getId() == usr && m.getCrewDutyType() == CrewDuty.CONDUCTOR);
            List<DbRec> busy = others.getOrDefault(usr, List.of());
            // пересекающийся рейс, а если его нет - рейс, который закончится последним из тех, что идут до отправления
            DbRec before = null;
            boolean overlap = false;
            for (DbRec o : busy) {
                OffsetDateTime until = o.getDateTimeTZ("arrival");
                boolean cross = overlaps(o, start, end);
                if (cross && !overlap) {
                    overlap = true;
                    before = o;
                } else if (cross == overlap && (cross || !until.isAfter(start))
                        && (before == null || until.isAfter(before.getDateTimeTZ("arrival")))) {
                    before = o;
                }
            }
            c.setAssigned(assigned);
            c.setBusy(!assigned && overlap);
            if (before != null) {
                c.setBusyTrip(new TripRef(before.getLong("trip")));
                c.setBusyUntil(before.getDateTimeTZ("arrival"));
            }
            res.add(c);
        }
        refResolver.resolve(res);
        // кандидат сам является ссылкой, поэтому resolve не заходит в него: рейсы заполняются отдельно
        refResolver.resolve(res.stream().map(ConductorCandidate::getBusyTrip).filter(Objects::nonNull).toList());
        return res;
    }

    /**
     * Сотрудники для должности начальника поезда или ПЭМ: включённые, с такой ролью. Занятые в пересекающемся по
     * времени рейсе тоже в списке - с этим рейсом и временем, до которого заняты; назначить их не даст requireFree.
     */
    public List<StaffCandidate> staffCandidates(long id, long duty) throws Exception {
        requireVisible(id);
        List<StaffCandidate> staff = db.loadSql(TripSql.staffCandidates(), Map.of("role", roleOf(duty), "ourOrganization", ourOrganization.id()),
                StaffCandidate.class);
        if (staff.isEmpty()) {
            return List.of();
        }
        DbRec trip = tripRec(id);
        OffsetDateTime start = trip.getDateTimeTZ("planned_dt");
        OffsetDateTime end = trip.getDateTimeTZ("arrival");
        Map<Long, List<DbRec>> others = otherTrips(staff.stream().map(UserRef::getId).toList(), id);
        for (StaffCandidate c : staff) {
            others.getOrDefault(c.getId(), List.of()).stream()
                    .filter(o -> overlaps(o, start, end))
                    .max(Comparator.comparing(o -> o.getDateTimeTZ("arrival")))
                    .ifPresent(o -> {
                        c.setBusyTrip(new TripRef(o.getLong("trip")));
                        c.setBusyUntil(o.getDateTimeTZ("arrival"));
                    });
        }
        refResolver.resolve(staff);
        // кандидат сам является ссылкой, поэтому resolve не заходит в него: рейсы заполняются отдельно
        refResolver.resolve(staff.stream().map(StaffCandidate::getBusyTrip).filter(Objects::nonNull).toList());
        return staff;
    }

    /**
     * Поездная бригада рейса: начальник поезда, ПЭМ и проводники одной операцией. Начальника поезда и ПЭМ меняет
     * планировщик вагонов, проводников - планировщик проводников; то, что не изменилось, право не проверяет. Проводник,
     * которого нет в списке, уходит из бригады и из планов ответственных рейса; новые проводники - нераспределённые.
     */
    @Transactional
    public TripCrew setCrew(long id, CrewBody body) throws Exception {
        CurrentUser me = currentUserService.get();
        DbRec trip = requirePlanEdit(id, isWagonPlanner(me) || isCrewPlanner(me),
                "Поездную бригаду меняют планировщик вагонов и планировщик проводников");
        if ((body.lnp() != null && body.lnpNotRequired()) || (body.pem() != null && body.pemNotRequired())) {
            throw ApiException.badRequest("Сотрудник и отметка «не требуется» на одной должности не задаются вместе");
        }
        List<DbRec> crew = db.loadList("trip_crew", Map.of("trip", id));
        Set<Long> keep = new LinkedHashSet<>(body.conductors() == null ? List.of() : body.conductors());
        Set<Long> conductors = new HashSet<>();
        for (DbRec r : crew) {
            if (r.getLong("crew_duty_type") == CrewDuty.CONDUCTOR) {
                conductors.add(r.getLong("usr"));
            }
        }
        boolean dutiesChanged = dutyChanged(crew, CrewDuty.LNP, body.lnp(), body.lnpNotRequired())
                || dutyChanged(crew, CrewDuty.PEM, body.pem(), body.pemNotRequired());
        if (dutiesChanged && !isWagonPlanner(me)) {
            throw ApiException.forbidden("Начальника поезда и ПЭМ назначает планировщик вагонов");
        }
        if (!conductors.equals(keep) && !isCrewPlanner(me)) {
            throw ApiException.forbidden("Проводников рейса набирает планировщик проводников");
        }
        Set<Long> removed = new HashSet<>();
        Set<Long> changed = new HashSet<>();
        try {
            // сначала уходят снятые проводники: сотрудник может перейти из проводников в начальники поезда или ПЭМ
            for (DbRec r : crew) {
                if (r.getLong("crew_duty_type") != CrewDuty.CONDUCTOR) {
                    continue;
                }
                long usr = r.getLong("usr");
                if (!keep.contains(usr)) {
                    db.deleteRec("trip_crew", r.getLong("id"));
                    removed.add(usr);
                    changed.add(usr);
                }
            }
            changed.addAll(applyDuty(trip, CrewDuty.LNP, body.lnp(), body.lnpNotRequired(), removed));
            changed.addAll(applyDuty(trip, CrewDuty.PEM, body.pem(), body.pemNotRequired(), removed));
            for (long usr : keep) {
                if (conductors.contains(usr)) {
                    continue;
                }
                requireRole(usr, RoleType.CONDUCTOR);
                requireFree(trip, usr);
                db.insertRec("trip_crew", Map.of("trip", id, "usr", usr, "crew_duty_type", CrewDuty.CONDUCTOR));
                changed.add(usr);
            }
            keepStillInCrew(id, removed);
            tripResponsibleService.dropFromPlans(load(id), removed);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        changed.forEach(currentUserService::evict);
        return load(id);
    }

    /** Из removed убираются сотрудники, у которых в бригаде рейса осталась другая должность: из планов они не уходят. */
    private void keepStillInCrew(long id, Set<Long> removed) throws Exception {
        for (Iterator<Long> it = removed.iterator(); it.hasNext(); ) {
            if (!db.loadList("trip_crew", Map.of("trip", id, "usr", it.next())).isEmpty()) {
                it.remove();
            }
        }
    }

    /** Должности, которые меняет {@link #saveCrewDuties}: начальник поезда и ПЭМ. */
    private static final List<Long> DUTIES = List.of(CrewDuty.LNP, CrewDuty.PEM);

    /**
     * Начальник поезда и ПЭМ рейса и кем их можно заменить (GET /trips/{id}/crew-duties): сотрудники с ролью
     * начальника поезда или ПЭМ; занятые в пересекающемся по времени рейсе - с пометкой.
     */
    public TripCrewDuties crewDuties(long id) throws Exception {
        requireReadable(id);
        CurrentUser me = currentUserService.get();
        DbRec trip = tripRec(id);
        TripCrewDuties res = new TripCrewDuties();
        res.setTrip(id);
        long status = trip.getLong("trip_status_type");
        res.setTripStatusType(status);
        res.setPlan(status == TripStatus.PLANNED);
        res.setPlannedDt(trip.getDateTimeTZ("planned_dt"));
        res.setDepartedDt(trip.getDateTimeTZ("departed_dt"));
        res.setArrivedDt(trip.getDateTimeTZ("arrived_dt"));
        res.setReadonlyReason(crewDutiesReadonly(id, me, status));

        Map<Long, DbRec> current = new HashMap<>();
        List<DbRec> dutyRows = db.loadSql(TripSql.dutyRows(), Map.of("trip", id, "duties", DUTIES));
        res.setLastChangeDt(lastChange(dutyRows, trip));
        for (DbRec r : dutyRows) {
            if (isCurrentRow(r, trip)) {
                current.put(r.getLong("crew_duty_type"), r);
            }
        }
        List<TripCrewDuties.Duty> duties = new ArrayList<>();
        for (long duty : DUTIES) {
            TripCrewDuties.Duty d = new TripCrewDuties.Duty();
            d.setCrewDutyType(duty);
            DbRec r = current.get(duty);
            d.setUsr(r == null || r.getLong("usr") == null ? null : new UserRef(r.getLong("usr")));
            d.setNotRequired(r != null && r.getLong("usr") == null);
            d.setDbeg(r == null ? null : r.getDateTimeTZ("dbeg"));
            duties.add(d);
        }
        res.setDuties(duties);

        TripCrew view = load(id);
        res.setStations(view.getTrip().getStops());
        res.setStopTimes(view.getTrip().getStopTimes());
        Map<Long, List<Long>> crewDuty = new HashMap<>();
        for (TripCrew.Member m : view.getCrew()) {
            crewDuty.computeIfAbsent(m.getUsr().getId(), k -> new ArrayList<>()).add(m.getCrewDutyType());
        }
        // вся бригада рейса: проводник без роли виден, но назначить его нельзя
        List<Long> held = new ArrayList<>(crewDuty.keySet());
        List<CrewDutyCandidate> staff = db.loadSql(TripSql.dutyCandidates(),
                Map.of("current", held, "ourOrganization", ourOrganization.id()), CrewDutyCandidate.class);
        // кто сейчас в узле каждой станции рейса (фактическое расположение): смена идёт в рейсе, станцию выбирают из остановок
        Map<Long, Set<Long>> stationStaff = new LinkedHashMap<>();
        for (Long station : res.getStations()) {
            stationStaff.put(station, new HashSet<>(sectionService.staff(station)));
        }
        OffsetDateTime start = trip.getDateTimeTZ("planned_dt");
        OffsetDateTime end = trip.getDateTimeTZ("arrival");
        Map<Long, List<DbRec>> others = staff.isEmpty() ? Map.of()
                : otherTrips(staff.stream().map(UserRef::getId).toList(), id);
        Map<Long, List<Long>> roles = new HashMap<>();
        if (!staff.isEmpty()) {
            for (DbRec r : db.loadList("usr_role", Map.of("usr", staff.stream().map(UserRef::getId).toList()))) {
                roles.computeIfAbsent(r.getLong("usr"), k -> new ArrayList<>()).add(r.getLong("role_type"));
            }
        }
        for (CrewDutyCandidate c : staff) {
            c.setRoles(roles.getOrDefault(c.getId(), List.of()));
            c.setCrewDutyTypes(crewDuty.getOrDefault(c.getId(), List.of()));
            c.setDepotStations(res.getStations().stream()
                    .filter(s -> stationStaff.get(s).contains(c.getId())).toList());
            others.getOrDefault(c.getId(), List.of()).stream()
                    .filter(o -> overlaps(o, start, end))
                    .max(Comparator.comparing(o -> o.getDateTimeTZ("arrival")))
                    .ifPresent(o -> {
                        c.setBusyTrip(new TripRef(o.getLong("trip")));
                        c.setBusyUntil(o.getDateTimeTZ("arrival"));
                    });
        }
        refResolver.resolve(staff);
        refResolver.resolve(res.getDuties().stream().map(TripCrewDuties.Duty::getUsr).filter(Objects::nonNull)
                .toList());
        refResolver.resolve(staff.stream().map(CrewDutyCandidate::getBusyTrip).filter(Objects::nonNull).toList());
        res.setCandidates(staff);
        return res;
    }

    /**
     * Время последней смены начальника поезда или ПЭМ после отправления: открытие строки позже отправления или закрытие
     * строки не прибытием рейса; null - смен не было.
     */
    private static OffsetDateTime lastChange(List<DbRec> rows, DbRec trip) {
        OffsetDateTime departed = trip.getDateTimeTZ("departed_dt");
        OffsetDateTime arrived = trip.getDateTimeTZ("arrived_dt");
        OffsetDateTime last = null;
        for (DbRec r : rows) {
            OffsetDateTime dbeg = r.getDateTimeTZ("dbeg");
            OffsetDateTime dend = r.getDateTimeTZ("dend");
            for (OffsetDateTime t : new OffsetDateTime[]{
                    dbeg != null && departed != null && dbeg.isAfter(departed) ? dbeg : null,
                    dend != null && (arrived == null || !dend.isEqual(arrived)) ? dend : null}) {
                if (t != null && (last == null || t.isAfter(last))) {
                    last = t;
                }
            }
        }
        return last;
    }

    /** Строка бригады действует: не закрыта, а в прибывшем рейсе закрыта прибытием (не сменой). */
    private static boolean isCurrentRow(DbRec row, DbRec trip) {
        OffsetDateTime dend = row.getDateTimeTZ("dend");
        OffsetDateTime arrived = trip.getDateTimeTZ("arrived_dt");
        return dend == null || (arrived != null && dend.isEqual(arrived));
    }

    /** Почему пользователь не может менять начальника поезда и ПЭМ; может - null. */
    private String crewDutiesReadonly(long id, CurrentUser me, long status) throws Exception {
        if (!isWagonPlanner(me) && !wasChief(id, me)) {
            return "Начальника поезда и ПЭМ меняют начальник поезда рейса, в том числе бывший, и планировщик вагонов";
        }
        if (status == TripStatus.CANCELLED) {
            return "Рейс отменён";
        }
        return null;
    }

    /**
     * Заменить или снять начальника поезда и ПЭМ (PUT /trips/{id}/crew-duties). Рейс в статусе «план» - план: строки
     * бригады заменяются, смена действует с планового отправления. Отправившийся рейс - факт: сменённый закрывается
     * временем смены (dend), новый открывается им (dbeg); снять без замены - закрыть. Время смены - не в будущем, не
     * раньше отправления и не позже прибытия. Меняют начальник поезда этого рейса, планировщик вагонов и
     * администратор. Новый сотрудник - с ролью должности и свободный в рейсе, пересекающемся по времени.
     */
    @Transactional
    public TripCrewDuties saveCrewDuties(long id, CrewDutiesBody body) throws Exception {
        CurrentUser me = currentUserService.get();
        requireTrip(id);
        DbRec trip = tripRec(id);
        long status = trip.getLong("trip_status_type");
        String reason = crewDutiesReadonly(id, me, status);
        if (reason != null) {
            throw ApiException.forbidden(reason);
        }
        boolean fact = status != TripStatus.PLANNED;
        OffsetDateTime time = fact ? ActTime.check(body.time()) : null;
        OffsetDateTime arrived = trip.getDateTimeTZ("arrived_dt");
        if (fact && !time.isAfter(trip.getDateTimeTZ("departed_dt"))) {
            throw ApiException.badRequest("Время смены должно быть позже отправления рейса");
        }
        if (fact && arrived != null && !time.isBefore(arrived)) {
            throw ApiException.badRequest("Время смены должно быть раньше прибытия рейса");
        }
        Map<Long, Long> wanted = new HashMap<>();
        wanted.put(CrewDuty.LNP, body.lnp());
        wanted.put(CrewDuty.PEM, body.pem());
        List<DbRec> rows = db.loadSql(TripSql.dutyRows(), Map.of("trip", id, "duties", DUTIES));
        Set<Long> removed = new HashSet<>();
        Set<Long> changed = new HashSet<>();
        List<Long> toAssign = new ArrayList<>();
        try {
            // сначала уходят прежние: сотрудник может перейти с должности на другую
            for (long duty : DUTIES) {
                DbRec current = rows.stream()
                        .filter(r -> r.getLong("crew_duty_type") == duty && isCurrentRow(r, trip)).findFirst()
                        .orElse(null);
                Long user = wanted.get(duty);
                if (current != null && Objects.equals(current.getLong("usr"), user)) {
                    continue;
                }
                if (current == null && user == null) {
                    continue;
                }
                if (fact) {
                    requireAfterDuty(duty, current, rows, time);
                }
                if (current != null) {
                    if (fact) {
                        db.updateRec("trip_crew", Map.of("id", current.getLong("id"), "dend", time));
                    } else {
                        db.deleteRec("trip_crew", current.getLong("id"));
                    }
                    addUsr(removed, current);
                    addUsr(changed, current);
                }
                if (user != null) {
                    toAssign.add(duty);
                }
            }
            for (long duty : toAssign) {
                long user = wanted.get(duty);
                requireFree(trip, user);
                Map<String, Object> rec = new HashMap<>();
                rec.put("trip", id);
                rec.put("usr", user);
                rec.put("crew_duty_type", duty);
                if (fact) {
                    rec.put("dbeg", time);
                    rec.put("dend", arrived);
                }
                db.insertRec("trip_crew", rec);
                removed.remove(user);
                changed.add(user);
                if (fact && status == TripStatus.IN_PROGRESS) {
                    usrLocationJournal.move(List.of(user), time, LocationType.TRIP, null, id);
                }
            }
            for (Iterator<Long> it = removed.iterator(); it.hasNext(); ) {
                if (isCurrentMember(id, it.next(), tripRec(id))) {
                    it.remove();
                }
            }
            tripResponsibleService.dropFromPlans(load(id), removed);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        changed.forEach(currentUserService::evict);
        return crewDuties(id);
    }

    /**
     * Отменить последнюю смену начальника поезда или ПЭМ после отправления (DELETE /trips/{id}/crew-duties): строки,
     * открытые этой сменой, удаляются, строки, закрытые ею, открываются снова; расположение вновь назначенного
     * возвращается. Смена - всё, что записано одним временем (начальник поезда и ПЭМ вместе). Права и статус - как у
     * {@link #saveCrewDuties}; исправить ошибочную смену - отменить и записать верную.
     */
    @Transactional
    public TripCrewDuties cancelCrewDutiesChange(long id) throws Exception {
        CurrentUser me = currentUserService.get();
        requireTrip(id);
        DbRec trip = tripRec(id);
        long status = trip.getLong("trip_status_type");
        String reason = crewDutiesReadonly(id, me, status);
        if (reason != null) {
            throw ApiException.forbidden(reason);
        }
        List<DbRec> rows = db.loadSql(TripSql.dutyRows(), Map.of("trip", id, "duties", DUTIES));
        OffsetDateTime last = status == TripStatus.PLANNED ? null : lastChange(rows, trip);
        if (last == null) {
            throw ApiException.conflict("Смен начальника поезда и ПЭМ после отправления не было");
        }
        OffsetDateTime arrived = trip.getDateTimeTZ("arrived_dt");
        Set<Long> changed = new HashSet<>();
        try {
            for (DbRec r : rows) {
                if (r.getDateTimeTZ("dbeg") != null && r.getDateTimeTZ("dbeg").isEqual(last)) {
                    db.deleteRec("trip_crew", r.getLong("id"));
                    addUsr(changed, r);
                }
            }
            for (DbRec r : rows) {
                if (r.getDateTimeTZ("dend") != null && r.getDateTimeTZ("dend").isEqual(last)) {
                    Map<String, Object> values = new HashMap<>();
                    values.put("id", r.getLong("id"));
                    values.put("dend", arrived);
                    db.updateRec("trip_crew", values);
                    addUsr(changed, r);
                }
            }
            if (status == TripStatus.IN_PROGRESS) {
                usrLocationJournal.undo(new ArrayList<>(changed), last);
            }
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        changed.forEach(currentUserService::evict);
        return crewDuties(id);
    }

    /**
     * Время смены позже начала дежурства сменяемого, а на свободную должность - позже окончания прежнего дежурства.
     */
    private static void requireAfterDuty(long duty, DbRec current, List<DbRec> rows, OffsetDateTime time) {
        OffsetDateTime floor = null;
        for (DbRec r : rows) {
            if (r.getLong("crew_duty_type") != duty) {
                continue;
            }
            OffsetDateTime edge = current != null && Objects.equals(r.getLong("id"), current.getLong("id"))
                    ? r.getDateTimeTZ("dbeg") : r.getDateTimeTZ("dend");
            if (edge != null && (floor == null || edge.isAfter(floor))) {
                floor = edge;
            }
        }
        if (floor != null && !time.isAfter(floor)) {
            throw ApiException.badRequest("Время смены должно быть позже предыдущей смены или начала дежурства");
        }
    }

    /** Сотрудник сейчас в бригаде рейса: есть действующая строка с любой должностью. */
    private boolean isCurrentMember(long id, long usr, DbRec trip) throws Exception {
        for (DbRec r : db.loadList("trip_crew", Map.of("trip", id, "usr", usr))) {
            if (isCurrentRow(r, trip)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Должность duty в бригаде crew изменится: сотрудник другой или отметка «не требуется» другая. Строка должности
     * без сотрудника - «не требуется».
     */
    private static boolean dutyChanged(List<DbRec> crew, long duty, Long user, boolean notRequired) {
        DbRec row = crew.stream().filter(r -> r.getLong("crew_duty_type") == duty).findFirst().orElse(null);
        Long current = row == null ? null : row.getLong("usr");
        return !Objects.equals(current, user) || (row != null && current == null) != notRequired;
    }

    /** Сотрудник строки бригады попадает в set, если он указан: у строки «не требуется» сотрудника нет. */
    private static void addUsr(Set<Long> set, DbRec row) {
        Long usr = row.getLong("usr");
        if (usr != null) {
            set.add(usr);
        }
    }

    /**
     * Назначить на должность начальника поезда или ПЭМ сотрудника user (null - снять с должности) без проверки прав;
     * notRequired - записать должность строкой без сотрудника («не требуется»). Снятый с должности попадает в removed -
     * его убирают из планов ответственных.
     *
     * @return сотрудники, чьё дежурство изменилось
     */
    private Set<Long> applyDuty(DbRec trip, long duty, Long user, boolean notRequired, Set<Long> removed)
            throws Exception {
        long id = trip.getLong("id");
        DbRec current = db.loadRec("trip_crew", Map.of("trip", id, "crew_duty_type", duty));
        if (current != null && !dutyChanged(List.of(current), duty, user, notRequired)) {
            return Set.of();
        }
        Set<Long> changed = new HashSet<>();
        if (current != null) {
            db.deleteRec("trip_crew", current.getLong("id"));
            addUsr(removed, current);
            addUsr(changed, current);
        }
        if (user != null) {
            requireOurs(user);
            requireFree(trip, user);
            db.insertRec("trip_crew", Map.of("trip", id, "usr", user, "crew_duty_type", duty));
            removed.remove(user);
            changed.add(user);
        } else if (notRequired) {
            db.insertRec("trip_crew", Map.of("trip", id, "crew_duty_type", duty));
        }
        return changed;
    }

    /**
     * Отметить отправление (Ф-РЕЙ-03): рейс - «выполняется», вагоны поезда - «в рейсе» и «в пути», бригада заступает
     * на дежурство. Отработка плана ответственных на рейс: ответственные вагонов временем отправления - по плану или
     * по правке в окне отправления, вагон без плана - без ответственных; план - «отработан».
     */
    @Transactional
    public TripCrew depart(long id, MarkBody body) throws Exception {
        CurrentUser me = currentUserService.get();
        DbRec trip = requireTrip(id);
        requireChief(id, me, "Отправление отмечает начальник поезда этого рейса");
        if (trip.getLong("trip_status_type") != TripStatus.PLANNED) {
            throw ApiException.conflict("Отправление отмечается только у рейса в статусе «План»");
        }
        requireReady(id);
        TripCrew crew = load(id);

        OffsetDateTime time = body.time() == null ? OffsetDateTime.now() : body.time();
        if (time.isAfter(OffsetDateTime.now())) {
            throw ApiException.badRequest("Укажите время не позже текущего");
        }
        OffsetDateTime lastFact = trainJournal.lastFact(crew.getTrip().getTrain().getId());
        if (lastFact != null && !time.isAfter(lastFact)) {
            throw ApiException.badRequest("Отправление должно быть позже последней прицепки или отцепки поезда");
        }
        db.updateRec("trip", Map.of("id", id, "trip_status_type", TripStatus.IN_PROGRESS, "departed_dt", time,
                "departed_by_usr", me.id(), "departure_marked_dt", OffsetDateTime.now()));
        for (TripCrew.Wagon w : crew.getWagons()) {
            if (w.isRiding()) {
                wagonJournal.moveKeepResponsible(w.getWagon(), time, LocationType.TRIP, null, id,
                        WagonStatus.IN_TRIP);
            }
        }
        db.updateRec("trip_crew", Map.of("dbeg", time), nullParam("trip", id, "dbeg"));
        usrLocationJournal.move(crewUsrs(id), time, LocationType.TRIP, null, id);
        tripResponsibleService.markDeparture(load(id), time, body.responsibles());
        evictCrew(crew);
        return load(id);
    }

    /**
     * Отметить прибытие (Ф-РЕЙ-04): рейс - «выполнен», вагоны, которые едут в поезде, - на станции прибытия и «в
     * простое»; отработка плана ответственных после рейса: ответственные временем прибытия - по плану или по правке в
     * окне прибытия, вагон без плана и правки не меняется; вносятся участки пробега, бригада заканчивает дежурство.
     * Вагоны остаются в поезде. Вагоны, отцепленные в пути, не меняются.
     */
    @Transactional
    public TripCrew arrive(long id, MarkBody body) throws Exception {
        CurrentUser me = currentUserService.get();
        DbRec trip = requireTrip(id);
        requireChief(id, me, "Прибытие отмечает начальник поезда этого рейса");
        if (trip.getLong("trip_status_type") != TripStatus.IN_PROGRESS) {
            throw ApiException.conflict("Прибытие отмечается только у рейса в статусе «Выполняется»");
        }
        OffsetDateTime time = body.time() == null ? OffsetDateTime.now() : body.time();
        if (time.isAfter(OffsetDateTime.now())) {
            throw ApiException.badRequest("Укажите время не позже текущего");
        }
        OffsetDateTime departed = trip.getDateTimeTZ("departed_dt");
        if (departed != null && !time.isAfter(departed)) {
            throw ApiException.badRequest("Прибытие должно быть позже отправления");
        }
        TripCrew crew = load(id);
        if (crew.getChanges().stream().anyMatch(c -> c.getKind() == TrainWagonKind.PLAN)) {
            throw ApiException.conflict("Отметьте или отмените плановые прицепки и отцепки рейса");
        }
        Long station = crew.getTrip().getArrivalStation();
        if (station == null) {
            throw ApiException.conflict("У маршрута рейса нет станции прибытия");
        }

        db.updateRec("trip", Map.of("id", id, "trip_status_type", TripStatus.DONE, "arrived_dt", time,
                "arrived_by_usr", me.id(), "arrival_marked_dt", OffsetDateTime.now()));
        for (TripCrew.Wagon w : crew.getWagons()) {
            if (!w.isRiding()) {
                continue;
            }
            wagonJournal.moveKeepResponsible(w.getWagon(), time, LocationType.STATION, station, null,
                    WagonStatus.IN_IDLE);
            Long attach = trainJournal.attachOf(crew.getTrip().getTrain().getId(), w.getWagon(), time);
            if (attach != null) {
                wagonRun.addSegment(id, attach, null);
            }
        }
        db.updateRec("trip_crew", Map.of("dend", time), nullParam("trip", id, "dend"));
        usrLocationJournal.arrive(crewUsrs(id), time, station);
        tripResponsibleService.markArrival(load(id), time, body.responsibles());
        evictCrew(crew);
        return load(id);
    }

    /**
     * Ответственные за вагоны рейса (GET /trips/{id}/responsibles, Ф-РЕЙ-08): вагоны поезда рейса, их ответственные
     * слоя layer и кого можно назначить; readonlyReason - почему сотрудник не может менять.
     *
     * @param layer TripResponsibleLayer; null - TRIP
     */
    public TripResponsibles responsibles(long id, Integer layer) throws Exception {
        CurrentUser me = currentUserService.get();
        requireReadable(id);
        return tripResponsibleService.view(load(id), layerOf(layer), responsiblesReadonly(id, me));
    }

    /**
     * Сменить ответственных за вагоны рейса (POST /trips/{id}/responsibles, Ф-РЕЙ-08) у вагонов, где состав отличается
     * от показанного: план на рейс (до отправления) и план после рейса - планом, ответственных на рейс в пути и после
     * прибытия - фактом одним временем. Меняют начальник поезда рейса, планировщики вагонов и проводников,
     * администратор.
     *
     * @throws ApiException 403 - нет права; 409 - слой не меняется в этом статусе рейса; 400 - время, вагон или
     *                      сотрудник неверны
     */
    @Transactional
    public TripResponsibles saveResponsibles(long id, ResponsiblesBody body) throws Exception {
        CurrentUser me = currentUserService.get();
        requireTrip(id);
        String reason = responsiblesReadonly(id, me);
        if (reason != null) {
            throw ApiException.forbidden(reason);
        }
        int layer = layerOf(body.layer());
        TripCrew crew = load(id);
        boolean fact = layer == TripResponsibleLayer.FACT
                || (layer == TripResponsibleLayer.TRIP && crew.getTrip().getTripStatusType() != TripStatus.PLANNED);
        OffsetDateTime time = fact ? ActTime.check(body.time()) : null;
        tripResponsibleService.save(crew, layer, time, body.wagons());
        evictCrew(crew);
        return tripResponsibleService.view(load(id), layer, null);
    }

    /** Почему сотрудник не может менять ответственных за вагоны рейса; может - null. Статус рейса - отдельно. */
    private String responsiblesReadonly(long id, CurrentUser me) throws Exception {
        boolean allowed = me.hasRole(RoleType.ADMIN) || me.hasRole(RoleType.WAGON_PLANNER)
                || me.hasRole(RoleType.CREW_PLANNER) || isChief(id, me);
        return allowed ? null : "Ответственных за вагоны меняют начальник поезда рейса и планировщики";
    }

    private static int layerOf(Integer layer) {
        if (layer == null) {
            return TripResponsibleLayer.TRIP;
        }
        if (layer != TripResponsibleLayer.TRIP && layer != TripResponsibleLayer.AFTER
                && layer != TripResponsibleLayer.ARRIVAL && layer != TripResponsibleLayer.FACT) {
            throw ApiException.badRequest("Неизвестный слой ответственных: " + layer
                    + "; сервер, возможно, не обновлён");
        }
        return layer;
    }

    /** Сколько после отметки отправления или прибытия её можно исправить или отменить. */
    public static final Duration MARK_EDIT_PERIOD = Duration.ofMinutes(10);

    /** Отметка отправления или прибытия: колонки рейса, статус рейса с отметкой и без неё. */
    private enum Mark {
        DEPART("departed_dt", "departed_by_usr", "departure_marked_dt", "dbeg", TripStatus.IN_PROGRESS,
                TripStatus.PLANNED, WagonResponsibleTripPoint.DEPARTURE, "отправления"),
        ARRIVE("arrived_dt", "arrived_by_usr", "arrival_marked_dt", "dend", TripStatus.DONE,
                TripStatus.IN_PROGRESS, WagonResponsibleTripPoint.ARRIVAL, "прибытия");

        final String time;
        final String by;
        final String marked;
        /** колонка trip_crew, которую ставит отметка */
        final String crewColumn;
        final long status;
        final long statusBefore;
        /** стадия рейса в журнале ответственных: WagonResponsibleTripPoint */
        final int point;
        final String text;

        Mark(String time, String by, String marked, String crewColumn, long status, long statusBefore, int point,
             String text) {
            this.time = time;
            this.by = by;
            this.marked = marked;
            this.crewColumn = crewColumn;
            this.status = status;
            this.statusBefore = statusBefore;
            this.point = point;
            this.text = text;
        }
    }

    /**
     * Исправить время отправления (Ф-РЕЙ-03): в течение {@link #MARK_EDIT_PERIOD} после отметки, начальник поезда
     * рейса. Новое время - раньше первого изменения вагонов после отправления (отцепки, прицепки, передачи).
     */
    @Transactional
    public TripCrew retimeDeparture(long id, MarkBody body) throws Exception {
        return retime(id, body, Mark.DEPART);
    }

    /** Исправить время прибытия (Ф-РЕЙ-04): как {@link #retimeDeparture}; прибытие - позже отправления. */
    @Transactional
    public TripCrew retimeArrival(long id, MarkBody body) throws Exception {
        return retime(id, body, Mark.ARRIVE);
    }

    /**
     * Отменить отправление (Ф-РЕЙ-03): в течение {@link #MARK_EDIT_PERIOD} после отметки, начальник поезда рейса.
     * Рейс - снова «план», записи журналов вагонов, открытые отправлением, удаляются, бригада снова не на дежурстве,
     * план ответственных на рейс - снова «ожидает». Если после отправления были изменения (отцепка, прицепка, передача,
     * смена ответственных), отмены нет.
     */
    @Transactional
    public TripCrew cancelDeparture(long id) throws Exception {
        return cancel(id, Mark.DEPART);
    }

    /**
     * Отменить прибытие (Ф-РЕЙ-04): как {@link #cancelDeparture}; рейс - снова «выполняется», план ответственных после
     * рейса - снова «ожидает».
     */
    @Transactional
    public TripCrew cancelArrival(long id) throws Exception {
        return cancel(id, Mark.ARRIVE);
    }

    private TripCrew retime(long id, MarkBody body, Mark mark) throws Exception {
        DbRec trip = requireMarkEditable(id, mark);
        OffsetDateTime time = body.time();
        if (time == null || time.isAfter(OffsetDateTime.now())) {
            throw ApiException.badRequest("Укажите время не позже текущего");
        }
        OffsetDateTime departed = trip.getDateTimeTZ("departed_dt");
        if (mark == Mark.ARRIVE && !time.isAfter(departed)) {
            throw ApiException.badRequest("Прибытие должно быть позже отправления");
        }
        DbRec change = changeAfter(id, trip, mark);
        if (change != null && !time.isBefore(change.getDateTimeTZ("dbeg"))) {
            throw ApiException.badRequest("Время должно быть раньше изменения «" + change.getString("number")
                    + "» после отметки");
        }
        if (mark == Mark.DEPART) {
            DbRec crewChange = crewChangeAfterDeparture(id, trip);
            if (crewChange != null && !time.isBefore(crewChange.getDateTimeTZ("dbeg"))) {
                throw ApiException.badRequest("Время должно быть раньше смены начальника поезда или ПЭМ после отправления");
            }
        }
        OffsetDateTime since = trip.getDateTimeTZ(mark.time);
        for (WagonJournal.Opened opened : opened(trip, mark)) {
            wagonJournal.retime(opened, time);
        }
        tripResponsibleService.retimeMarks(id, mark.point, trainWagons(trip), since, time);
        db.updateRec("trip_crew", Map.of(mark.crewColumn, time), Map.of("trip", id, mark.crewColumn, since));
        usrLocationJournal.retime(crewUsrs(id), since, time);
        db.updateRec("trip", Map.of("id", id, mark.time, time));
        evictCrew(load(id));
        return load(id);
    }

    private TripCrew cancel(long id, Mark mark) throws Exception {
        DbRec trip = requireMarkEditable(id, mark);
        DbRec change = changeAfter(id, trip, mark);
        if (change != null) {
            throw ApiException.conflict("После отметки " + mark.text + " были изменения («" + change.getString("number")
                    + "»: отцепка, прицепка, порядок и нумерация вагонов, передача или смена ответственных) - сначала отмените их");
        }
        if (mark == Mark.DEPART && crewChangeAfterDeparture(id, trip) != null) {
            throw ApiException.conflict("После отправления менялись начальник поезда или ПЭМ - сначала отмените эти смены");
        }
        OffsetDateTime since = trip.getDateTimeTZ(mark.time);
        if (mark == Mark.ARRIVE) {
            // отмена прибытия снимает участки пробега, внесённые прибытием: у вагонов, которые остались в поезде
            long train = trip.getLong("train");
            Map<String, Object> open = nullParam("train", train, "dend");
            open.put("kind", TrainWagonKind.FACT);
            for (DbRec row : db.loadList("train_wagon", open)) {
                Long attach = trainJournal.attachOf(train, row.getLong("wagon"), since);
                if (attach != null) {
                    wagonRun.removeSegment(id, attach);
                }
            }
        }
        for (WagonJournal.Opened opened : opened(trip, mark)) {
            wagonJournal.undo(opened);
        }
        // отработка плана ответственных отменяется: факты отметки удаляются, план - снова «ожидает»
        tripResponsibleService.unmark(id, mark.point, trainWagons(trip), since);
        Map<String, Object> crewValues = new HashMap<>();
        crewValues.put(mark.crewColumn, null);
        db.updateRec("trip_crew", crewValues, Map.of("trip", id, mark.crewColumn, since));
        usrLocationJournal.undo(crewUsrs(id), since);
        Map<String, Object> values = new HashMap<>();
        values.put("id", id);
        values.put("trip_status_type", mark.statusBefore);
        values.put(mark.time, null);
        values.put(mark.by, null);
        values.put(mark.marked, null);
        db.updateRec("trip", values);
        evictCrew(load(id));
        return load(id);
    }

    /** Сотрудники бригады рейса: все строки бригады, в том числе у отправленного и прибывшего рейса. */
    private List<Long> crewUsrs(long trip) throws Exception {
        return db.loadList("trip_crew", Map.of("trip", trip)).stream()
                .map(r -> r.getLong("usr")).filter(Objects::nonNull).distinct().toList();
    }

    /**
     * Записи журналов, открытые отметкой: текущие записи вагонов поезда с началом во время отметки. Отправление открыло
     * расположение «в рейсе» этого рейса, прибытие - расположение на станции.
     */
    private List<WagonJournal.Opened> opened(DbRec trip, Mark mark) throws Exception {
        OffsetDateTime since = trip.getDateTimeTZ(mark.time);
        List<Long> wagons = db.loadList("train_wagon", Map.of("train", trip.getLong("train"),
                        "kind", TrainWagonKind.FACT)).stream()
                .map(r -> r.getLong("wagon")).distinct().toList();
        List<WagonJournal.Opened> res = new ArrayList<>();
        if (wagons.isEmpty()) {
            return res;
        }
        Map<String, Object> params = new HashMap<>();
        params.put("wagon", wagons);
        params.put("dbeg", since);
        if (mark == Mark.DEPART) {
            params.put("trip", trip.getLong("id"));
        } else {
            params.put("location_type", LocationType.STATION);
        }
        Map<Long, DbRec> statuses = UtDb.collectGroupBy_record(db.loadList("wagon_status",
                Map.of("wagon", wagons, "dbeg", since)), "wagon");
        for (DbRec location : db.loadList("wagon_location", params)) {
            long wagon = location.getLong("wagon");
            DbRec status = statuses.get(wagon);
            if (status == null) {
                continue;
            }
            res.add(new WagonJournal.Opened(location.getLong("id"), status.getLong("id"), null));
        }
        return res;
    }

    /**
     * Рейс, отметку которого можно исправить или отменить: начальник поезда рейса (или администратор), отметка есть и
     * внесена не раньше {@link #MARK_EDIT_PERIOD} назад.
     */
    private DbRec requireMarkEditable(long id, Mark mark) throws Exception {
        CurrentUser me = currentUserService.get();
        DbRec trip = requireTrip(id);
        requireChief(id, me, "Исправляет и отменяет отметку " + mark.text + " начальник поезда этого рейса");
        OffsetDateTime marked = trip.getDateTimeTZ(mark.marked);
        if (trip.getLong("trip_status_type") != mark.status || marked == null) {
            throw ApiException.conflict("Отметки " + mark.text + " нет");
        }
        if (OffsetDateTime.now().isAfter(marked.plus(MARK_EDIT_PERIOD))) {
            throw ApiException.conflict("Исправить или отменить отметку можно в течение 10 минут после неё");
        }
        return trip;
    }

    /** Первое изменение после отметки; нет - null. */
    private DbRec changeAfter(long id, DbRec trip, Mark mark) throws Exception {
        return db.loadSqlRec(TripSql.changesAfter(), Map.of("train", trip.getLong("train"),
                "since", trip.getDateTimeTZ(mark.time), "fact", WagonResponsibleKind.FACT,
                "trainFact", TrainWagonKind.FACT));
    }

    /** Первая смена начальника поезда или ПЭМ после отправления: строка бригады, открытая позже отправления. */
    private DbRec crewChangeAfterDeparture(long id, DbRec trip) throws Exception {
        return db.loadSqlRec(TripSql.crewChangeAfter(),
                Map.of("trip", id, "since", trip.getDateTimeTZ(Mark.DEPART.time)));
    }

    // --- внутреннее

    /** Вагоны поезда рейса: все, кто был в поезде по факту, без повторов. */
    private List<Long> trainWagons(DbRec trip) throws Exception {
        Long train = trip.getLong("train");
        if (train == null) {
            return List.of();
        }
        return db.loadList("train_wagon", Map.of("train", train, "kind", TrainWagonKind.FACT)).stream()
                .map(r -> r.getLong("wagon")).distinct().toList();
    }

    /** Отменить планы ответственных рейса в статусе «план»: на рейс и после рейса. */
    private void cancelResponsiblePlans(TripCrew crew) throws Exception {
        if (crew.getTrip().getTripStatusType() != TripStatus.PLANNED) {
            return;
        }
        tripResponsibleService.cancelPlans(crew.getTrip().getId());
    }

    /**
     * Готовность к отправлению (TripReadiness - пункты колонки «Готовность» списка рейсов, без которых рейс не
     * отправляется): поезд
     * назначен и в нём есть вагоны, плановые прицепки и отцепки до отправления отмечены, вагоны на станции
     * отправления, начальник поезда и ПЭМ назначены. Норма проводников - информационный пункт, отправление не
     * блокирует.
     */
    private void requireReady(long id) throws Exception {
        TripReadiness r = new TripReadiness(id);
        refResolver.resolve(List.of(r));
        if (!r.isTrain()) {
            throw ApiException.conflict("Поезд рейса не назначен");
        }
        if (!r.getPending().isEmpty()) {
            throw ApiException.conflict("Отметьте или отмените плановые прицепки и отцепки до отправления: "
                    + String.join(", ", r.getPending()));
        }
        if (r.getRiding() == 0) {
            throw ApiException.conflict("В поезде рейса нет вагонов");
        }
        if (!r.getAway().isEmpty()) {
            throw ApiException.conflict("Вагоны не на станции отправления: " + String.join(", ", r.getAway()));
        }
        if (!r.isLnp() || !r.isPem()) {
            throw ApiException.conflict("Не назначены начальник поезда и ПЭМ");
        }
        if (!r.getReadyRoles().contains(RoleType.LNP)) {
            throw ApiException.conflict("ЛНП не отметил готовность рейса");
        }
    }

    /**
     * Отметить готовность рейса ролью или отменить отметку: у рейса в статусе «План». Отмечает сотрудник с этой ролью
     * (роль ЛНП - начальник поезда этого рейса) и администратор - за любую роль. Порядок ролей отметку не
     * ограничивает.
     */
    @Transactional
    public TripCrew markReady(long id, ReadyBody body) throws Exception {
        CurrentUser me = currentUserService.get();
        DbRec trip = requireTrip(id);
        if (!TripReadyRole.ORDER.contains(body.role())) {
            throw ApiException.badRequest("Эта роль не отмечает готовность рейса");
        }
        boolean allowed = me.hasRole(RoleType.ADMIN) || (me.hasRole(body.role())
                && (body.role() != RoleType.LNP || isChief(id, me)));
        if (!allowed) {
            throw ApiException.forbidden(body.role() == RoleType.LNP
                    ? "Готовность за ЛНП отмечает начальник поезда этого рейса"
                    : "Готовность отмечает сотрудник с этой ролью");
        }
        if (trip.getLong("trip_status_type") != TripStatus.PLANNED) {
            throw ApiException.conflict("Готовность отмечается только у рейса в статусе «План»");
        }
        boolean current = tripReadyService.current(id).stream()
                .anyMatch(r -> r.getRoleType() == body.role() && r.isReady());
        if (current == body.ready()) {
            throw ApiException.conflict(body.ready() ? "Готовность уже отмечена" : "Готовность не отмечена");
        }
        tripReadyService.save(id, body.role(), me.id(), body.ready());
        return load(id);
    }

    TripCrew load(long id) throws Exception {
        DbRec tripRec = tripRec(id);
        TripCrew.Trip trip = DbRecMapper.toObject(tripRec, TripCrew.Trip.class);
        Long train = tripRec.getLong("train");
        trip.setTrain(train == null ? null : new TrainRef(train));
        List<DbRec> stopRecs = routeService.stations(List.of(trip.getRoute())).getOrDefault(trip.getRoute(), List.of())
                .stream().filter(rs -> rs.getBoolean("have_stop")).toList();
        List<Long> stops = stopRecs.stream().map(rs -> rs.getLong("station")).toList();
        trip.setStops(stops);
        trip.setRouteStations(stopRecs.stream().map(rs -> rs.getLong("id")).toList());
        trip.setStopTimes(stopTimes(stopRecs, trip.getPlannedDt()));
        trip.setDepartureStation(stops.isEmpty() ? null : stops.get(0));
        trip.setArrivalStation(stops.isEmpty() ? null : stops.get(stops.size() - 1));

        List<TrainChange> changes = trainService.tripChanges(id);
        List<TripCrew.Wagon> wagons = trainService.tripWagons(trip, changes);

        // вагоны сотрудников - ответственные на рейс в журнале ответственных, у вагонов, которые едут в поезде
        Map<Long, List<String>> crewWagons = tripResponsibleService.crewWagons(id,
                wagons.stream().filter(TripCrew.Wagon::isRiding).map(TripCrew.Wagon::getWagon).distinct().toList());
        Map<String, Object> params = new HashMap<>();
        params.put("trip", id);
        params.put("senior", CategoryCode.SENIOR);
        params.put("arrived", trip.getArrivedDt());
        // проверки сотрудников по рейсу: сотрудник -> пометка -> последний чек-лист (запрос - по времени, позже перекрывает)
        Map<Long, Map<String, Long>> checkLists = new HashMap<>();
        // проверки рейса целиком (у чек-листа нет сотрудника): пометка -> последний чек-лист
        Map<String, Long> tripCheckLists = new HashMap<>();
        for (DbRec r : db.loadSql(TripSql.crewCheckLists(), Map.of("trip", id, "medical", CheckTemplateCode.MEDICAL,
                "briefing", CheckTemplateCode.BRIEFING))) {
            for (String code : List.of(CheckTemplateCode.MEDICAL, CheckTemplateCode.BRIEFING)) {
                if (!CheckTemplateCode.has(r.getString("code"), code)) {
                    continue;
                }
                if (r.getLong("usr") == null) {
                    tripCheckLists.put(code, r.getLong("id"));
                } else {
                    checkLists.computeIfAbsent(r.getLong("usr"), k -> new HashMap<>()).put(code, r.getLong("id"));
                }
            }
        }
        Map<String, TripCrew.Member> members = new LinkedHashMap<>();
        for (DbRec r : db.loadSql(TripSql.crew(), params)) {
            TripCrew.Member member = DbRecMapper.toObject(r, TripCrew.Member.class);
            member.setWagons(crewWagons.getOrDefault(r.getLong("usr"), List.of()));
            member.setCheckLists(checkLists.getOrDefault(r.getLong("usr"), Map.of()));
            members.putIfAbsent(r.getLong("usr") + ":" + r.getLong("crew_duty_type"), member);
        }

        TripCrew res = new TripCrew();
        res.setTrip(trip);
        res.setWagons(wagons);
        if (trip.getTripStatusType() == TripStatus.PLANNED || trip.getTripStatusType() == TripStatus.IN_PROGRESS) {
            TripReadiness readiness = new TripReadiness(id);
            refResolver.resolve(List.of(readiness));
            res.setProblems(readiness.getProblems());
            res.setCrewNotChecked(readiness.getCrewNotChecked());
            res.setCrewCheckedDt(readiness.getCrewCheckedDt());
            res.setCrewTripChecks(readiness.getCrewTripChecks());
            res.setTripCheckLists(tripCheckLists);
        }
        res.setCrew(new ArrayList<>(members.values()));
        res.setNotRequired(db.loadSql(TripSql.notRequired(), params).stream()
                .map(r -> r.getLong("crew_duty_type")).toList());
        res.setReady(tripReadyService.current(id));
        res.setWasChief(wasChief(id, currentUserService.get()));
        res.setChanges(changes);
        res.setCancelled(trainService.tripPlans(id, TrainWagonPlanStatus.CANCELLED));
        res.setDone(trainService.tripPlans(id, TrainWagonPlanStatus.DONE));
        res.setLastFactDt(train == null ? null : trainJournal.lastFact(train));
        res.setPending(train == null || trip.getTripStatusType() != TripStatus.PLANNED || stopRecs.isEmpty()
                ? List.of()
                : trainService.pendingBefore(train, id, stopRecs.get(0).getLong("id"), trip.getPlannedDt()));
        refResolver.resolve(res);
        return res;
    }

    /** Время стоянки на остановках по расписанию рейса: отправление, у конечной - прибытие. */
    private static List<OffsetDateTime> stopTimes(List<DbRec> stops, OffsetDateTime planned) {
        List<OffsetDateTime> res = new ArrayList<>();
        if (stops.isEmpty()) {
            return res;
        }
        DbRec first = stops.get(0);
        int base = first.get("departure_min") == null ? 0 : first.getInt("departure_min");
        for (DbRec rs : stops) {
            Integer minutes = rs.get("departure_min") != null ? Integer.valueOf(rs.getInt("departure_min"))
                    : rs.get("arrival_min") != null ? Integer.valueOf(rs.getInt("arrival_min")) : null;
            res.add(minutes == null ? planned : planned.plusMinutes(minutes - base));
        }
        return res;
    }

    private Map<String, Object> tripValues(TripBody body, Long id) throws Exception {
        if (body.route() == null || body.plannedDt() == null) {
            throw ApiException.badRequest("Укажите маршрут и плановое отправление");
        }
        DbRec route = db.loadRec("route", body.route());
        LocalDate end = route == null ? null : RouteService.localDate(route, "dend");
        // при правке рейса его прежний маршрут допустим и после окончания действия: маршрут не меняется
        boolean sameRoute = id != null && route != null
                && Objects.equals(db.loadRec("trip", id).getLong("route"), body.route());
        if (route == null || (!sameRoute && end != null && end.isBefore(LocalDate.now()))) {
            throw ApiException.badRequest("Маршрут не действует");
        }
        if (body.train() != null) {
            DbRec train = trainService.requireTrain(body.train());
            if (train.get("dend") != null) {
                throw ApiException.badRequest("Поезд расформирован");
            }
            requireTrainFree(body.train(), body.route(), body.plannedDt(), id);
        }
        Map<String, Object> values = new HashMap<>();
        values.put("route", body.route());
        values.put("planned_dt", body.plannedDt());
        values.put("train", body.train());
        return values;
    }

    /** Поезд не идёт в другом рейсе в статусе «план» или «выполняется», пересекающемся по времени. */
    private void requireTrainFree(long train, long route, OffsetDateTime planned, Long except) throws Exception {
        DbRec duration = db.loadSqlRec(TripSql.routeDuration(), Map.of("route", route));
        OffsetDateTime end = planned.plusMinutes(duration.getInt("duration"));
        for (DbRec other : db.loadSql(TripSql.trainTrips(), Map.of("train", train, "states", ACTIVE))) {
            if (except != null && Objects.equals(other.getLong("id"), except)) {
                continue;
            }
            if (other.getDateTimeTZ("beg").isBefore(end) && other.getDateTimeTZ("fin").isAfter(planned)) {
                throw ApiException.conflict("Поезд занят в рейсе " + other.getString("train_number") + " "
                        + other.getString("name") + " " + other.getDateTimeTZ("beg")
                        .atZoneSameInstant(ZoneId.systemDefault()).format(BUSY_UNTIL));
            }
        }
    }

    private TripRow row(long id) throws Exception {
        TripFilter filter = new TripFilter(id, null, null, null, null, null, null, null, null);
        return listService.trips(filter, new ListSort(null, false)).get(0);
    }

    private void requirePlanner() {
        if (!isWagonPlanner(currentUserService.get())) {
            throw ApiException.forbidden("Рейс создаёт и исправляет планировщик вагонов");
        }
    }

    private DbRec tripRec(long id) throws Exception {
        DbRec trip = db.loadSqlRec(TripSql.trip(), Map.of("id", id));
        if (trip == null) {
            throw ApiException.notFound("Рейс не найден");
        }
        return trip;
    }

    DbRec requireTrip(long id) throws Exception {
        requireVisible(id);
        return tripRec(id);
    }

    /**
     * Рейс виден сотруднику так же, как в списке рейсов; иначе - как будто его нет.
     */
    private void requireVisible(long id) throws Exception {
        Visibility.Access access = visibility.access(currentUserService.get(), null);
        SqlQuery q = ListSql.trips(new TripFilter(id, null, null, null, null, null, null, null, null), access,
                new ListSort(null, false));
        if (db.loadSql(q.sql(), q.params()).isEmpty()) {
            throw ApiException.notFound("Рейс не найден");
        }
    }

    /**
     * Рейс виден сотруднику для просмотра: как в списке рейсов или через поезд рейса - рейсы поезда видны тому, кому
     * виден поезд (история поезда цельная); иначе - как будто рейса нет. Менять рейс - только видимый в списке
     * (requireTrip).
     */
    private void requireReadable(long id) throws Exception {
        DbRec trip = tripRec(id);
        Long train = trip.getLong("train");
        if (train != null && visibility.trainVisible(currentUserService.get(), train)) {
            return;
        }
        requireVisible(id);
    }

    /**
     * Рейс в статусе «план», который сотрудник может менять.
     *
     * @param allowed есть ли у сотрудника право на изменение
     * @param message текст отказа, если права нет
     */
    private DbRec requirePlanEdit(long id, boolean allowed, String message) throws Exception {
        DbRec trip = requireTrip(id);
        if (!allowed) {
            throw ApiException.forbidden(message);
        }
        if (trip.getLong("trip_status_type") != TripStatus.PLANNED) {
            throw ApiException.conflict("Бригада меняется только у рейса в статусе «План»");
        }
        return trip;
    }

    /**
     * Рейс, начальника поезда и ПЭМ меняют планировщик вагонов и администратор.
     */
    private static boolean isWagonPlanner(CurrentUser user) {
        return user.hasRole(RoleType.WAGON_PLANNER) || user.hasRole(RoleType.ADMIN);
    }

    /**
     * Проводников рейса набирают и распределяют по вагонам планировщик проводников и администратор.
     */
    private static boolean isCrewPlanner(CurrentUser user) {
        return user.hasRole(RoleType.CREW_PLANNER) || user.hasRole(RoleType.ADMIN);
    }

    boolean isChief(long trip, CurrentUser user) throws Exception {
        return db.loadSqlRec(TripSql.duty(), Map.of("trip", trip, "usr", user.id(), "duty", CrewDuty.LNP)) != null;
    }

    /** Сотрудник записан начальником поезда рейса: действующим или сменённым в рейсе. */
    private boolean wasChief(long trip, CurrentUser user) throws Exception {
        return db.loadSqlRec(TripSql.wasDuty(), Map.of("trip", trip, "usr", user.id(), "duty", CrewDuty.LNP)) != null;
    }

    private void requireChief(long trip, CurrentUser user, String message) throws Exception {
        if (!user.hasRole(RoleType.ADMIN) && !isChief(trip, user)) {
            throw ApiException.forbidden(message);
        }
    }

    private void requireRole(long usr, long role) throws Exception {
        DbRec rec = db.loadRec("usr", usr);
        if (rec == null || rec.getBoolean("disabled")
                || db.loadRec("usr_role", Map.of("usr", usr, "role_type", role)) == null) {
            throw ApiException.badRequest("У сотрудника нет нужной роли");
        }
        requireOurs(usr);
    }

    /** В бригаду рейса назначают только сотрудников нашей организации. */
    private void requireOurs(long usr) throws Exception {
        DbRec rec = db.loadRec("usr", usr);
        if (rec == null || !ourOrganization.isOurs(rec.getLong("organization"))) {
            throw ApiException.badRequest("В рейс назначают только сотрудников нашей организации");
        }
    }

    /**
     * Сотрудник не входит в бригаду другого активного рейса, пересекающегося с этим по времени.
     */
    private void requireFree(DbRec trip, long usr) throws Exception {
        OffsetDateTime start = trip.getDateTimeTZ("planned_dt");
        OffsetDateTime end = trip.getDateTimeTZ("arrival");
        for (DbRec other : otherTrips(List.of(usr), trip.getLong("id")).getOrDefault(usr, List.of())) {
            if (overlaps(other, start, end)) {
                throw ApiException.conflict("Сотрудник занят в рейсе " + other.getString("train_number") + " "
                        + other.getString("name") + " до " + other.getDateTimeTZ("arrival")
                        .atZoneSameInstant(ZoneId.systemDefault()).format(BUSY_UNTIL));
            }
        }
    }

    private Map<Long, List<DbRec>> otherTrips(List<Long> usrs, long trip) throws Exception {
        return UtDb.collectGroupBy_records(
                db.loadSql(TripSql.otherTrips(), Map.of("usrs", usrs, "trip", trip, "states", BUSY)), "usr");
    }

    private static boolean overlaps(DbRec other, OffsetDateTime start, OffsetDateTime end) {
        return other.getDateTimeTZ("planned_dt").isBefore(end) && other.getDateTimeTZ("arrival").isAfter(start);
    }

    private static long roleOf(long duty) {
        if (duty == CrewDuty.LNP) {
            return RoleType.LNP;
        }
        if (duty == CrewDuty.PEM) {
            return RoleType.PEM;
        }
        throw ApiException.badRequest("Назначается начальник поезда или ПЭМ");
    }

    private void evictCrew(TripCrew crew) {
        crew.getCrew().forEach(m -> currentUserService.evict(m.getUsr().getId()));
    }

    /** Условие по равенству и is null: {key: value, nullKey: null}. */
    private static Map<String, Object> nullParam(String key, Object value, String nullKey) {
        Map<String, Object> res = new HashMap<>();
        res.put(key, value);
        res.put(nullKey, null);
        return res;
    }

}
