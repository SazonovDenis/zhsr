package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kiscore.utils.UtDb;
import kz.kis.kisdbtools.ref.RefResolver;
import kz.kis.kisdbtools.repository.Db;
import kz.kis.kisdbtools.repository.DbRecMapper;
import kz.zhsr.app.auth.CurrentUser;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.constants.LogActionType;
import kz.zhsr.app.constants.LogChangeType;
import kz.zhsr.app.constants.CategoryCode;
import kz.zhsr.app.constants.CheckTemplateCode;
import kz.zhsr.app.constants.TripReadyRole;
import kz.zhsr.app.constants.TripResponsibleLayer;
import kz.zhsr.app.constants.TripRouteWagonPlanStatus;
import kz.zhsr.app.constants.WagonResponsibleKind;
import kz.zhsr.app.constants.WagonResponsibleTripPoint;
import kz.zhsr.app.dto.common.ListSort;
import kz.zhsr.app.dto.composition.CompositionChange;
import kz.zhsr.app.dto.composition.WagonProblem;
import kz.zhsr.app.dto.ref.TripRef;
import kz.zhsr.app.dto.ref.TripRouteRef;
import kz.zhsr.app.dto.ref.UserRef;
import kz.zhsr.app.dto.trip.ConductorCandidate;
import kz.zhsr.app.dto.trip.CrewDutyCandidate;
import kz.zhsr.app.dto.trip.StaffCandidate;
import kz.zhsr.app.dto.trip.TripCard;
import kz.zhsr.app.dto.trip.TripCrew;
import kz.zhsr.app.dto.trip.TripCrewDuties;
import kz.zhsr.app.dto.trip.TripFilter;
import kz.zhsr.app.dto.trip.TripReadiness;
import kz.zhsr.app.dto.trip.TripResponsibles;
import kz.zhsr.app.dto.trip.TripRestorePreview;
import kz.zhsr.app.dto.trip.TripRouteCancelPlans;
import kz.zhsr.app.dto.trip.TripRow;
import kz.zhsr.core.constants.CrewDuty;
import kz.zhsr.core.constants.LocationType;
import kz.zhsr.core.constants.RoleType;
import kz.zhsr.core.constants.TripRouteWagonKind;
import kz.zhsr.core.constants.TripStatus;
import kz.zhsr.core.constants.WagonStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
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
 * Рейс и маршруты рейса: создание (Ф-РЕЙ-01), правка (Ф-РЕЙ-07), отмена (Ф-РЕЙ-05), бригада рейса (Ф-РЕЙ-06),
 * отправление (Ф-РЕЙ-03) и прибытие (Ф-РЕЙ-04) маршрута рейса, готовность маршрута рейса по ролям (Ф-РЕЙ-09,
 * {@link TripReadyService}), ответственные за вагоны маршрута рейса (Ф-РЕЙ-08, {@link TripResponsibleService}).
 * <p>
 * Рейс - общая запись над маршрутами рейса; статус и плановое отправление рейса вычисляет {@link #recalc} по маршрутам
 * рейса. Бригада - одна на весь рейс. Состав маршрута рейса меняет {@link CompositionService}.
 * <p>
 * Права: рейс создают, исправляют и отменяют планировщик вагонов и администратор. В рейсе в статусе «план» ЛНП и ПЭМ
 * меняют планировщик вагонов и администратор, список проводников - планировщик проводников и администратор.
 * Отправление и прибытие маршрута рейса отмечает ЛНП рейса. Администратор может всё. Смотреть рейс может тот, кому
 * рейс виден в списке рейсов.
 * <p>
 * Отправление и прибытие закрывают текущие записи журналов вагонов состава и открывают новые в одной транзакции с кэшем
 * wagon_info. Записи, открытые отметкой, - текущие записи вагонов состава с dbeg, равным времени отметки.
 */
@Service
public class TripService {

    // типы вагонов (wagon_type.code), для которых норма проводников не требуется
    public static final Set<String> NOT_PASSENGER = Set.of("RESTAURANT", "STAFF");

    static final List<Long> ACTIVE = List.of(TripStatus.PLANNED, TripStatus.IN_PROGRESS);

    /** Рейсы, которые занимают сотрудника: ещё не прибывшие и прибывшие - до фактического прибытия. */
    private static final List<Long> BUSY = List.of(TripStatus.PLANNED, TripStatus.IN_PROGRESS, TripStatus.DONE);

    /**
     * Маршрут рейса в теле рейса.
     *
     * @param id        маршрут рейса (trip_route.id); null - новый
     * @param route     маршрут (route)
     * @param plannedDt плановое отправление, ISO с часовым поясом
     */
    public record RouteBody(Long id, Long route, OffsetDateTime plannedDt) {
    }

    /**
     * Маршруты рейса по порядку.
     *
     * @param routes маршруты рейса: порядок в списке - порядок в рейсе; при правке - все маршруты рейса, в том числе
     *               отправленные и отменённые
     */
    public record TripBody(List<RouteBody> routes) {
    }

    /**
     * Бригада рейса.
     *
     * @param lnp            ЛНП (usr.id); null - не назначен
     * @param pem            ПЭМ (usr.id); null - не назначен
     * @param lnpNotRequired ЛНП не требуется: строка бригады без сотрудника; вместе с lnp не задаётся
     * @param pemNotRequired ПЭМ не требуется: строка бригады без сотрудника; вместе с pem не задаётся
     * @param conductors     проводники (usr.id); пусто - проводников нет
     */
    public record CrewBody(Long lnp, Long pem, boolean lnpNotRequired, boolean pemNotRequired,
                           List<Long> conductors) {
    }

    /**
     * Смена ЛНП и ПЭМ.
     *
     * @param time время смены, ISO с часовым поясом; null - сейчас; у плана (рейс в статусе «план») не используется
     * @param lnp  ЛНП после смены (usr.id); null - не назначен
     * @param pem  ПЭМ после смены (usr.id); null - не назначен
     */
    public record CrewDutiesBody(OffsetDateTime time, Long lnp, Long pem) {
    }

    /** Отмены нет в истории действий: какие планы возвращать, неизвестно. */
    private static final String NO_CANCELLATION = "В истории действий нет отмены: вернуть нельзя, создайте новый рейс";

    /**
     * Возврат отменённого рейса или маршрута рейса: планы, которые окно показало возвращаемыми. Если к моменту
     * сохранения такой план вернуть уже нельзя, возврат отклоняется.
     *
     * @param changes      планы операций с составом (trip_route_wagon_change.id)
     * @param responsibles планы ответственных (wagon_responsible.id)
     */
    public record RestoreBody(List<Long> changes, List<Long> responsibles) {
    }

    /**
     * Отметка отправления или прибытия маршрута рейса.
     *
     * @param time         фактическое время, ISO с часовым поясом; null - сейчас
     * @param responsibles ответственные за вагоны, сохранённые в окне отметки: записываются временем отметки у вагонов,
     *                     где отличаются от текущих; null - не менять. Исправление времени их не использует
     */
    public record MarkBody(OffsetDateTime time, List<TripResponsibleService.WagonUsrs> responsibles) {
    }

    /**
     * Ответственные за вагоны маршрута рейса (Ф-РЕЙ-08).
     *
     * @param layer  что меняется: TripResponsibleLayer.TRIP, AFTER или FACT; null - TRIP
     * @param time   время изменения факта, ISO с часовым поясом; null - сейчас; у плана не используется
     * @param wagons ответственные изменённых вагонов
     */
    public record ResponsiblesBody(Integer layer, OffsetDateTime time,
                                   List<TripResponsibleService.WagonUsrs> wagons) {
    }

    /**
     * Отметка готовности маршрута рейса ролью.
     *
     * @param role  роль (role_type) - одна из TripReadyRole.ORDER
     * @param ready true - отметить готовность, false - отменить отметку
     */
    public record ReadyBody(long role, boolean ready) {
    }

    /** Остановка маршрута для проверки порядка маршрутов рейса: минуты - прибытие, у начальной - отправление. */
    private record Stop(long routeStation, long station, Long section, int minutes) {
    }

    private final Db db;
    private final CurrentUserService currentUserService;
    private final Visibility visibility;
    private final ListService listService;
    private final WagonJournal wagonJournal;
    private final TripResponsibleService tripResponsibleService;
    private final WagonRun wagonRun;
    private final CompositionService compositionService;
    private final TripRouteJournal journal;
    private final RefResolver refResolver;
    private final SectionService sectionService;
    private final UsrLocationJournal usrLocationJournal;
    private final TripReadyService tripReadyService;
    private final OurOrganization ourOrganization;
    private final ActionLog actionLog;

    public TripService(Db db, CurrentUserService currentUserService, Visibility visibility, ListService listService,
                       WagonJournal wagonJournal, TripResponsibleService tripResponsibleService, WagonRun wagonRun,
                       CompositionService compositionService, TripRouteJournal journal, RefResolver refResolver,
                       SectionService sectionService, UsrLocationJournal usrLocationJournal,
                       TripReadyService tripReadyService, OurOrganization ourOrganization,
                       ActionLog actionLog) {
        this.actionLog = actionLog;
        this.db = db;
        this.currentUserService = currentUserService;
        this.visibility = visibility;
        this.listService = listService;
        this.wagonJournal = wagonJournal;
        this.tripResponsibleService = tripResponsibleService;
        this.wagonRun = wagonRun;
        this.compositionService = compositionService;
        this.journal = journal;
        this.refResolver = refResolver;
        this.sectionService = sectionService;
        this.usrLocationJournal = usrLocationJournal;
        this.tripReadyService = tripReadyService;
        this.ourOrganization = ourOrganization;
    }

    // --- рейс и маршруты рейса

    /**
     * Создать рейс и его маршруты рейса в статусе «план» (Ф-РЕЙ-01). Создают планировщик вагонов и администратор.
     * Каждый новый маршрут рейса ждёт формирования: сообщение в Telegram ({@link TripReadyService#created}).
     */
    @Transactional
    public TripRow create(TripBody body) throws Exception {
        actionLog.start(LogActionType.TRIP_CREATE);
        requirePlanner();
        List<RouteBody> routes = routesOf(body);
        if (routes.stream().anyMatch(r -> r.id() != null)) {
            throw ApiException.badRequest("У нового рейса нет маршрутов рейса");
        }
        checkRoutes(routes, Map.of());
        long me = currentUserService.get().id();
        long id;
        try {
            id = db.insertRec("trip", Map.of("planned_dt", routes.get(0).plannedDt(),
                    "trip_status_type", TripStatus.PLANNED));
            for (int i = 0; i < routes.size(); i++) {
                long tripRoute = insertRoute(id, i + 1, routes.get(i));
                tripReadyService.created(tripRoute, me);
            }
            recalc(id);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        return row(id);
    }

    /**
     * Исправить рейс (Ф-РЕЙ-07): добавить и удалить маршруты рейса, поменять порядок, маршрут и плановое отправление.
     * Исправляют планировщик вагонов и администратор. Отправленный и отменённый маршрут рейса не меняется, его место
     * среди таких же маршрутов рейса - тоже. Убранный маршрут рейса с данными ({@link TripSql#routeData}) отменяется и
     * остаётся в рейсе последним, без данных - удаляется. При смене маршрута ожидающие планы маршрута рейса
     * отменяются, при смене планового отправления - сдвигаются на ту же разницу; планы ответственных - так же.
     */
    @Transactional
    public TripRow update(long id, TripBody body) throws Exception {
        actionLog.start(LogActionType.TRIP_UPDATE);
        requireTrip(id);
        requirePlanner();
        List<RouteBody> routes = routesOf(body);
        Map<Long, DbRec> existing = new LinkedHashMap<>();
        for (DbRec r : tripRoutes(id)) {
            existing.put(r.getLong("id"), r);
        }
        checkFixed(routes, existing);
        checkRoutes(routes, existing);
        long me = currentUserService.get().id();
        try {
            Set<Long> listed = new HashSet<>();
            for (RouteBody r : routes) {
                if (r.id() != null) {
                    listed.add(r.id());
                }
            }
            List<Long> cancelled = new ArrayList<>();
            for (DbRec r : existing.values()) {
                long tripRoute = r.getLong("id");
                if (listed.contains(tripRoute)) {
                    continue;
                }
                if (isUsed(tripRoute)) {
                    cancelRouteData(tripRoute);
                    cancelled.add(tripRoute);
                } else {
                    deleteRoute(r);
                }
            }
            // порядок: сначала все - вне диапазона, чтобы не столкнуться с уникальностью порядка в рейсе
            int shift = existing.size() + routes.size() + 1;
            for (DbRec r : existing.values()) {
                long tripRoute = r.getLong("id");
                if (listed.contains(tripRoute) || cancelled.contains(tripRoute)) {
                    db.updateRec("trip_route", Map.of("id", tripRoute, "seq", r.getInt("seq") + shift));
                }
            }
            int seq = 0;
            for (RouteBody r : routes) {
                seq++;
                if (r.id() == null) {
                    tripReadyService.created(insertRoute(id, seq, r), me);
                    continue;
                }
                DbRec old = existing.get(r.id());
                boolean planned = old.getLong("trip_status_type") == TripStatus.PLANNED;
                Map<String, Object> values = new HashMap<>();
                values.put("id", r.id());
                values.put("seq", seq);
                if (planned) {
                    values.put("route", r.route());
                    values.put("planned_dt", r.plannedDt());
                }
                db.updateRec("trip_route", values);
                if (planned && (old.getLong("route").longValue() != r.route()
                        || !old.getDateTimeTZ("planned_dt").isEqual(r.plannedDt()))) {
                    actionLog.add(ActionLog.TRIP_ROUTE, r.id(), LogChangeType.CHANGED);
                }
                if (!planned) {
                    continue;
                }
                if (old.getLong("route").longValue() != r.route()) {
                    compositionService.cancelRoutePlans(r.id());
                    tripResponsibleService.cancelPlans(r.id());
                } else {
                    Duration shiftBy = Duration.between(old.getDateTimeTZ("planned_dt"), r.plannedDt());
                    if (!shiftBy.isZero()) {
                        compositionService.shiftRoutePlans(r.id(), shiftBy);
                        tripResponsibleService.retimePlans(loadRoute(r.id()));
                    }
                }
            }
            // отменённые при правке маршруты рейса - в конец
            for (Long tripRoute : cancelled) {
                db.updateRec("trip_route", Map.of("id", tripRoute, "seq", ++seq));
            }
            recalc(id);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        evictCrew(id);
        return row(id);
    }

    /**
     * Что отменит правка рейса (Ф-РЕЙ-07), до сохранения: ожидающие планы операций с составом маршрутов рейса, у
     * которых меняется маршрут или которые убраны. Проверки правки - как у {@link #update}.
     */
    public List<CompositionChange> updatePreview(long id, TripBody body) throws Exception {
        requireTrip(id);
        requirePlanner();
        List<RouteBody> routes = routesOf(body);
        Map<Long, DbRec> existing = new LinkedHashMap<>();
        for (DbRec r : tripRoutes(id)) {
            existing.put(r.getLong("id"), r);
        }
        checkFixed(routes, existing);
        List<CompositionChange> res = new ArrayList<>();
        for (DbRec r : existing.values()) {
            if (r.getLong("trip_status_type") != TripStatus.PLANNED) {
                continue;
            }
            long tripRoute = r.getLong("id");
            RouteBody now = routes.stream().filter(b -> Objects.equals(b.id(), tripRoute)).findFirst().orElse(null);
            if (now == null || now.route().longValue() != r.getLong("route")) {
                compositionService.routeChanges(tripRoute).stream()
                        .filter(c -> c.getKind() == TripRouteWagonKind.PLAN)
                        .forEach(res::add);
            }
        }
        return res;
    }

    /**
     * Удалить рейс (DELETE /trips/{id}): планировщик вагонов и администратор; только если все маршруты рейса в
     * статусе «план» и ни у одного нет данных ({@link TripSql#routeData}). Бригада рейса удаляется вместе с рейсом.
     */
    @Transactional
    public void delete(long id) throws Exception {
        actionLog.start(LogActionType.TRIP_DELETE);
        requireTrip(id);
        requirePlanner();
        List<DbRec> routes = tripRoutes(id);
        for (DbRec r : routes) {
            if (r.getLong("trip_status_type") != TripStatus.PLANNED || isUsed(r.getLong("id"))) {
                throw ApiException.conflict("У маршрута рейса {route} есть данные - рейс можно только отменить",
                        "route", r.getString("route_number"));
            }
        }
        try {
            for (DbRec r : routes) {
                deleteRoute(r);
            }
            db.deleteRec("trip_crew", Map.of("trip", id));
            db.deleteRec("trip", id);
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
    }

    /**
     * Отменить рейс целиком (Ф-РЕЙ-05): все его маршруты рейса в статусе «план» - «отменён»; только если ни один
     * маршрут рейса не отправлен. Расположение вагонов не меняется. Отменяют планировщик вагонов и администратор.
     */
    @Transactional
    public TripRow cancel(long id) throws Exception {
        actionLog.start(LogActionType.TRIP_CANCEL);
        requireTrip(id);
        requireWagonPlanner("Рейс отменяет планировщик вагонов");
        List<DbRec> routes = tripRoutes(id);
        if (routes.stream().anyMatch(r -> r.getDateTimeTZ("departed_dt") != null)) {
            throw ApiException.conflict("Рейс целиком отменяется, только если ни один его маршрут не отправлен");
        }
        if (routes.stream().noneMatch(r -> r.getLong("trip_status_type") == TripStatus.PLANNED)) {
            throw ApiException.conflict("Рейс уже отменён");
        }
        for (DbRec r : routes) {
            if (r.getLong("trip_status_type") == TripStatus.PLANNED) {
                cancelRouteData(r.getLong("id"));
            }
        }
        recalc(id);
        evictCrew(id);
        return row(id);
    }

    /**
     * Отменить маршрут рейса в статусе «план» (Ф-РЕЙ-05): ожидающие планы операций с составом и ответственных
     * отменяются; маршрут рейса - «отменён»; статус рейса пересчитывается. Отменяют планировщик вагонов и
     * администратор.
     */
    @Transactional
    public TripRow cancelRoute(long tripRoute) throws Exception {
        actionLog.start(LogActionType.TRIP_ROUTE_CANCEL);
        DbRec route = requireRoute(tripRoute);
        requireWagonPlanner("Маршрут рейса отменяет планировщик вагонов");
        if (route.getLong("trip_status_type") != TripStatus.PLANNED) {
            throw ApiException.conflict("Отменяется только маршрут рейса в статусе «План»");
        }
        long trip = route.getLong("trip");
        cancelRouteData(tripRoute);
        recalc(trip);
        evictCrew(trip);
        return row(trip);
    }

    /** Что отменит отмена рейса ({@link #cancel}): планы каждого его маршрута рейса в статусе «план», по порядку. */
    public List<TripRouteCancelPlans> cancelPreview(long id) throws Exception {
        requireTrip(id);
        requireWagonPlanner("Рейс отменяет планировщик вагонов");
        List<TripRouteCancelPlans> res = new ArrayList<>();
        for (DbRec r : tripRoutes(id)) {
            if (r.getLong("trip_status_type") == TripStatus.PLANNED) {
                res.add(cancelPlansOf(r.getLong("id")));
            }
        }
        refResolver.resolve(res);
        return res;
    }

    /** Что отменит отмена маршрута рейса ({@link #cancelRoute}). */
    public TripRouteCancelPlans cancelRoutePreview(long tripRoute) throws Exception {
        requireRoute(tripRoute);
        requireWagonPlanner("Маршрут рейса отменяет планировщик вагонов");
        TripRouteCancelPlans res = cancelPlansOf(tripRoute);
        refResolver.resolve(res);
        return res;
    }

    private TripRouteCancelPlans cancelPlansOf(long tripRoute) throws Exception {
        TripRouteCancelPlans res = new TripRouteCancelPlans();
        res.setTripRoute(new TripRouteRef(tripRoute));
        res.setChanges(compositionService.routePlans(tripRoute, TripRouteWagonPlanStatus.WAITING));
        res.setResponsibles(tripResponsibleService.waitingPlans(tripRoute));
        return res;
    }

    // --- возврат отменённого

    /** Вернуть отменённый рейс: маршруты рейса, отменённые последней отменой, и их планы. Права - как у отмены. */
    @Transactional
    public TripRow restore(long id, RestoreBody body) throws Exception {
        restoreTrip(id, body);
        return row(id);
    }

    /** Вернуть отменённый маршрут рейса и планы, отменённые вместе с ним. Права - как у отмены. */
    @Transactional
    public TripRow restoreRoute(long tripRoute, RestoreBody body) throws Exception {
        restoreTripRoute(tripRoute, body);
        return row(requireRoute(tripRoute).getLong("trip"));
    }

    /**
     * Что вернёт {@link #restore}: возврат выполняется и откатывается, поэтому проверки - те же, что при сохранении.
     */
    @Transactional
    public TripRestorePreview restorePreview(long id) throws Exception {
        TripRestorePreview res = restoreTrip(id, null);
        TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        return res;
    }

    /** Что вернёт {@link #restoreRoute}; считается как {@link #restorePreview}. */
    @Transactional
    public TripRestorePreview restoreRoutePreview(long tripRoute) throws Exception {
        TripRestorePreview res = restoreTripRoute(tripRoute, null);
        TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        return res;
    }

    private TripRestorePreview restoreTrip(long id, RestoreBody body) throws Exception {
        actionLog.start(LogActionType.TRIP_RESTORE);
        requireTrip(id);
        requireWagonPlanner("Рейс возвращает планировщик вагонов");
        List<DbRec> routes = tripRoutes(id);
        if (routes.stream().anyMatch(r -> r.getLong("trip_status_type") != TripStatus.CANCELLED)) {
            throw ApiException.conflict("Возвращается только отменённый рейс");
        }
        Map<Long, ActionLog.Author> cancellations = actionLog.authors(ActionLog.TRIP_ROUTE,
                routes.stream().map(r -> r.getLong("id")).toList(), LogChangeType.CANCELLED);
        // маршруты рейса, отменённые раньше по одному, остаются отменёнными
        ActionLog.Author last = cancellations.values().stream()
                .max(Comparator.comparing(ActionLog.Author::dt).thenComparing(ActionLog.Author::action)).orElse(null);
        if (last == null) {
            throw ApiException.conflict(NO_CANCELLATION);
        }
        return restoreRoutes(id, routes.stream().map(r -> r.getLong("id"))
                .filter(r -> cancellations.containsKey(r) && cancellations.get(r).action() == last.action())
                .toList(), last.action(), body);
    }

    private TripRestorePreview restoreTripRoute(long tripRoute, RestoreBody body) throws Exception {
        actionLog.start(LogActionType.TRIP_ROUTE_RESTORE);
        DbRec route = requireRoute(tripRoute);
        requireWagonPlanner("Маршрут рейса возвращает планировщик вагонов");
        if (route.getLong("trip_status_type") != TripStatus.CANCELLED) {
            throw ApiException.conflict("Возвращается только отменённый маршрут рейса");
        }
        ActionLog.Author cancelled = actionLog.tripRouteCancellation(tripRoute);
        if (cancelled == null) {
            throw ApiException.conflict(NO_CANCELLATION);
        }
        return restoreRoutes(route.getLong("trip"), List.of(tripRoute), cancelled.action(), body);
    }

    /**
     * Вернуть маршруты рейса ids, отменённые действием action: статус - «план», планы состава и ответственных, отменённые
     * тем же действием, снова ожидают, если проходят проверки нового плана; остальные остаются отменёнными. Вызывается
     * внутри транзакции.
     *
     * @param body планы, которые пользователь видел возвращаемыми; null - расчёт для окна
     */
    private TripRestorePreview restoreRoutes(long trip, List<Long> ids, long action, RestoreBody body)
            throws Exception {
        Set<Long> requiredChanges = body == null || body.changes() == null ? Set.of() : Set.copyOf(body.changes());
        Set<Long> requiredResponsibles = body == null || body.responsibles() == null ? Set.of()
                : Set.copyOf(body.responsibles());
        List<DbRec> routes = tripRoutes(trip);
        int first = routes.stream().filter(r -> ids.contains(r.getLong("id"))).mapToInt(r -> r.getInt("seq")).min()
                .orElseThrow();
        for (DbRec r : routes) {
            if (r.getInt("seq") > first && r.getDateTimeTZ("departed_dt") != null) {
                throw ApiException.conflict("Следующий маршрут рейса {route} уже отправлен",
                        "route", r.getString("route_number"));
            }
        }
        TripRestorePreview res = new TripRestorePreview();
        try {
            reopenCrew(trip, routes);
            for (Long id : ids) {
                db.updateRec("trip_route", Map.of("id", id, "trip_status_type", TripStatus.PLANNED));
                actionLog.add(ActionLog.TRIP_ROUTE, id, LogChangeType.RESTORED);
            }
            recalc(trip);
            Set<Long> wagons = new HashSet<>();
            List<TripRestorePreview.Route> rows = new ArrayList<>();
            for (Long id : ids) {
                TripRestorePreview.Route row = new TripRestorePreview.Route();
                row.setTripRoute(new TripRouteRef(id));
                row.setChanges(compositionService.restoreRoutePlans(id, action, requiredChanges));
                row.setResponsibles(tripResponsibleService.restorePlans(loadRoute(id), action, row.getChanges(),
                        requiredResponsibles));
                row.getChanges().stream().filter(c -> c.getBlocker() == null && c.getChange().getWagon() != null)
                        .forEach(c -> wagons.add(c.getChange().getWagon().getId()));
                rows.add(row);
            }
            refResolver.resolve(rows.stream().map(TripRestorePreview.Route::getTripRoute).toList());
            res.setTripRoutes(rows);
            if (body == null) {
                res.setProblems(compositionService.planConflicts(wagons, ids));
            }
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        evictCrew(trip);
        return res;
    }

    /**
     * Рейс был выполнен - бригада снова в рейсе: последнее прибытие закрыло её строки своим временем, а после возврата
     * маршрута рейса оно уже не последнее.
     */
    private void reopenCrew(long trip, List<DbRec> routes) throws Exception {
        if (routes.stream().anyMatch(r -> r.getLong("trip_status_type") == TripStatus.PLANNED
                || r.getLong("trip_status_type") == TripStatus.IN_PROGRESS)) {
            return;
        }
        OffsetDateTime arrived = routes.stream().map(r -> r.getDateTimeTZ("arrived_dt")).filter(Objects::nonNull)
                .max(Comparator.naturalOrder()).orElse(null);
        if (arrived != null) {
            Map<String, Object> values = new HashMap<>();
            values.put("dend", null);
            db.updateRec("trip_crew", values, Map.of("trip", trip, "dend", arrived));
        }
    }

    /** Удалить маршрут рейса без данных. r - маршрут рейса ({@link #tripRoutes}). */
    private void deleteRoute(DbRec r) throws Exception {
        actionLog.deleted("Маршрут рейса " + r.getString("route_number") + ", плановое отправление "
                + r.getDateTimeTZ("planned_dt"));
        db.deleteRec("trip_route", r.getLong("id"));
    }

    /** Отменить маршрут рейса: планы состава и ответственных - «отменён», маршрут рейса - «отменён». */
    private void cancelRouteData(long tripRoute) throws Exception {
        compositionService.cancelRoutePlans(tripRoute);
        tripResponsibleService.cancelPlans(tripRoute);
        db.updateRec("trip_route", Map.of("id", tripRoute, "trip_status_type", TripStatus.CANCELLED));
        actionLog.add(ActionLog.TRIP_ROUTE, tripRoute, LogChangeType.CANCELLED);
    }

    /**
     * Пересчитать вычисляемые поля рейса по его маршрутам рейса (отменённые не в счёт): статус - «план», если все в
     * плане; «выполнен», если все выполнены; «отменён», если отменены все; иначе «выполняется». Плановое отправление -
     * самое раннее у неотменённых маршрутов рейса; отменены все - не меняется. Вызывается внутри транзакции после
     * каждого изменения маршрутов рейса.
     */
    void recalc(long trip) throws Exception {
        List<DbRec> live = db.loadList("trip_route", Map.of("trip", trip)).stream()
                .filter(r -> r.getLong("trip_status_type") != TripStatus.CANCELLED)
                .toList();
        Map<String, Object> values = new HashMap<>();
        values.put("id", trip);
        if (live.isEmpty()) {
            values.put("trip_status_type", TripStatus.CANCELLED);
        } else {
            boolean allPlanned = live.stream().allMatch(r -> r.getLong("trip_status_type") == TripStatus.PLANNED);
            boolean allDone = live.stream().allMatch(r -> r.getLong("trip_status_type") == TripStatus.DONE);
            values.put("trip_status_type", allPlanned ? TripStatus.PLANNED
                    : allDone ? TripStatus.DONE : TripStatus.IN_PROGRESS);
            values.put("planned_dt", live.stream().map(r -> r.getDateTimeTZ("planned_dt"))
                    .min(Comparator.naturalOrder()).orElseThrow());
        }
        db.updateRec("trip", values);
    }

    private long insertRoute(long trip, int seq, RouteBody r) throws Exception {
        long id = db.insertRec("trip_route", Map.of("trip", trip, "seq", seq, "route", r.route(),
                "planned_dt", r.plannedDt(), "trip_status_type", TripStatus.PLANNED));
        actionLog.add(ActionLog.TRIP_ROUTE, id, LogChangeType.CREATED);
        return id;
    }

    private static List<RouteBody> routesOf(TripBody body) {
        if (body == null || body.routes() == null || body.routes().isEmpty()) {
            throw ApiException.badRequest("Добавьте в рейс маршрут");
        }
        for (RouteBody r : body.routes()) {
            if (r.route() == null || r.plannedDt() == null) {
                throw ApiException.badRequest("Укажите маршрут и плановое отправление каждого маршрута рейса");
            }
        }
        return body.routes();
    }

    /**
     * Маршруты рейса, которые правка не меняет: отправленные и отменённые - на месте, с тем же маршрутом и плановым
     * отправлением, в том же порядке между собой; маршрут рейса из тела - этого рейса.
     */
    private static void checkFixed(List<RouteBody> routes, Map<Long, DbRec> existing) {
        List<Long> fixedBefore = new ArrayList<>();
        for (DbRec r : existing.values()) {
            if (r.getLong("trip_status_type") != TripStatus.PLANNED) {
                fixedBefore.add(r.getLong("id"));
            }
        }
        List<Long> fixedNow = new ArrayList<>();
        for (RouteBody r : routes) {
            if (r.id() == null) {
                continue;
            }
            DbRec old = existing.get(r.id());
            if (old == null) {
                throw ApiException.badRequest("Маршрут рейса не из этого рейса");
            }
            if (old.getLong("trip_status_type") == TripStatus.PLANNED) {
                continue;
            }
            fixedNow.add(r.id());
            if (old.getLong("route").longValue() != r.route()
                    || !old.getDateTimeTZ("planned_dt").isEqual(r.plannedDt())) {
                throw ApiException.conflict("Маршрут рейса {route} отправлен или отменён: он не исправляется",
                        "route", old.getString("route_number"));
            }
        }
        if (!fixedNow.equals(fixedBefore)) {
            throw ApiException.conflict("Отправленные и отменённые маршруты рейса остаются в рейсе на своих местах");
        }
    }

    /**
     * Правила маршрутов рейса (Ф-РЕЙ-01): маршрут действует (прежний маршрут маршрута рейса - и после окончания
     * действия), у маршрута есть остановки; каждый следующий маршрут начинается на промежуточной или конечной остановке
     * одного из маршрутов перед ним (та же станция или станция того же участка) и не раньше, чем тот маршрут бывает на этой остановке по
     * расписанию. Отменённые маршруты рейса в проверке не участвуют.
     */
    private void checkRoutes(List<RouteBody> routes, Map<Long, DbRec> existing) throws Exception {
        List<Long> routeIds = routes.stream().map(RouteBody::route).distinct().toList();
        Map<Long, DbRec> routeRecs = new HashMap<>();
        for (DbRec r : db.loadList("route", Map.of("id", routeIds))) {
            routeRecs.put(r.getLong("id"), r);
        }
        Map<Long, List<Stop>> stops = stopsOf(routeIds);
        for (RouteBody r : routes) {
            DbRec route = routeRecs.get(r.route());
            if (route == null) {
                throw ApiException.badRequest("Маршрут не найден");
            }
            DbRec old = r.id() == null ? null : existing.get(r.id());
            boolean sameRoute = old != null && old.getLong("route").longValue() == r.route();
            List<Stop> routeStops = stops.getOrDefault(r.route(), List.of());
            if (routeStops.isEmpty()) {
                throw ApiException.badRequest("У маршрута {route} нет остановок", "route", route.getString("route_number"));
            }
            // период действия маршрута пересекается с периодом маршрута рейса (отправление - прибытие по плану):
            // текущая дата не участвует, план вносится и задним числом
            LocalDate beg = RouteService.localDate(route, "dbeg");
            LocalDate end = RouteService.localDate(route, "dend");
            LocalDate from = r.plannedDt().atZoneSameInstant(ZoneId.systemDefault()).toLocalDate();
            LocalDate to = r.plannedDt().plusMinutes(routeStops.get(routeStops.size() - 1).minutes())
                    .atZoneSameInstant(ZoneId.systemDefault()).toLocalDate();
            if (!sameRoute && ((end != null && end.isBefore(from)) || (beg != null && beg.isAfter(to)))) {
                throw ApiException.badRequest("Маршрут {route} не действует в период маршрута рейса",
                        "route", route.getString("route_number"));
            }
        }
        for (int i = 1; i < routes.size(); i++) {
            RouteBody r = routes.get(i);
            if (isCancelled(r, existing)) {
                continue;
            }
            Stop start = stops.get(r.route()).get(0);
            OffsetDateTime earliest = null;
            for (int j = 0; j < i; j++) {
                RouteBody before = routes.get(j);
                if (isCancelled(before, existing)) {
                    continue;
                }
                OffsetDateTime at = timeAt(before, stops.get(before.route()), start);
                if (at != null && (earliest == null || at.isBefore(earliest))) {
                    earliest = at;
                }
            }
            String number = routeRecs.get(r.route()).getString("route_number");
            if (earliest == null) {
                throw ApiException.badRequest(
                        "Маршрут {route} не начинается на промежуточной или конечной остановке ни одного маршрута перед ним",
                        "route", number);
            }
            if (r.plannedDt().isBefore(earliest)) {
                throw ApiException.badRequest("Плановое отправление маршрута {route} - не раньше {time}",
                        "route", number, "time", earliest);
            }
        }
    }

    private static boolean isCancelled(RouteBody r, Map<Long, DbRec> existing) {
        DbRec old = r.id() == null ? null : existing.get(r.id());
        return old != null && old.getLong("trip_status_type") == TripStatus.CANCELLED;
    }

    /**
     * Самое раннее плановое время, когда маршрут рейса before бывает на станции остановки start или на станции её
     * участка: прибытие на промежуточную или конечную остановку по расписанию; начальная остановка не считается -
     * маршрут, который начинается там же, не продолжает before; не бывает - null.
     */
    private static OffsetDateTime timeAt(RouteBody before, List<Stop> beforeStops, Stop start) {
        int first = beforeStops.get(0).minutes();
        OffsetDateTime res = null;
        for (Stop s : beforeStops.subList(1, beforeStops.size())) {
            boolean same = s.station() == start.station()
                    || (s.section() != null && s.section().equals(start.section()));
            if (!same) {
                continue;
            }
            OffsetDateTime at = before.plannedDt().plusMinutes(s.minutes() - first);
            if (res == null || at.isBefore(res)) {
                res = at;
            }
        }
        return res;
    }

    /**
     * Остановки маршрутов по порядку: route - остановки; время - от отправления маршрута
     * ({@link RouteService#stopMinutes}).
     */
    private Map<Long, List<Stop>> stopsOf(List<Long> routes) throws Exception {
        Map<Long, List<Stop>> res = new HashMap<>();
        if (routes.isEmpty()) {
            return res;
        }
        Map<Long, List<DbRec>> byRoute = UtDb.collectGroupBy_records(
                db.loadSql(TripSql.stops(), Map.of("routes", routes)), "route");
        for (Map.Entry<Long, List<DbRec>> e : byRoute.entrySet()) {
            List<DbRec> stations = e.getValue();
            List<DbRec> stops = stations.stream().filter(s -> s.getBoolean("have_stop")).toList();
            List<Integer> minutes = RouteService.stopMinutes(stations);
            List<Stop> list = new ArrayList<>();
            for (int i = 0; i < stops.size(); i++) {
                DbRec s = stops.get(i);
                list.add(new Stop(s.getLong("id"), s.getLong("station"), s.getLong("section"),
                        i < minutes.size() ? minutes.get(i) : 0));
            }
            res.put(e.getKey(), list);
        }
        return res;
    }

    /**
     * Маршруты рейса, с остановки которых начинается маршрут рейса route: неотменённые маршруты рейса перед ним,
     * которые бывают на его начальной станции или станции её участка.
     */
    private List<DbRec> sources(DbRec route) throws Exception {
        List<DbRec> before = tripRoutes(route.getLong("trip")).stream()
                .filter(r -> r.getInt("seq") < route.getInt("seq"))
                .filter(r -> r.getLong("trip_status_type") != TripStatus.CANCELLED)
                .toList();
        List<Long> routeIds = new ArrayList<>(before.stream().map(r -> r.getLong("route")).distinct().toList());
        routeIds.add(route.getLong("route"));
        Map<Long, List<Stop>> stops = stopsOf(routeIds);
        List<Stop> own = stops.getOrDefault(route.getLong("route"), List.of());
        if (own.isEmpty()) {
            return List.of();
        }
        List<DbRec> res = new ArrayList<>();
        for (DbRec r : before) {
            RouteBody b = new RouteBody(r.getLong("id"), r.getLong("route"), r.getDateTimeTZ("planned_dt"));
            List<Stop> s = stops.getOrDefault(r.getLong("route"), List.of());
            if (!s.isEmpty() && timeAt(b, s, own.get(0)) != null) {
                res.add(r);
            }
        }
        return res;
    }

    private boolean isUsed(long tripRoute) throws Exception {
        return db.loadSqlRec(TripSql.routeData(), Map.of("tripRoute", tripRoute)).getBoolean("used");
    }

    // --- просмотр

    /** Рейс целиком (GET /trips/{id}/crew): маршруты рейса по порядку, у каждого - состав, бригада и операции. */
    public TripCard card(long id) throws Exception {
        requireVisible(id);
        DbRec trip = tripRec(id);
        TripCard res = new TripCard();
        TripCard.Trip t = new TripCard.Trip();
        t.setId(id);
        t.setTripStatusType(trip.getLong("trip_status_type"));
        t.setPlannedDt(trip.getDateTimeTZ("planned_dt"));
        t.setArrival(trip.getDateTimeTZ("arrival"));
        List<TripCrew> routes = new ArrayList<>();
        List<WagonProblem> problems = new ArrayList<>();
        List<String> numbers = new ArrayList<>();
        for (DbRec r : tripRoutes(id)) {
            TripCrew crew = loadRoute(r);
            routes.add(crew);
            problems.addAll(crew.getProblems());
            numbers.add(r.getString("route_number"));
            if (t.getNextTripRoute() == null && r.getLong("trip_status_type") == TripStatus.PLANNED) {
                t.setNextTripRoute(r.getLong("id"));
            }
        }
        t.setRouteNumbers(String.join(" → ", numbers));
        t.setDepartureStation(routes.isEmpty() ? null : routes.get(0).getTripRoute().getDepartureStation());
        res.setTrip(t);
        res.setTripRoutes(routes);
        res.setProblems(problems);
        return res;
    }

    /** Маршрут рейса (GET /trip-routes/{id}/crew): состав, бригада рейса и операции с составом. */
    public TripCrew routeCrew(long tripRoute) throws Exception {
        requireRoute(tripRoute);
        return loadRoute(tripRoute);
    }

    /**
     * Проводники для набора в бригаду: узла станции отправления первого маршрута рейса и уже назначенные. Занятый в
     * пересекающемся по времени рейсе - в списке с пометкой busy, этим рейсом и временем его прибытия; назначить его не
     * даст requireFree. У остальных - рейс, после которого они освободятся к отправлению, и время его прибытия.
     */
    public List<ConductorCandidate> conductorCandidates(long id) throws Exception {
        requireVisible(id);
        DbRec trip = tripRec(id);
        List<TripCrew.Member> crew = members(id, Map.of());
        Map<String, Object> params = new HashMap<>();
        params.put("trip", id);
        Long departure = departureStation(id);
        params.put("staff", departure == null ? List.of() : sectionService.staff(departure));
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
            boolean assigned = crew.stream()
                    .anyMatch(m -> m.getUsr().getId() == usr && m.getCrewDutyType() == CrewDuty.CONDUCTOR);
            List<DbRec> busy = others.getOrDefault(usr, List.of());
            // пересекающийся рейс, а если его нет - рейс, который закончится последним из тех, что идут до отправления
            DbRec before = null;
            boolean overlap = false;
            for (DbRec o : busy) {
                OffsetDateTime until = o.getDateTimeTZ("arrival");
                if (until == null) {
                    continue;
                }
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
     * Сотрудники для должности ЛНП или ПЭМ: включённые, с такой ролью. Занятые в пересекающемся по времени рейсе тоже
     * в списке - с этим рейсом и временем, до которого заняты; назначить их не даст requireFree.
     */
    public List<StaffCandidate> staffCandidates(long id, long duty) throws Exception {
        requireVisible(id);
        List<StaffCandidate> staff = db.loadSql(TripSql.staffCandidates(),
                Map.of("role", roleOf(duty), "ourOrganization", ourOrganization.id()), StaffCandidate.class);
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

    // --- бригада рейса

    /**
     * Бригада рейса: ЛНП, ПЭМ и проводники одной операцией; только у рейса в статусе «план». ЛНП и ПЭМ меняет
     * планировщик вагонов, проводников - планировщик проводников; то, что не изменилось, право не проверяет. Проводник,
     * которого нет в списке, уходит из бригады и из планов ответственных всех маршрутов рейса; новые проводники -
     * нераспределённые.
     */
    @Transactional
    public TripCard setCrew(long id, CrewBody body) throws Exception {
        actionLog.start(LogActionType.CREW);
        CurrentUser me = currentUserService.get();
        DbRec trip = requirePlanEdit(id, isWagonPlanner(me) || isCrewPlanner(me),
                "Бригаду рейса меняют планировщик вагонов и планировщик проводников");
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
            throw ApiException.forbidden("ЛНП и ПЭМ назначает планировщик вагонов");
        }
        if (!conductors.equals(keep) && !isCrewPlanner(me)) {
            throw ApiException.forbidden("Проводников рейса набирает планировщик проводников");
        }
        Set<Long> removed = new HashSet<>();
        Set<Long> changed = new HashSet<>();
        try {
            // сначала уходят снятые проводники: сотрудник может перейти из проводников в ЛНП или ПЭМ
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
            dropFromPlans(id, removed);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        changed.forEach(currentUserService::evict);
        return card(id);
    }

    /** Убрать сотрудников removed из планов ответственных маршрутов рейса в статусе «план» и «выполняется». */
    private void dropFromPlans(long trip, Set<Long> removed) throws Exception {
        if (removed.isEmpty()) {
            return;
        }
        for (DbRec r : tripRoutes(trip)) {
            if (ACTIVE.contains(r.getLong("trip_status_type"))) {
                tripResponsibleService.dropFromPlans(loadRoute(r), removed);
            }
        }
    }

    /** Из removed убираются сотрудники, у которых в бригаде рейса осталась другая должность: из планов они не уходят. */
    private void keepStillInCrew(long id, Set<Long> removed) throws Exception {
        for (Iterator<Long> it = removed.iterator(); it.hasNext(); ) {
            if (!db.loadList("trip_crew", Map.of("trip", id, "usr", it.next())).isEmpty()) {
                it.remove();
            }
        }
    }

    /** Должности, которые меняет {@link #saveCrewDuties}: ЛНП и ПЭМ. */
    private static final List<Long> DUTIES = List.of(CrewDuty.LNP, CrewDuty.PEM);

    /**
     * ЛНП и ПЭМ рейса и кем их можно заменить (GET /trips/{id}/crew-duties): сотрудники с ролью ЛНП или ПЭМ; занятые в
     * пересекающемся по времени рейсе - с пометкой. Станции - остановки неотменённых маршрутов рейса по порядку.
     */
    public TripCrewDuties crewDuties(long id) throws Exception {
        requireVisible(id);
        CurrentUser me = currentUserService.get();
        DbRec trip = tripRec(id);
        TripCrewDuties res = new TripCrewDuties();
        res.setTrip(id);
        long status = trip.getLong("trip_status_type");
        res.setTripStatusType(status);
        res.setPlan(status == TripStatus.PLANNED);
        res.setPlannedDt(trip.getDateTimeTZ("planned_dt"));
        OffsetDateTime departed = departed(id);
        OffsetDateTime arrived = trip.getDateTimeTZ("arrived_dt");
        res.setDepartedDt(departed);
        res.setArrivedDt(arrived);
        res.setReadonlyReason(crewDutiesReadonly(id, me, status));

        Map<Long, DbRec> current = new HashMap<>();
        List<DbRec> dutyRows = db.loadSql(TripSql.dutyRows(), Map.of("trip", id, "duties", DUTIES));
        res.setLastChangeDt(lastChange(dutyRows, departed, arrived));
        for (DbRec r : dutyRows) {
            if (isCurrentRow(r, arrived)) {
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

        // станции рейса: остановки маршрутов рейса по порядку, без повтора станции подряд
        List<Long> stations = new ArrayList<>();
        List<OffsetDateTime> times = new ArrayList<>();
        for (DbRec r : tripRoutes(id)) {
            if (r.getLong("trip_status_type") == TripStatus.CANCELLED) {
                continue;
            }
            TripCrew.Route route = routeOf(r);
            for (int i = 0; i < route.getStops().size(); i++) {
                Long station = route.getStops().get(i);
                if (!stations.isEmpty() && stations.get(stations.size() - 1).equals(station)) {
                    continue;
                }
                stations.add(station);
                times.add(route.getStopTimes().get(i));
            }
        }
        res.setStations(stations);
        res.setStopTimes(times);
        Map<Long, List<Long>> crewDuty = new HashMap<>();
        for (TripCrew.Member m : members(id, Map.of())) {
            crewDuty.computeIfAbsent(m.getUsr().getId(), k -> new ArrayList<>()).add(m.getCrewDutyType());
        }
        // вся бригада рейса: проводник без роли виден, но назначить его нельзя
        List<Long> held = new ArrayList<>(crewDuty.keySet());
        List<CrewDutyCandidate> staff = db.loadSql(TripSql.dutyCandidates(),
                Map.of("current", held, "ourOrganization", ourOrganization.id()), CrewDutyCandidate.class);
        // кто сейчас в узле каждой станции рейса (фактическое расположение): смена идёт в рейсе, станцию выбирают из
        // остановок
        Map<Long, Set<Long>> stationStaff = new LinkedHashMap<>();
        for (Long station : stations) {
            if (!stationStaff.containsKey(station)) {
                stationStaff.put(station, new HashSet<>(sectionService.staff(station)));
            }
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
            c.setDepotStations(stationStaff.keySet().stream()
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
     * Время последней смены ЛНП или ПЭМ после отправления: открытие строки позже отправления или закрытие строки не
     * прибытием рейса; null - смен не было.
     */
    private static OffsetDateTime lastChange(List<DbRec> rows, OffsetDateTime departed, OffsetDateTime arrived) {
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

    /** Строка бригады действует: не закрыта, а в выполненном рейсе закрыта прибытием (не сменой). */
    private static boolean isCurrentRow(DbRec row, OffsetDateTime arrived) {
        OffsetDateTime dend = row.getDateTimeTZ("dend");
        return dend == null || (arrived != null && dend.isEqual(arrived));
    }

    /** Почему пользователь не может менять ЛНП и ПЭМ; может - null. */
    private String crewDutiesReadonly(long id, CurrentUser me, long status) throws Exception {
        if (!isWagonPlanner(me) && !wasChief(id, me)) {
            return "ЛНП и ПЭМ меняют ЛНП рейса, в том числе бывший, и планировщик вагонов";
        }
        if (status == TripStatus.CANCELLED) {
            return "Рейс отменён";
        }
        return null;
    }

    /**
     * Заменить или снять ЛНП и ПЭМ (PUT /trips/{id}/crew-duties). Рейс в статусе «план» - план: строки бригады
     * заменяются, смена действует с планового отправления. Отправившийся рейс - факт: сменённый закрывается временем
     * смены (dend), новый открывается им (dbeg); снять без замены - закрыть. Время смены - не в будущем, позже
     * отправления первого маршрута рейса и раньше прибытия рейса. Меняют ЛНП этого рейса, планировщик вагонов и
     * администратор. Новый сотрудник - свободный в рейсе, пересекающемся по времени; в выполняющемся рейсе он
     * переходит в расположение «рейс» на выполняющемся маршруте рейса.
     */
    @Transactional
    public TripCrewDuties saveCrewDuties(long id, CrewDutiesBody body) throws Exception {
        actionLog.start(LogActionType.CREW);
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
        OffsetDateTime departed = departed(id);
        OffsetDateTime arrived = trip.getDateTimeTZ("arrived_dt");
        if (fact && departed != null && !time.isAfter(departed)) {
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
                        .filter(r -> r.getLong("crew_duty_type") == duty && isCurrentRow(r, arrived)).findFirst()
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
            Long inProgress = inProgressRoute(id);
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
                if (fact && status == TripStatus.IN_PROGRESS && inProgress != null) {
                    usrLocationJournal.move(List.of(user), time, LocationType.TRIP, null, inProgress);
                }
            }
            for (Iterator<Long> it = removed.iterator(); it.hasNext(); ) {
                if (isCurrentMember(id, it.next(), arrived)) {
                    it.remove();
                }
            }
            dropFromPlans(id, removed);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        changed.forEach(currentUserService::evict);
        return crewDuties(id);
    }

    /**
     * Отменить последнюю смену ЛНП или ПЭМ после отправления (DELETE /trips/{id}/crew-duties): строки, открытые этой
     * сменой, удаляются, строки, закрытые ею, открываются снова; расположение вновь назначенного возвращается. Смена -
     * всё, что записано одним временем (ЛНП и ПЭМ вместе). Права и статус - как у {@link #saveCrewDuties}; исправить
     * ошибочную смену - отменить и записать верную.
     */
    @Transactional
    public TripCrewDuties cancelCrewDutiesChange(long id) throws Exception {
        actionLog.start(LogActionType.CREW);
        CurrentUser me = currentUserService.get();
        requireTrip(id);
        DbRec trip = tripRec(id);
        long status = trip.getLong("trip_status_type");
        String reason = crewDutiesReadonly(id, me, status);
        if (reason != null) {
            throw ApiException.forbidden(reason);
        }
        OffsetDateTime arrived = trip.getDateTimeTZ("arrived_dt");
        List<DbRec> rows = db.loadSql(TripSql.dutyRows(), Map.of("trip", id, "duties", DUTIES));
        OffsetDateTime last = status == TripStatus.PLANNED ? null : lastChange(rows, departed(id), arrived);
        if (last == null) {
            throw ApiException.conflict("Смен ЛНП и ПЭМ после отправления не было");
        }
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
    private boolean isCurrentMember(long id, long usr, OffsetDateTime arrived) throws Exception {
        for (DbRec r : db.loadList("trip_crew", Map.of("trip", id, "usr", usr))) {
            if (isCurrentRow(r, arrived)) {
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
     * Назначить на должность ЛНП или ПЭМ сотрудника user (null - снять с должности) без проверки прав; notRequired -
     * записать должность строкой без сотрудника («не требуется»). Снятый с должности попадает в removed - его убирают
     * из планов ответственных.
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

    // --- отправление и прибытие маршрута рейса

    /**
     * Отметить отправление маршрута рейса (Ф-РЕЙ-03): маршрут рейса - «выполняется», вагоны состава - «в рейсе» и «в
     * пути»; отправление первого маршрута рейса - бригада заступает на дежурство. Отработка плана ответственных на
     * маршрут рейса: ответственные вагонов временем отправления - по плану или по правке в окне отправления, вагон без
     * плана - без ответственных; план - «отработан». В расположение «рейс» на этом маршруте рейса переходят
     * ответственные за его вагоны и сотрудники бригады, которые ещё не едут другим маршрутом этого рейса.
     */
    @Transactional
    public TripCrew depart(long tripRoute, MarkBody body) throws Exception {
        actionLog.start(LogActionType.DEPART);
        CurrentUser me = currentUserService.get();
        DbRec route = requireRoute(tripRoute);
        long trip = route.getLong("trip");
        requireChief(trip, me, "Отправление отмечает ЛНП этого рейса");
        if (route.getLong("trip_status_type") != TripStatus.PLANNED) {
            throw ApiException.conflict("Отправление отмечается только у маршрута рейса в статусе «План»");
        }
        List<DbRec> sources = sources(route);
        if (!sources.isEmpty() && sources.stream().allMatch(r -> r.getLong("trip_status_type") == TripStatus.PLANNED)) {
            throw ApiException.conflict(
                    "Сначала отметьте отправление маршрута рейса {route}, с остановки которого начинается этот",
                    "route", sources.get(0).getString("route_number"));
        }
        requireReady(tripRoute);
        TripCrew crew = loadRoute(tripRoute);

        OffsetDateTime time = body.time() == null ? OffsetDateTime.now() : body.time();
        if (time.isAfter(OffsetDateTime.now())) {
            throw ApiException.badRequest("Укажите время не позже текущего");
        }
        OffsetDateTime lastFact = journal.lastFact(tripRoute);
        if (lastFact != null && !time.isAfter(lastFact)) {
            throw ApiException.badRequest("Отправление должно быть позже последней прицепки или отцепки маршрута рейса");
        }
        boolean first = tripRoutes(trip).stream().noneMatch(r -> r.getDateTimeTZ("departed_dt") != null);
        db.updateRec("trip_route", Map.of("id", tripRoute, "trip_status_type", TripStatus.IN_PROGRESS,
                "departed_dt", time, "departure_marked_dt", OffsetDateTime.now()));
        actionLog.add(ActionLog.TRIP_ROUTE, tripRoute, LogChangeType.DEPARTED);
        for (TripCrew.Wagon w : crew.getWagons()) {
            if (w.isRiding()) {
                wagonJournal.moveKeepResponsible(w.getWagon(), time, LocationType.TRIP, null, tripRoute,
                        WagonStatus.IN_TRIP);
            }
        }
        if (first) {
            db.updateRec("trip_crew", Map.of("dbeg", time), nullParam("trip", trip, "dbeg"));
        }
        tripResponsibleService.markDeparture(loadRoute(tripRoute), time, body.responsibles());
        usrLocationJournal.move(riders(trip, loadRoute(tripRoute)), time, LocationType.TRIP, null, tripRoute);
        recalc(trip);
        evictCrew(trip);
        return loadRoute(tripRoute);
    }

    /**
     * Кто едет маршрутом рейса при его отправлении: ответственные за его вагоны (бригада рейса) и сотрудники бригады,
     * которые не едут сейчас другим маршрутом этого рейса.
     */
    private List<Long> riders(long trip, TripCrew crew) throws Exception {
        List<Long> usrs = crewUsrs(trip);
        if (usrs.isEmpty()) {
            return List.of();
        }
        Set<Long> travelling = new HashSet<>(UtDb.<Long>uniqueValues(db.loadSql(TripSql.travelling(),
                Map.of("usrs", usrs, "trip", trip)), "usr"));
        Set<Long> res = new LinkedHashSet<>();
        for (TripCrew.Member m : crew.getCrew()) {
            long usr = m.getUsr().getId();
            if (!m.getWagons().isEmpty() || !travelling.contains(usr)) {
                res.add(usr);
            }
        }
        return new ArrayList<>(res);
    }

    /**
     * Отметить прибытие маршрута рейса (Ф-РЕЙ-04): маршрут рейса - «выполнен», вагоны, которые едут в составе, - на
     * станции прибытия и «в простое», их участие в маршруте рейса закрывается; вагоны остаются в поезде. Отработка
     * плана ответственных после маршрута рейса; вносятся участки пробега. Сотрудники, которые ехали этим маршрутом
     * рейса, - на станции прибытия; прибытие последнего маршрута рейса заканчивает дежурство бригады. Вагоны,
     * отцепленные в пути, не меняются.
     */
    @Transactional
    public TripCrew arrive(long tripRoute, MarkBody body) throws Exception {
        actionLog.start(LogActionType.ARRIVE);
        CurrentUser me = currentUserService.get();
        DbRec route = requireRoute(tripRoute);
        long trip = route.getLong("trip");
        requireChief(trip, me, "Прибытие отмечает ЛНП этого рейса");
        if (route.getLong("trip_status_type") != TripStatus.IN_PROGRESS) {
            throw ApiException.conflict("Прибытие отмечается только у маршрута рейса в статусе «Выполняется»");
        }
        OffsetDateTime time = body.time() == null ? OffsetDateTime.now() : body.time();
        if (time.isAfter(OffsetDateTime.now())) {
            throw ApiException.badRequest("Укажите время не позже текущего");
        }
        OffsetDateTime departed = route.getDateTimeTZ("departed_dt");
        if (departed != null && !time.isAfter(departed)) {
            throw ApiException.badRequest("Прибытие должно быть позже отправления");
        }
        TripCrew crew = loadRoute(tripRoute);
        if (crew.getChanges().stream().anyMatch(c -> c.getKind() == TripRouteWagonKind.PLAN)) {
            throw ApiException.conflict("Отметьте или отмените плановые прицепки и отцепки маршрута рейса");
        }
        Long station = crew.getTripRoute().getArrivalStation();
        if (station == null) {
            throw ApiException.conflict("У маршрута нет станции прибытия");
        }

        db.updateRec("trip_route", Map.of("id", tripRoute, "trip_status_type", TripStatus.DONE, "arrived_dt", time,
                "arrival_marked_dt", OffsetDateTime.now()));
        actionLog.add(ActionLog.TRIP_ROUTE, tripRoute, LogChangeType.ARRIVED);
        for (TripCrew.Wagon w : crew.getWagons()) {
            if (!w.isRiding()) {
                continue;
            }
            wagonJournal.moveKeepResponsible(w.getWagon(), time, LocationType.STATION, station, null,
                    WagonStatus.IN_IDLE);
            Long attach = journal.attachOf(tripRoute, w.getWagon(), time);
            if (attach != null) {
                wagonRun.addSegment(tripRoute, attach, null);
            }
        }
        // прибытие закрывает участие вагонов в маршруте рейса
        journal.applyFact(tripRoute, time);
        journal.rebuildPlan(tripRoute);
        Set<Long> riding = UtDb.uniqueValues(db.loadSql(TripSql.onRoute(), Map.of("tripRoute", tripRoute)), "usr");
        usrLocationJournal.arrive(new ArrayList<>(riding), time, station);
        boolean last = tripRoutes(trip).stream().filter(r -> r.getLong("id") != tripRoute)
                .allMatch(r -> r.getLong("trip_status_type") == TripStatus.DONE
                        || r.getLong("trip_status_type") == TripStatus.CANCELLED);
        if (last) {
            db.updateRec("trip_crew", Map.of("dend", time), nullParam("trip", trip, "dend"));
        }
        tripResponsibleService.markArrival(loadRoute(tripRoute), time, body.responsibles());
        recalc(trip);
        evictCrew(trip);
        return loadRoute(tripRoute);
    }

    /**
     * Ответственные за вагоны маршрута рейса (GET /trip-routes/{id}/responsibles, Ф-РЕЙ-08): вагоны состава, их
     * ответственные слоя layer и кого можно назначить; readonlyReason - почему сотрудник не может менять.
     *
     * @param layer TripResponsibleLayer; null - TRIP
     */
    public TripResponsibles responsibles(long tripRoute, Integer layer) throws Exception {
        CurrentUser me = currentUserService.get();
        DbRec route = requireRoute(tripRoute);
        return tripResponsibleService.view(loadRoute(tripRoute), layerOf(layer),
                responsiblesReadonly(route.getLong("trip"), me));
    }

    /**
     * Сменить ответственных за вагоны маршрута рейса (POST /trip-routes/{id}/responsibles, Ф-РЕЙ-08) у вагонов, где
     * состав отличается от показанного: план на маршрут рейса (до отправления) и план после него - планом,
     * ответственных в пути и после прибытия - фактом одним временем. Меняют ЛНП рейса, планировщики вагонов и
     * проводников, администратор.
     *
     * @throws ApiException 403 - нет права; 409 - слой не меняется в этом статусе; 400 - время, вагон или сотрудник
     *                      неверны
     */
    @Transactional
    public TripResponsibles saveResponsibles(long tripRoute, ResponsiblesBody body) throws Exception {
        actionLog.start(LogActionType.RESPONSIBLES);
        CurrentUser me = currentUserService.get();
        DbRec route = requireRoute(tripRoute);
        String reason = responsiblesReadonly(route.getLong("trip"), me);
        if (reason != null) {
            throw ApiException.forbidden(reason);
        }
        int layer = layerOf(body.layer());
        TripCrew crew = loadRoute(tripRoute);
        boolean fact = layer == TripResponsibleLayer.FACT
                || (layer == TripResponsibleLayer.TRIP
                && crew.getTripRoute().getTripStatusType() != TripStatus.PLANNED);
        OffsetDateTime time = fact ? ActTime.check(body.time()) : null;
        tripResponsibleService.save(crew, layer, time, body.wagons());
        evictCrew(route.getLong("trip"));
        return tripResponsibleService.view(loadRoute(tripRoute), layer, null);
    }

    /** Почему сотрудник не может менять ответственных за вагоны рейса; может - null. Статус - отдельно. */
    private String responsiblesReadonly(long trip, CurrentUser me) throws Exception {
        boolean allowed = me.hasRole(RoleType.ADMIN) || me.hasRole(RoleType.WAGON_PLANNER)
                || me.hasRole(RoleType.CREW_PLANNER) || isChief(trip, me);
        return allowed ? null : "Ответственных за вагоны меняют ЛНП рейса и планировщики";
    }

    private static int layerOf(Integer layer) {
        if (layer == null) {
            return TripResponsibleLayer.TRIP;
        }
        if (layer != TripResponsibleLayer.TRIP && layer != TripResponsibleLayer.AFTER
                && layer != TripResponsibleLayer.ARRIVAL && layer != TripResponsibleLayer.FACT) {
            throw ApiException.badRequest("Неизвестный слой ответственных: {layer}; сервер, возможно, не обновлён",
                    "layer", layer);
        }
        return layer;
    }

    /** Сколько после отметки отправления или прибытия её можно исправить или отменить. */
    public static final Duration MARK_EDIT_PERIOD = Duration.ofMinutes(10);

    /** Отметка отправления или прибытия: колонки маршрута рейса, статус с отметкой и без неё. */
    private enum Mark {
        DEPART("departed_dt", "departure_marked_dt", "dbeg", TripStatus.IN_PROGRESS,
                TripStatus.PLANNED, WagonResponsibleTripPoint.DEPARTURE, "отправления"),
        ARRIVE("arrived_dt", "arrival_marked_dt", "dend", TripStatus.DONE,
                TripStatus.IN_PROGRESS, WagonResponsibleTripPoint.ARRIVAL, "прибытия");

        final String time;
        final String marked;
        /** колонка trip_crew, которую ставит отметка первого отправления или последнего прибытия рейса */
        final String crewColumn;
        final long status;
        final long statusBefore;
        /** стадия маршрута рейса в журнале ответственных: WagonResponsibleTripPoint */
        final int point;
        final String text;

        Mark(String time, String marked, String crewColumn, long status, long statusBefore, int point,
             String text) {
            this.time = time;
            this.marked = marked;
            this.crewColumn = crewColumn;
            this.status = status;
            this.statusBefore = statusBefore;
            this.point = point;
            this.text = text;
        }
    }

    /**
     * Исправить время отправления маршрута рейса (Ф-РЕЙ-03): в течение {@link #MARK_EDIT_PERIOD} после отметки, ЛНП
     * рейса. Новое время - раньше первого изменения вагонов после отправления (отцепки, прицепки, передачи).
     */
    @Transactional
    public TripCrew retimeDeparture(long tripRoute, MarkBody body) throws Exception {
        actionLog.start(LogActionType.MARK_EDIT);
        return retime(tripRoute, body, Mark.DEPART);
    }

    /** Исправить время прибытия маршрута рейса (Ф-РЕЙ-04): как {@link #retimeDeparture}; прибытие - позже отправления. */
    @Transactional
    public TripCrew retimeArrival(long tripRoute, MarkBody body) throws Exception {
        actionLog.start(LogActionType.MARK_EDIT);
        return retime(tripRoute, body, Mark.ARRIVE);
    }

    /**
     * Отменить отправление маршрута рейса (Ф-РЕЙ-03): в течение {@link #MARK_EDIT_PERIOD} после отметки, ЛНП рейса.
     * Маршрут рейса - снова «план», записи журналов вагонов, открытые отправлением, удаляются, план ответственных на
     * маршрут рейса - снова «ожидает». Если после отправления были изменения (отцепка, прицепка, передача, смена
     * ответственных), отмены нет.
     */
    @Transactional
    public TripCrew cancelDeparture(long tripRoute) throws Exception {
        actionLog.start(LogActionType.MARK_CANCEL);
        return cancelMark(tripRoute, Mark.DEPART);
    }

    /**
     * Отменить прибытие маршрута рейса (Ф-РЕЙ-04): как {@link #cancelDeparture}; маршрут рейса - снова «выполняется»,
     * участие вагонов в маршруте рейса снова открыто, план ответственных после маршрута рейса - снова «ожидает».
     * Прибытие не отменяется, если после него вагоны прицепили к другому маршруту рейса по факту.
     */
    @Transactional
    public TripCrew cancelArrival(long tripRoute) throws Exception {
        actionLog.start(LogActionType.MARK_CANCEL);
        return cancelMark(tripRoute, Mark.ARRIVE);
    }

    private TripCrew retime(long tripRoute, MarkBody body, Mark mark) throws Exception {
        DbRec route = requireMarkEditable(tripRoute, mark);
        long trip = route.getLong("trip");
        OffsetDateTime time = body.time();
        if (time == null || time.isAfter(OffsetDateTime.now())) {
            throw ApiException.badRequest("Укажите время не позже текущего");
        }
        OffsetDateTime departed = route.getDateTimeTZ("departed_dt");
        if (mark == Mark.ARRIVE && !time.isAfter(departed)) {
            throw ApiException.badRequest("Прибытие должно быть позже отправления");
        }
        DbRec change = changeAfter(route, mark);
        if (change != null && !time.isBefore(change.getDateTimeTZ("dbeg"))) {
            throw ApiException.badRequest("Время должно быть раньше изменения «{change}» после отметки",
                    "change", change.getString("number"));
        }
        if (mark == Mark.DEPART) {
            DbRec crewChange = crewChangeAfterDeparture(trip, route);
            if (crewChange != null && !time.isBefore(crewChange.getDateTimeTZ("dbeg"))) {
                throw ApiException.badRequest("Время должно быть раньше смены ЛНП или ПЭМ после отправления");
            }
        }
        OffsetDateTime since = route.getDateTimeTZ(mark.time);
        for (WagonJournal.Opened opened : opened(route, mark)) {
            wagonJournal.retime(opened, time);
        }
        tripResponsibleService.retimeMarks(tripRoute, mark.point, routeWagons(tripRoute), since, time);
        db.updateRec("trip_crew", Map.of(mark.crewColumn, time), Map.of("trip", trip, mark.crewColumn, since));
        usrLocationJournal.retime(crewUsrs(trip), since, time);
        db.updateRec("trip_route", Map.of("id", tripRoute, mark.time, time));
        actionLog.add(ActionLog.TRIP_ROUTE, tripRoute, LogChangeType.CHANGED);
        if (mark == Mark.ARRIVE) {
            journal.applyFact(tripRoute, time.isBefore(since) ? time : since);
            journal.rebuildPlan(tripRoute);
        }
        evictCrew(trip);
        return loadRoute(tripRoute);
    }

    private TripCrew cancelMark(long tripRoute, Mark mark) throws Exception {
        DbRec route = requireMarkEditable(tripRoute, mark);
        long trip = route.getLong("trip");
        DbRec change = changeAfter(route, mark);
        if (change != null) {
            // ключ - свой у каждой отметки: слово отметки в переводе меняет форму
            throw ApiException.conflict("После отметки " + mark.text + " были изменения («{change}»: отцепка, прицепка, "
                    + "порядок и нумерация вагонов, передача или смена ответственных) - сначала отмените их",
                    "change", change.getString("number"));
        }
        if (mark == Mark.DEPART && crewChangeAfterDeparture(trip, route) != null) {
            throw ApiException.conflict("После отправления менялись ЛНП или ПЭМ - сначала отмените эти смены");
        }
        OffsetDateTime since = route.getDateTimeTZ(mark.time);
        if (mark == Mark.ARRIVE) {
            // отмена прибытия снимает участки пробега, внесённые прибытием: у вагонов, доехавших до станции прибытия
            for (DbRec row : db.loadList("trip_route_wagon", Map.of("trip_route", tripRoute,
                    "kind", TripRouteWagonKind.FACT, "dend", since))) {
                Long attach = journal.attachOf(tripRoute, row.getLong("wagon"), since);
                if (attach != null) {
                    wagonRun.removeSegment(tripRoute, attach);
                }
            }
        }
        for (WagonJournal.Opened opened : opened(route, mark)) {
            wagonJournal.undo(opened);
        }
        // отработка плана ответственных отменяется: факты отметки удаляются, план - снова «ожидает»
        tripResponsibleService.unmark(tripRoute, mark.point, routeWagons(tripRoute), since);
        Map<String, Object> crewValues = new HashMap<>();
        crewValues.put(mark.crewColumn, null);
        db.updateRec("trip_crew", crewValues, Map.of("trip", trip, mark.crewColumn, since));
        usrLocationJournal.undo(crewUsrs(trip), since);
        Map<String, Object> values = new HashMap<>();
        values.put("id", tripRoute);
        values.put("trip_status_type", mark.statusBefore);
        values.put(mark.time, null);
        values.put(mark.marked, null);
        db.updateRec("trip_route", values);
        actionLog.add(ActionLog.TRIP_ROUTE, tripRoute, LogChangeType.CHANGED);
        if (mark == Mark.ARRIVE) {
            // участие вагонов, закрытое прибытием, снова открыто
            journal.applyFact(tripRoute, since);
            journal.rebuildPlan(tripRoute);
        }
        recalc(trip);
        evictCrew(trip);
        return loadRoute(tripRoute);
    }

    /** Сотрудники бригады рейса: все строки бригады, в том числе у отправленного и прибывшего рейса. */
    private List<Long> crewUsrs(long trip) throws Exception {
        return db.loadList("trip_crew", Map.of("trip", trip)).stream()
                .map(r -> r.getLong("usr")).filter(Objects::nonNull).distinct().toList();
    }

    /** Вагоны маршрута рейса: все, кто был в его составе по факту, без повторов. */
    private List<Long> routeWagons(long tripRoute) throws Exception {
        return db.loadList("trip_route_wagon", Map.of("trip_route", tripRoute, "kind", TripRouteWagonKind.FACT))
                .stream().map(r -> r.getLong("wagon")).distinct().toList();
    }

    /**
     * Записи журналов, открытые отметкой: текущие записи вагонов маршрута рейса с началом во время отметки.
     * Отправление открыло расположение «в рейсе» этого маршрута рейса, прибытие - расположение на станции.
     */
    private List<WagonJournal.Opened> opened(DbRec route, Mark mark) throws Exception {
        OffsetDateTime since = route.getDateTimeTZ(mark.time);
        List<Long> wagons = routeWagons(route.getLong("id"));
        List<WagonJournal.Opened> res = new ArrayList<>();
        if (wagons.isEmpty()) {
            return res;
        }
        Map<String, Object> params = new HashMap<>();
        params.put("wagon", wagons);
        params.put("dbeg", since);
        if (mark == Mark.DEPART) {
            params.put("trip_route", route.getLong("id"));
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
     * Маршрут рейса, отметку которого можно исправить или отменить: ЛНП рейса (или администратор), отметка есть и
     * внесена не раньше {@link #MARK_EDIT_PERIOD} назад.
     */
    private DbRec requireMarkEditable(long tripRoute, Mark mark) throws Exception {
        CurrentUser me = currentUserService.get();
        DbRec route = requireRoute(tripRoute);
        requireChief(route.getLong("trip"), me, "Исправляет и отменяет отметку " + mark.text + " ЛНП этого рейса");
        OffsetDateTime marked = route.getDateTimeTZ(mark.marked);
        if (route.getLong("trip_status_type") != mark.status || marked == null) {
            throw ApiException.conflict("Отметки " + mark.text + " нет");
        }
        if (OffsetDateTime.now().isAfter(marked.plus(MARK_EDIT_PERIOD))) {
            throw ApiException.conflict("Исправить или отменить отметку можно в течение 10 минут после неё");
        }
        return route;
    }

    /** Первое изменение после отметки; нет - null. */
    private DbRec changeAfter(DbRec route, Mark mark) throws Exception {
        return db.loadSqlRec(TripSql.changesAfter(), Map.of("tripRoute", route.getLong("id"),
                "since", route.getDateTimeTZ(mark.time), "fact", WagonResponsibleKind.FACT,
                "routeFact", TripRouteWagonKind.FACT));
    }

    /** Первая смена ЛНП или ПЭМ после отправления маршрута рейса: строка бригады, открытая позже отправления. */
    private DbRec crewChangeAfterDeparture(long trip, DbRec route) throws Exception {
        return db.loadSqlRec(TripSql.crewChangeAfter(),
                Map.of("trip", trip, "since", route.getDateTimeTZ(Mark.DEPART.time)));
    }

    // --- готовность

    /**
     * Готовность маршрута рейса к отправлению (TripReadiness - пункты, без которых маршрут рейса не отправляется):
     * плановые прицепки и отцепки на станции отправления отмечены, в составе есть вагоны, вагоны на станции
     * отправления, ЛНП и ПЭМ назначены, ЛНП отметил готовность. Норма проводников и норма вагонов маршрута -
     * информационные пункты, отправление не блокируют.
     */
    private void requireReady(long tripRoute) throws Exception {
        TripReadiness r = new TripReadiness(tripRoute);
        refResolver.resolve(List.of(r));
        if (!r.getPending().isEmpty()) {
            throw ApiException.conflict("Отметьте или отмените плановые прицепки и отцепки до отправления: {wagons}",
                    "wagons", String.join(", ", r.getPending()));
        }
        if (r.getRiding() == 0) {
            throw ApiException.conflict("В составе маршрута рейса нет вагонов");
        }
        if (!r.getAway().isEmpty()) {
            throw ApiException.conflict("Вагоны не на станции отправления: {wagons}",
                    "wagons", String.join(", ", r.getAway()));
        }
        if (!r.isLnp() || !r.isPem()) {
            throw ApiException.conflict("Не назначены ЛНП и ПЭМ");
        }
        if (!r.getReadyRoles().contains(RoleType.LNP)) {
            throw ApiException.conflict("ЛНП не отметил готовность маршрута рейса");
        }
    }

    /**
     * Отметить готовность маршрута рейса ролью или отменить отметку: у маршрута рейса в статусе «План». Отмечает
     * сотрудник с этой ролью (роль ЛНП - ЛНП этого рейса) и администратор - за любую роль. Порядок ролей отметку не
     * ограничивает.
     */
    @Transactional
    public TripCrew markReady(long tripRoute, ReadyBody body) throws Exception {
        CurrentUser me = currentUserService.get();
        DbRec route = requireRoute(tripRoute);
        if (!TripReadyRole.ORDER.contains(body.role())) {
            throw ApiException.badRequest("Эта роль не отмечает готовность маршрута рейса");
        }
        boolean allowed = me.hasRole(RoleType.ADMIN) || (me.hasRole(body.role())
                && (body.role() != RoleType.LNP || isChief(route.getLong("trip"), me)));
        if (!allowed) {
            throw ApiException.forbidden(body.role() == RoleType.LNP
                    ? "Готовность за ЛНП отмечает ЛНП этого рейса"
                    : "Готовность отмечает сотрудник с этой ролью");
        }
        if (route.getLong("trip_status_type") != TripStatus.PLANNED) {
            throw ApiException.conflict("Готовность отмечается только у маршрута рейса в статусе «План»");
        }
        boolean current = tripReadyService.current(tripRoute).stream()
                .anyMatch(r -> r.getRoleType() == body.role() && r.isReady());
        if (current == body.ready()) {
            throw ApiException.conflict(body.ready() ? "Готовность уже отмечена" : "Готовность не отмечена");
        }
        tripReadyService.save(tripRoute, body.role(), me.id(), body.ready());
        return loadRoute(tripRoute);
    }

    // --- загрузка

    /** Маршрут рейса с составом, бригадой и операциями ({@link #loadRoute(DbRec)}). */
    TripCrew loadRoute(long tripRoute) throws Exception {
        return loadRoute(routeRec(tripRoute));
    }

    /**
     * Маршрут рейса с составом, бригадой рейса (вагоны сотрудника - этого маршрута рейса), операциями с составом и
     * готовностью.
     *
     * @param r маршрут рейса ({@link TripSql#tripRoute})
     */
    private TripCrew loadRoute(DbRec r) throws Exception {
        long id = r.getLong("id");
        long trip = r.getLong("trip");
        TripCrew.Route route = routeOf(r);
        List<CompositionChange> changes = compositionService.routeChanges(id);
        List<TripCrew.Wagon> wagons = compositionService.routeWagons(r, changes);
        // вагоны сотрудников - ответственные на маршрут рейса в журнале ответственных, у вагонов, которые едут в составе
        Map<Long, List<String>> crewWagons = tripResponsibleService.crewWagons(id,
                wagons.stream().filter(TripCrew.Wagon::isRiding).map(TripCrew.Wagon::getWagon).distinct().toList());

        TripCrew res = new TripCrew();
        res.setTripRoute(route);
        res.setWagons(wagons);
        long status = route.getTripStatusType();
        ActionLog.Author cancelled = status != TripStatus.CANCELLED ? null : actionLog.tripRouteCancellation(id);
        if (cancelled != null) {
            route.setCancelledByUsr(new UserRef(cancelled.usr()));
            route.setCancelledDt(cancelled.dt());
            refResolver.resolve(List.of(route.getCancelledByUsr()));
        }
        // проверки рейса целиком (у чек-листа нет сотрудника): пометка -> последний чек-лист
        Map<String, Long> tripCheckLists = new HashMap<>();
        res.setCrew(members(trip, crewWagons, tripCheckLists));
        if (status == TripStatus.PLANNED || status == TripStatus.IN_PROGRESS) {
            TripReadiness readiness = new TripReadiness(id);
            refResolver.resolve(List.of(readiness));
            res.setProblems(readiness.getProblems());
            res.setCrewNotChecked(readiness.getCrewNotChecked());
            res.setCrewCheckedDt(readiness.getCrewCheckedDt());
            res.setCrewTripChecks(readiness.getCrewTripChecks());
            res.setTripCheckLists(tripCheckLists);
        }
        res.setNotRequired(db.loadSql(TripSql.notRequired(), Map.of("trip", trip)).stream()
                .map(n -> n.getLong("crew_duty_type")).toList());
        res.setReady(tripReadyService.current(id));
        res.setWasChief(wasChief(trip, currentUserService.get()));
        res.setChanges(changes);
        res.setCancelled(compositionService.routePlans(id, TripRouteWagonPlanStatus.CANCELLED));
        res.setDone(compositionService.routePlans(id, TripRouteWagonPlanStatus.DONE));
        res.setLastFactDt(journal.lastFact(id));
        res.setPending(status != TripStatus.PLANNED || route.getRouteStations().isEmpty() ? List.of()
                : compositionService.pendingBefore(id, route.getRouteStations().get(0)));
        refResolver.resolve(res);
        return res;
    }

    /** Маршрут рейса с остановками и временем стоянок по расписанию. */
    private TripCrew.Route routeOf(DbRec r) throws Exception {
        TripCrew.Route route = DbRecMapper.toObject(r, TripCrew.Route.class);
        List<DbRec> stopRecs = db.loadList("route_station", Map.of("route", route.getRoute(), "have_stop", true))
                .stream().sorted(Comparator.comparingInt(rs -> rs.getInt("seq"))).toList();
        List<Long> stops = stopRecs.stream().map(rs -> rs.getLong("station")).toList();
        route.setStops(stops);
        route.setRouteStations(stopRecs.stream().map(rs -> rs.getLong("id")).toList());
        route.setStopTimes(stopTimes(stopRecs, route.getPlannedDt()));
        route.setDepartureStation(stops.isEmpty() ? null : stops.get(0));
        route.setArrivalStation(stops.isEmpty() ? null : stops.get(stops.size() - 1));
        return route;
    }

    /** Бригада рейса: вагоны сотрудника - из crewWagons. */
    private List<TripCrew.Member> members(long trip, Map<Long, List<String>> crewWagons) throws Exception {
        return members(trip, crewWagons, new HashMap<>());
    }

    /**
     * Бригада рейса с вагонами из crewWagons и проверками сотрудников по рейсу (последний чек-лист по пометке на
     * любом маршруте рейса); проверки рейса целиком (без сотрудника) - в tripCheckLists.
     */
    private List<TripCrew.Member> members(long trip, Map<Long, List<String>> crewWagons,
                                          Map<String, Long> tripCheckLists) throws Exception {
        // проверки сотрудников по рейсу: сотрудник -> пометка -> последний чек-лист (запрос - по времени, позже
        // перекрывает)
        Map<Long, Map<String, Long>> checkLists = new HashMap<>();
        for (DbRec r : db.loadSql(TripSql.crewCheckLists(), Map.of("trip", trip, "medical", CheckTemplateCode.MEDICAL,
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
        for (DbRec r : db.loadSql(TripSql.crew(), Map.of("trip", trip, "senior", CategoryCode.SENIOR))) {
            TripCrew.Member member = DbRecMapper.toObject(r, TripCrew.Member.class);
            member.setWagons(crewWagons.getOrDefault(r.getLong("usr"), List.of()));
            member.setCheckLists(checkLists.getOrDefault(r.getLong("usr"), Map.of()));
            members.putIfAbsent(r.getLong("usr") + ":" + r.getLong("crew_duty_type"), member);
        }
        return new ArrayList<>(members.values());
    }

    /** Время стоянки на остановках по расписанию маршрута рейса: отправление, у конечной - прибытие. */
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

    private TripRow row(long id) throws Exception {
        return listService.trips(TripFilter.byId(id), new ListSort(null, false)).get(0);
    }

    /** Маршруты рейса по порядку ({@link TripSql#tripRoutes}). */
    private List<DbRec> tripRoutes(long trip) throws Exception {
        return db.loadSql(TripSql.tripRoutes(), Map.of("trip", trip));
    }

    /** Отправление рейса: самое раннее фактическое отправление маршрутов рейса; не отправлен - null. */
    private OffsetDateTime departed(long trip) throws Exception {
        return tripRoutes(trip).stream().map(r -> r.getDateTimeTZ("departed_dt")).filter(Objects::nonNull)
                .min(Comparator.naturalOrder()).orElse(null);
    }

    /** Станция отправления первого маршрута рейса; нет - null. */
    private Long departureStation(long trip) throws Exception {
        List<DbRec> routes = tripRoutes(trip);
        if (routes.isEmpty()) {
            return null;
        }
        return routeOf(routes.get(0)).getDepartureStation();
    }

    /** Выполняющийся маршрут рейса, первый по порядку; нет - null. */
    private Long inProgressRoute(long trip) throws Exception {
        return tripRoutes(trip).stream().filter(r -> r.getLong("trip_status_type") == TripStatus.IN_PROGRESS)
                .map(r -> r.getLong("id")).findFirst().orElse(null);
    }

    private void requirePlanner() {
        requireWagonPlanner("Рейс создаёт и исправляет планировщик вагонов");
    }

    private void requireWagonPlanner(String message) {
        if (!isWagonPlanner(currentUserService.get())) {
            throw ApiException.forbidden(message);
        }
    }

    /** Рейс со временем ({@link TripSql#trip}). */
    private DbRec tripRec(long id) throws Exception {
        DbRec trip = db.loadSqlRec(TripSql.trip(), Map.of("id", id, "done", TripStatus.DONE,
                "cancelled", TripStatus.CANCELLED));
        if (trip == null) {
            throw ApiException.notFound("Рейс не найден");
        }
        return trip;
    }

    private DbRec routeRec(long tripRoute) throws Exception {
        DbRec route = db.loadSqlRec(TripSql.tripRoute(), Map.of("id", tripRoute));
        if (route == null) {
            throw ApiException.notFound("Маршрут рейса не найден");
        }
        return route;
    }

    DbRec requireTrip(long id) throws Exception {
        requireVisible(id);
        return tripRec(id);
    }

    /** Маршрут рейса ({@link TripSql#tripRoute}), рейс которого виден сотруднику. */
    DbRec requireRoute(long tripRoute) throws Exception {
        DbRec route = routeRec(tripRoute);
        requireVisible(route.getLong("trip"));
        return route;
    }

    /** Рейс виден сотруднику так же, как в списке рейсов; иначе - как будто его нет. */
    private void requireVisible(long id) throws Exception {
        Visibility.Access access = visibility.access(currentUserService.get(), null);
        SqlQuery q = ListSql.trips(TripFilter.byId(id), access, new ListSort(null, false));
        if (db.loadSql(q.sql(), q.params()).isEmpty()) {
            throw ApiException.notFound("Рейс не найден");
        }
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

    /** Рейс, ЛНП и ПЭМ меняют планировщик вагонов и администратор. */
    private static boolean isWagonPlanner(CurrentUser user) {
        return user.hasRole(RoleType.WAGON_PLANNER) || user.hasRole(RoleType.ADMIN);
    }

    /** Проводников рейса набирают и распределяют по вагонам планировщик проводников и администратор. */
    private static boolean isCrewPlanner(CurrentUser user) {
        return user.hasRole(RoleType.CREW_PLANNER) || user.hasRole(RoleType.ADMIN);
    }

    /** Сотрудник - действующий ЛНП рейса trip. */
    boolean isChief(long trip, CurrentUser user) throws Exception {
        return db.loadSqlRec(TripSql.duty(), Map.of("trip", trip, "usr", user.id(), "duty", CrewDuty.LNP)) != null;
    }

    /** Сотрудник записан ЛНП рейса: действующим или сменённым в рейсе. */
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
     * Сотрудник не входит в бригаду другого активного рейса, пересекающегося с этим по времени (от планового
     * отправления первого маршрута рейса до планового прибытия последнего).
     */
    private void requireFree(DbRec trip, long usr) throws Exception {
        OffsetDateTime start = trip.getDateTimeTZ("planned_dt");
        OffsetDateTime end = trip.getDateTimeTZ("arrival");
        for (DbRec other : otherTrips(List.of(usr), trip.getLong("id")).getOrDefault(usr, List.of())) {
            if (overlaps(other, start, end)) {
                TripRef ref = new TripRef(other.getLong("trip"));
                refResolver.resolve(List.of(ref));
                throw ApiException.conflict("Сотрудник занят в рейсе {trip} до {time}",
                        "trip", ref.getRouteNumbers(), "time", other.getDateTimeTZ("arrival"));
            }
        }
    }

    private Map<Long, List<DbRec>> otherTrips(List<Long> usrs, long trip) throws Exception {
        return UtDb.collectGroupBy_records(db.loadSql(TripSql.otherTrips(), Map.of("usrs", usrs, "trip", trip,
                "states", BUSY, "done", TripStatus.DONE, "cancelled", TripStatus.CANCELLED)), "usr");
    }

    private static boolean overlaps(DbRec other, OffsetDateTime start, OffsetDateTime end) {
        OffsetDateTime arrival = other.getDateTimeTZ("arrival");
        return arrival != null && end != null && other.getDateTimeTZ("planned_dt").isBefore(end)
                && arrival.isAfter(start);
    }

    private static long roleOf(long duty) {
        if (duty == CrewDuty.LNP) {
            return RoleType.LNP;
        }
        if (duty == CrewDuty.PEM) {
            return RoleType.PEM;
        }
        throw ApiException.badRequest("Назначается ЛНП или ПЭМ");
    }

    /** Сбросить кэш сотрудников бригады рейса: их вагоны и рейс могли поменяться. */
    private void evictCrew(long trip) throws Exception {
        crewUsrs(trip).forEach(currentUserService::evict);
    }

    /** Условие по равенству и is null: {key: value, nullKey: null}. */
    private static Map<String, Object> nullParam(String key, Object value, String nullKey) {
        Map<String, Object> res = new HashMap<>();
        res.put(key, value);
        res.put(nullKey, null);
        return res;
    }

}
