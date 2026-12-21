package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kiscore.utils.UtDb;
import kz.kis.kisdbtools.ref.RefResolver;
import kz.kis.kisdbtools.repository.Db;
import kz.kis.kisdbtools.repository.DbRecMapper;
import kz.zhsr.app.auth.CurrentUser;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.constants.TripRouteWagonChangeType;
import kz.zhsr.app.constants.TransferKind;
import kz.zhsr.app.constants.TransferPlanStatus;
import kz.zhsr.app.dto.common.ListSort;
import kz.zhsr.app.dto.ref.TripRouteRef;
import kz.zhsr.app.dto.ref.UserRef;
import kz.zhsr.app.dto.wagon.TransferFilter;
import kz.zhsr.app.dto.wagon.TransferChainStep;
import kz.zhsr.app.dto.wagon.TransferPlace;
import kz.zhsr.app.dto.wagon.TransferPlaceWagons;
import kz.zhsr.app.dto.wagon.TransferRow;
import kz.zhsr.app.dto.wagon.TransferUser;
import kz.zhsr.app.dto.wagon.TransferWagon;
import kz.zhsr.app.service.check.CheckService;
import kz.zhsr.app.service.telegram.TgNotify;
import kz.zhsr.core.constants.TransferStatus;
import kz.zhsr.core.constants.RoleType;
import kz.zhsr.core.constants.TripStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Передача вагонов между депо, станцией и парком отстоя (Ф-АКТ-02): план и факт.
 * <p>
 * Единица учёта - передача одного вагона (transfer_wagon, слой «план» или «факт»). Вагоны одного действия собраны актом
 * передачи (transfer_act): номер и примечания. Принимают, отклоняют и отменяют передачу каждого вагона отдельно.
 * <p>
 * Откуда и куда - разные расположения одного узла: станции одного участка, их депо и парки отстоя; между участками
 * вагоны передаются только рейсом. Передаёт: со станции - приёмщик, из депо или парка отстоя - мастер депо. Принимает:
 * на станцию - приёмщик, в депо или парк отстоя - мастер депо. Обе стороны работают только в узле своего депо.
 * Планировщик вагонов и администратор действуют за обе стороны в любом участке. Факт передающей стороны ждёт приёма;
 * факт принимающей стороны проводится сразу.
 * <p>
 * План отрабатывает принятый факт. Пока факт ожидает приёма и после отказа план ожидает. Факт без указания плана
 * отрабатывает наступивший ожидающий план того же вагона с теми же «откуда» и «куда».
 * <p>
 * Расположение вагонов меняет только приём. Ответственный за вагоны назначается при оформлении факта; при приёме его
 * можно сменить, отказ в приёме снимает назначение. Вагон, переданный без имущества, при смене расположения получает
 * нулевые описи экипировки; отмена приёмки и отмена передачи их удаляют.
 */
@Service
public class TransferService {

    /**
     * Вагон передачи.
     *
     * @param wagon        вагон (wagon.id)
     * @param withProperty с имуществом; в плане может быть не указано
     * @param plan         отмечаемый или исправляемый план (transfer_wagon.id); null - нет такого
     */
    public record WagonItem(long wagon, Boolean withProperty, Long plan) {
    }

    /**
     * Новая передача или исправление плана.
     *
     * @param fact             true - факт, false - план
     * @param dt               плановое время или время сдачи, ISO с часовым поясом; у факта null - сейчас
     * @param transferredByUsr кто сдал; у плана можно не указывать
     * @param receivedByUsr    кто принял: у факта, проведённого сразу; у плана можно не указывать
     * @param comment          основания, примечания
     * @param responsibleUsrs  ответственные за вагоны; пусто - не назначены
     */
    public record TransferBody(Long fromStation, Long fromDepot, Long fromYard, Long toStation, Long toDepot,
                               Long toYard, boolean fact, OffsetDateTime dt, Long transferredByUsr,
                               Long receivedByUsr, String comment, List<WagonItem> wagons,
                               List<Long> responsibleUsrs) {

        TransferPlace from() {
            return new TransferPlace(fromStation, fromDepot, fromYard);
        }

        TransferPlace to() {
            return new TransferPlace(toStation, toDepot, toYard);
        }
    }

    /**
     * Приём вагонов акта.
     *
     * @param transferWagons  записи вагонов (transfer_wagon.id)
     * @param responsibleUsrs ответственные; null - не менять, пусто - не назначены
     * @param comment         примечания акта приёма; пусто - акт приёма не оформляется
     */
    public record AcceptBody(List<Long> transferWagons, List<Long> responsibleUsrs, Long receivedByUsr,
                             String comment) {
    }

    /**
     * Отказ в приёме.
     *
     * @param reason причина
     */
    public record RejectBody(List<Long> transferWagons, String reason) {
    }

    /** Записи вагонов акта (transfer_wagon.id), над которыми действие. */
    public record WagonsBody(List<Long> transferWagons) {
    }

    private final Db db;
    private final CurrentUserService currentUserService;
    private final Visibility visibility;
    private final WagonJournal wagonJournal;
    private final ResponsibleService responsibleService;
    private final ListService listService;
    private final RefResolver refResolver;
    private final SectionService sectionService;
    private final CheckService checkService;
    private final TgNotify tgNotify;
    private final WagonProblems wagonProblems;
    private final CompositionService compositionService;

    public TransferService(Db db, CurrentUserService currentUserService, Visibility visibility,
                           WagonJournal wagonJournal, ResponsibleService responsibleService,
                           ListService listService, RefResolver refResolver,
                           SectionService sectionService, CheckService checkService, TgNotify tgNotify,
                           WagonProblems wagonProblems, CompositionService compositionService) {
        this.wagonProblems = wagonProblems;
        this.compositionService = compositionService;
        this.tgNotify = tgNotify;
        this.sectionService = sectionService;
        this.checkService = checkService;
        this.db = db;
        this.currentUserService = currentUserService;
        this.visibility = visibility;
        this.wagonJournal = wagonJournal;
        this.responsibleService = responsibleService;
        this.listService = listService;
        this.refResolver = refResolver;
    }

    /**
     * Акты: все при видимости всех депо, иначе акты узла сотрудника.
     *
     * @param sort сортировка; поле не задано - сначала позднее время
     */
    public List<TransferRow> list(TransferFilter filter, ListSort sort) throws Exception {
        CurrentUser me = currentUserService.get();
        Visibility.Access access = visibility.access(me, null);
        boolean all = planner(me) || (access.byPlace() && access.depot() == null && access.section() == null);
        if (!all && me.section() == null) {
            return List.of();
        }
        SqlQuery q = TransferSql.list(filter, all ? null : me.section(), sort);
        return rows(db.loadSql(q.sql(), q.params(), TransferRow.class), me);
    }

    /**
     * Акт по номеру: записи вагонов и что может текущий сотрудник.
     */
    public TransferRow one(long id) throws Exception {
        CurrentUser me = currentUserService.get();
        requireAct(id);
        return row(id, me);
    }

    /**
     * Вагоны акта: строки таблицы вагонов в их нынешнем расположении.
     */
    public List<TransferWagon> actWagons(long id) throws Exception {
        currentUserService.get();
        List<Long> ids = db.loadList("transfer_wagon", Map.of("transfer_act", id)).stream()
                .map(r -> r.getLong("wagon")).toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        return wagonRows(db.loadSql(TransferSql.wagonsByIds(),
                Map.of("pending", TransferStatus.PENDING, "wagons", ids)));
    }

    /**
     * Вагоны для передачи: стоящие в расположении «откуда», а для плана - ещё и те, что могут оказаться в нём к
     * плановому времени. «Откуда» не задано - пусто.
     */
    public List<TransferWagon> wagons(TransferPlace from, boolean plan) throws Exception {
        currentUserService.get();
        if (from.filled() != 1) {
            return List.of();
        }
        if (!plan) {
            return wagonRows(candidates(from));
        }
        Map<String, Object> params = new HashMap<>();
        params.put("station", from.station());
        params.put("depot", from.depot());
        params.put("yard", from.yard());
        params.put("pending", TransferStatus.PENDING);
        params.put("waitingKind", TransferKind.PLAN);
        params.put("waiting", TransferPlanStatus.WAITING);
        params.put("states", List.of(TripStatus.PLANNED, TripStatus.IN_PROGRESS));
        params.put("detach", TripRouteWagonChangeType.DETACH);
        List<TransferWagon> res = wagonRows(db.loadSql(TransferSql.expectedWagons(), params));
        addExpected(res, from);
        return res;
    }

    /** Когда вагон, который стоит не в «откуда», окажется там по другим планам. */
    private void addExpected(List<TransferWagon> wagons, TransferPlace from) throws Exception {
        long type = from.locationType();
        Long place = from.station() != null ? from.station() : from.depot() != null ? from.depot() : from.yard();
        List<Long> away = wagons.stream()
                .filter(w -> w.getLocationType() == null || w.getLocationType() != type
                        || !Objects.equals(w.getPlace(), place))
                .map(TransferWagon::getId).toList();
        Map<Long, WagonProblems.Chain> chains = wagonProblems.chains(away, from);
        for (TransferWagon w : wagons) {
            WagonProblems.Chain chain = chains.get(w.getId());
            if (chain != null && chain.arrives()) {
                w.setExpectedDt(chain.steps().get(chain.steps().size() - 1).getDt());
            }
        }
    }

    /**
     * Цепочка событий, которая приведёт вагон в расположение from: текущее расположение, прицепки, прибытия рейсов,
     * отцепки и передачи по ожидающим планам.
     */
    public List<TransferChainStep> chain(long wagon, TransferPlace from) throws Exception {
        currentUserService.get();
        if (from.filled() != 1) {
            return List.of();
        }
        List<TransferChainStep> steps = wagonProblems.chains(List.of(wagon), from).get(wagon).steps();
        refResolver.resolve(steps);
        return steps;
    }

    private List<TransferWagon> wagonRows(List<DbRec> recs) throws Exception {
        List<TransferWagon> res = DbRecMapper.toList(recs, TransferWagon.class);
        refResolver.resolve(res);
        listService.addWagonResponsibles(res);
        addPlanned(res);
        return res;
    }

    /** Ближайший ожидающий план передачи каждого вагона. */
    private void addPlanned(List<TransferWagon> wagons) throws Exception {
        if (wagons.isEmpty()) {
            return;
        }
        Map<Long, List<DbRec>> plans = UtDb.collectGroupBy_records(db.loadSql(TransferSql.waitingPlans(),
                Map.of("wagons", wagons.stream().map(TransferWagon::getId).toList())), "wagon");
        List<Long> acts = plans.values().stream().map(list -> list.get(0).get("transfer_act"))
                .filter(Objects::nonNull).map(a -> ((Number) a).longValue()).distinct().toList();
        Map<Long, DbRec> numbers = acts.isEmpty() ? Map.of()
                : UtDb.collectGroupBy_record(db.loadList("transfer_act", Map.of("id", acts)), "id");
        for (TransferWagon w : wagons) {
            List<DbRec> list = plans.get(w.getId());
            if (list == null) {
                continue;
            }
            DbRec plan = list.get(0);
            DbRec act = plan.get("transfer_act") == null ? null : numbers.get(plan.getLong("transfer_act"));
            w.setPlannedActNumber(act == null ? null : act.getString("number"));
            w.setPlannedFromStation(plan.getLong("from_station"));
            w.setPlannedFromDepot(plan.getLong("from_depot"));
            w.setPlannedFromYard(plan.getLong("from_yard"));
            w.setPlannedAct(plan.getLong("transfer_act"));
            w.setPlannedDt(plan.getDateTimeTZ("dt"));
            w.setPlannedToStation(plan.getLong("to_station"));
            w.setPlannedToDepot(plan.getLong("to_depot"));
            w.setPlannedToYard(plan.getLong("to_yard"));
        }
    }

    /**
     * Сколько вагонов стоит в каждом расположении участка (его станции, депо и парки отстоя) - для выбора «откуда»;
     * расположений без вагонов в ответе нет.
     */
    public List<TransferPlaceWagons> placeWagons(long section) throws Exception {
        currentUserService.get();
        Map<String, Object> params = new HashMap<>();
        params.put("stations", sectionService.nodeOfSection(section).stations());
        params.put("section", section);
        return db.loadSql(TransferSql.placeWagons(), params, TransferPlaceWagons.class);
    }

    /**
     * Сотрудники участка любой роли - кандидаты в ответственные за вагоны акта.
     */
    public List<TransferUser> staff(long section) throws Exception {
        currentUserService.get();
        List<Long> node = sectionService.staffOfSection(section);
        return users(node, node, sectionService.nodeOfSection(section).stations());
    }

    /**
     * Все включённые сотрудники - для выбора сдающего и принимающего администратором. Рекомендованные - сотрудники
     * участка с ролью role; не из участка помечены.
     *
     * @param role роль, которой должен обладать рекомендованный сотрудник (role_type)
     */
    public List<TransferUser> users(long section, long role) throws Exception {
        currentUserService.get();
        List<Long> ids = db.loadSql(TransferSql.allUsers(), Map.of()).stream().map(r -> r.getLong("id")).toList();
        List<Long> node = sectionService.staffOfSection(section);
        List<Long> recommended = node.isEmpty() ? List.of()
                : db.loadSql(TransferSql.roleStaff(), Map.of("role", role, "staff", node)).stream()
                .map(r -> r.getLong("id")).toList();
        List<TransferUser> res = users(ids, node, sectionService.nodeOfSection(section).stations());
        res.forEach(u -> u.setRecommended(recommended.contains(u.getId())));
        return res;
    }

    /**
     * Сотрудник акта: usr из списка. Не указан - оформивший, а если задан required - ошибка с этим текстом.
     */
    private long person(CurrentUser me, Long usr, String required) throws Exception {
        if (usr == null) {
            if (required != null) {
                throw ApiException.badRequest(required);
            }
            return me.id();
        }
        if (db.loadRec("usr", usr) == null) {
            throw ApiException.badRequest("Сотрудник не найден");
        }
        return usr;
    }

    /**
     * Сотрудники ids по порядку: принадлежность, где сейчас, и не в узле ли они (node - сотрудники узла акта).
     */
    private List<TransferUser> users(List<Long> ids, List<Long> node, List<Long> stations) throws Exception {
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<Long, DbRec> relation = UtDb.collectGroupBy_record(
                db.loadSql(TransferSql.usersRelation(), Map.of("usrs", ids)), "usr");
        Map<Long, DbRec> location = UtDb.collectGroupBy_record(
                db.loadSql(TransferSql.usersLocation(), Map.of("usrs", ids)), "usr");
        Map<Long, DbRec> usrs = UtDb.collectGroupBy_record(db.loadList("usr", Map.of("id", ids)), "id");
        Map<Long, List<Long>> roles = new HashMap<>();
        for (DbRec r : db.loadList("usr_role", Map.of("usr", ids))) {
            roles.computeIfAbsent(r.getLong("usr"), k -> new ArrayList<>()).add(r.getLong("role_type"));
        }
        roles.values().forEach(Collections::sort);
        List<TransferUser> res = new ArrayList<>();
        for (long id : ids) {
            TransferUser u = new TransferUser(id);
            u.setRoles(roles.getOrDefault(id, List.of()));
            u.setFullName(usrs.get(id) == null ? null : usrs.get(id).getString("full_name"));
            u.setOrganization(usrs.get(id) == null ? null : usrs.get(id).getLong("organization"));
            DbRec rel = relation.get(id);
            if (rel != null) {
                u.setBranch(rel.getLong("branch"));
                u.setDepot(rel.getLong("depot"));
                u.setYard(rel.getLong("yard"));
                u.setStation(rel.getLong("station"));
                u.setSection(rel.getLong("section"));
            }
            DbRec loc = location.get(id);
            if (loc != null) {
                u.setLocationStation(loc.getLong("station"));
                u.setLocationDepot(loc.getLong("depot"));
                u.setLocationYard(loc.getLong("yard"));
                u.setTripRoute(loc.getLong("trip_route") == null ? null : new TripRouteRef(loc.getLong("trip_route")));
            }
            u.setOutside(!node.contains(id));
            res.add(u);
        }
        addArrivals(res, stations);
        refResolver.resolve(res);
        refResolver.resolve(res.stream().map(TransferUser::getTripRoute).filter(Objects::nonNull).toList());
        return res;
    }

    /**
     * Сотрудникам в рейсе - когда рейс по расписанию придёт на станцию узла акта: первая остановка рейса на станции
     * узла и время прибытия на неё по расписанию (рейс может идти с опозданием). Рейс не заходит на станции узла -
     * ничего.
     */
    private void addArrivals(List<TransferUser> users, List<Long> stations) throws Exception {
        List<Long> trips = users.stream().map(TransferUser::getTripRoute).filter(Objects::nonNull)
                .map(TripRouteRef::getId).distinct().toList();
        if (trips.isEmpty()) {
            return;
        }
        Map<Long, DbRec> tripRecs = UtDb.collectGroupBy_record(db.loadList("trip_route", Map.of("id", trips)), "id");
        List<Long> routes = tripRecs.values().stream().map(r -> r.getLong("route")).distinct().toList();
        Map<Long, List<DbRec>> stops = UtDb.collectGroupBy_records(db.loadList("route_station", Map.of("route", routes)),
                "route");
        for (TransferUser u : users) {
            if (u.getTripRoute() == null) {
                continue;
            }
            DbRec trip = tripRecs.get(u.getTripRoute().getId());
            List<DbRec> route = trip == null ? List.of() : stops.getOrDefault(trip.getLong("route"), List.of()).stream()
                    .sorted(Comparator.comparingInt(r -> r.getInt("seq"))).toList();
            if (route.isEmpty()) {
                continue;
            }
            // минуты расписания отсчитываются от отправления с начальной станции
            DbRec first = route.get(0);
            int base = first.get("departure_min") == null ? 0 : first.getInt("departure_min");
            for (DbRec rs : route) {
                if (!stations.contains(rs.getLong("station"))) {
                    continue;
                }
                Integer minutes = rs.get("arrival_min") != null ? Integer.valueOf(rs.getInt("arrival_min"))
                        : rs.get("departure_min") != null ? Integer.valueOf(rs.getInt("departure_min")) : null;
                OffsetDateTime at = trip.getDateTimeTZ("planned_dt").plusMinutes(minutes == null ? 0 : minutes - base);
                u.setArrivalStation(rs.getLong("station"));
                u.setArrivalDt(at);
                break;
            }
        }
    }

    /**
     * Сколько актов ждёт приёма текущим сотрудником (счётчик меню «Передача»).
     */
    public int pendingCount() throws Exception {
        CurrentUser me = currentUserService.get();
        boolean admin = me.hasRole(RoleType.ADMIN);
        if (!admin && me.section() == null) {
            return 0;
        }
        Map<String, Object> params = new HashMap<>();
        params.put("pending", TransferStatus.PENDING);
        params.put("admin", admin);
        params.put("receiver", me.hasRole(RoleType.RECEIVER));
        params.put("master", me.hasRole(RoleType.MASTER));
        params.put("section", me.section());
        return db.loadSqlRec(TransferSql.pendingForMe(), params).getLong("pending_count").intValue();
    }

    // --- оформление

    /**
     * Оформить передачу: план или факт. Факт принимающей стороны проводится сразу, факт передающей ждёт приёма
     * (сообщение принимающей стороне в Telegram).
     */
    @Transactional
    public TransferRow create(TransferBody body) throws Exception {
        CurrentUser me = currentUserService.get();
        TransferPlace from = body.from();
        TransferPlace to = body.to();
        long section = requirePlaces(from, to);
        List<WagonItem> items = requireItems(body.wagons());
        try {
            long id = body.fact() ? createFact(me, body, from, to, section, items)
                    : createPlan(me, body, from, to, section, items);
            return row(id, me);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
    }

    private long createFact(CurrentUser me, TransferBody body, TransferPlace from, TransferPlace to, long section,
                            List<WagonItem> items) throws Exception {
        boolean immediate = canTake(me, to, section);
        if (!immediate && !canGive(me, from, section)) {
            throw ApiException.forbidden("Передачу оформляют приёмщик и мастер депо в участке своего депо и "
                    + "планировщик вагонов");
        }
        Map<Long, DbRec> available = UtDb.collectGroupBy_record(candidates(from), "id");
        for (WagonItem item : items) {
            DbRec w = available.get(item.wagon());
            if (w == null) {
                throw ApiException.conflict("Вагон не там, откуда передаётся");
            }
            if (w.get("pending_act") != null) {
                throw ApiException.conflict("Вагон {number} ожидает приёма по акту {act}",
                        "number", w.getString("number"), "act", w.getString("pending_act"));
            }
            if (item.withProperty() == null) {
                throw ApiException.badRequest("Укажите, передаётся вагон {number} с имуществом или без",
                        "number", w.getString("number"));
            }
        }

        OffsetDateTime time = ActTime.check(body.dt());
        // сдающий и принимающий передачи, проведённой сразу, - сотрудники из списка
        long giver = person(me, body.transferredByUsr(), immediate ? "Укажите, кто сдал вагоны" : null);
        Long receiver = immediate ? person(me, body.receivedByUsr(), "Укажите, кто принял вагоны") : null;
        responsibleService.checkInSection(body.responsibleUsrs(), section,
                items.stream().map(WagonItem::wagon).toList());

        long act = insertAct(me, body.comment());
        int seq = 1;
        for (WagonItem item : items) {
            long wagon = item.wagon();
            DbRec plan = item.plan() != null ? requireMarkedPlan(item.plan(), wagon)
                    : matchingPlan(wagon, from, to, time);
            WagonJournal.Responsibles responsibles = wagonJournal.assign(wagon, time, body.responsibleUsrs());
            Map<String, Object> row = places(from, to);
            row.put("transfer_act", act);
            row.put("wagon", wagon);
            row.put("seq", seq++);
            row.put("with_property", item.withProperty());
            row.put("kind", TransferKind.FACT);
            row.put("transfer_wagon_plan", plan == null ? null : plan.getLong("id"));
            row.put("dt", time);
            row.put("transfer_status_type", immediate ? TransferStatus.DONE : TransferStatus.PENDING);
            row.put("created_by_usr", me.id());
            row.put("transferred_by_usr", giver);
            row.put("received_by_usr", receiver);
            row.put("received_dt", immediate ? time : null);
            row.put("wagon_responsible", responsibles.opened());
            row.put("closed_wagon_responsible", responsibles.closed());
            long id = db.insertRec("transfer_wagon", row);
            if (immediate) {
                move(db.loadRec("transfer_wagon", id), receiver, time);
            }
        }
        if (!immediate) {
            tgNotify.actPending(act, section, takerRole(to), me.id(), time);
        }
        return act;
    }

    private long createPlan(CurrentUser me, TransferBody body, TransferPlace from, TransferPlace to, long section,
                            List<WagonItem> items) throws Exception {
        requirePlanRight(me, from, to, section);
        OffsetDateTime time = requirePlanTime(body.dt());
        Long giver = optionalPerson(body.transferredByUsr());
        Long receiver = optionalPerson(body.receivedByUsr());
        responsibleService.checkInSection(body.responsibleUsrs(), section,
                items.stream().map(WagonItem::wagon).toList());
        long act = insertAct(me, body.comment());
        int seq = 1;
        for (WagonItem item : items) {
            if (db.loadRec("wagon", item.wagon()) == null) {
                throw ApiException.badRequest("Вагон не найден");
            }
            Map<String, Object> row = places(from, to);
            row.put("transfer_act", act);
            row.put("wagon", item.wagon());
            row.put("seq", seq++);
            row.put("with_property", item.withProperty());
            row.put("kind", TransferKind.PLAN);
            row.put("plan_status", TransferPlanStatus.WAITING);
            row.put("dt", time);
            row.put("created_by_usr", me.id());
            row.put("transferred_by_usr", giver);
            row.put("received_by_usr", receiver);
            insertPlanUsrs(db.insertRec("transfer_wagon", row), body.responsibleUsrs());
        }
        return act;
    }

    // --- приём

    /**
     * Принять вагоны акта: вагоны переходят в новое расположение, отработанные планы - «отработаны». Ответственные,
     * назначенные передачей, меняются на выбранных при приёме.
     */
    @Transactional
    public TransferRow accept(long id, AcceptBody body) throws Exception {
        CurrentUser me = currentUserService.get();
        List<DbRec> rows = requirePendingForMe(id, body.transferWagons(), me);
        OffsetDateTime now = OffsetDateTime.now();
        long receiver = person(me, body.receivedByUsr(), "Укажите, кто принял вагоны");
        if (body.responsibleUsrs() != null) {
            responsibleService.checkInSection(body.responsibleUsrs(), sectionOf(from(rows.get(0))),
                    rows.stream().map(r -> r.getLong("wagon")).toList());
        }
        Long receiveAct = body.comment() == null || body.comment().isBlank() ? null
                : insertReceiveAct(me, body.comment().trim(), null);
        for (DbRec row : rows) {
            Map<String, Object> values = new HashMap<>();
            values.put("id", row.getLong("id"));
            if (body.responsibleUsrs() != null) {
                values.put("wagon_responsible", wagonJournal.reassign(row.getLong("wagon"),
                        row.getDateTimeTZ("dt"), responsibles(row), body.responsibleUsrs()).opened());
            }
            values.put("transfer_status_type", TransferStatus.DONE);
            values.put("received_by_usr", receiver);
            values.put("received_dt", now);
            values.put("transfer_receive_act", receiveAct);
            db.updateRec("transfer_wagon", values);
            move(row, receiver, now);
        }
        return row(id, me);
    }

    /**
     * Отказать в приёме вагонов с причиной: расположение не меняется, планы остаются ожидающими.
     */
    @Transactional
    public TransferRow reject(long id, RejectBody body) throws Exception {
        CurrentUser me = currentUserService.get();
        List<DbRec> rows = requirePendingForMe(id, body.transferWagons(), me);
        if (body.reason() == null || body.reason().isBlank()) {
            throw ApiException.badRequest("Укажите причину отказа");
        }
        long receiveAct = insertReceiveAct(me, null, body.reason().trim());
        for (DbRec row : rows) {
            Map<String, Object> values = new HashMap<>();
            values.put("id", row.getLong("id"));
            values.put("transfer_status_type", TransferStatus.REJECTED);
            values.put("received_by_usr", me.id());
            values.put("received_dt", OffsetDateTime.now());
            values.put("transfer_receive_act", receiveAct);
            // назначение ответственных, сделанное передачей, снимается; сначала ссылки - на записи стоят внешние ключи
            WagonJournal.Responsibles responsibles = responsibles(row);
            values.put("wagon_responsible", null);
            values.put("closed_wagon_responsible", null);
            db.updateRec("transfer_wagon", values);
            if (responsibles.opened() != null || responsibles.closed() != null) {
                wagonJournal.unassign(row.getLong("wagon"), responsibles);
            }
        }
        return row(id, me);
    }

    /**
     * Отменить приёмку вагонов, принятых в два шага: вагоны возвращаются в расположение «откуда», нулевые описи
     * удаляются, передача снова ждёт приёма, отработанный план снова ожидает. Ответственные остаются.
     *
     * @throws ApiException 403 - не принимающая сторона; 409 - вагон принят не в два шага или после приёма менялся
     */
    @Transactional
    public TransferRow unaccept(long id, WagonsBody body) throws Exception {
        CurrentUser me = currentUserService.get();
        for (DbRec row : requireRows(id, body.transferWagons())) {
            if (row.get("transfer_status_type") == null || row.getLong("transfer_status_type") != TransferStatus.DONE
                    || row.getDateTimeTZ("received_dt").isEqual(row.getDateTimeTZ("dt"))) {
                throw ApiException.conflict("Приёмку отменяют у вагона, принятого в два шага");
            }
            if (!canTake(me, to(row), sectionOf(from(row)))) {
                throw ApiException.forbidden("Приёмку отменяет принимающая сторона узла акта или планировщик вагонов");
            }
            undoMove(row);
            Long receiveAct = row.getLong("transfer_receive_act");
            Map<String, Object> values = new HashMap<>();
            values.put("id", row.getLong("id"));
            values.put("transfer_status_type", TransferStatus.PENDING);
            values.put("received_by_usr", null);
            values.put("received_dt", null);
            values.put("transfer_receive_act", null);
            db.updateRec("transfer_wagon", values);
            if (receiveAct != null
                    && db.loadSqlRec(TransferSql.receiveActUse(), Map.of("act", receiveAct)).getLong("use_count") == 0) {
                db.deleteRec("transfer_receive_act", receiveAct);
            }
        }
        return row(id, me);
    }

    // --- общее с планами и отменой

    /** Записи факта ответственных, открытая и закрытая передачей вагона (запись transfer_wagon). */
    static WagonJournal.Responsibles responsibles(DbRec row) {
        return new WagonJournal.Responsibles(row.getLong("wagon_responsible"),
                row.getLong("closed_wagon_responsible"));
    }

    /**
     * Перевести вагон принятой передачи в расположение «куда»; запись журнала - в записи передачи. Вагон без имущества
     * получает нулевые описи экипировки временем смены расположения; автор описей - принявший. План передачи -
     * «отработан».
     */
    private void move(DbRec row, long receiver, OffsetDateTime time) throws Exception {
        TransferPlace to = to(row);
        long wagon = row.getLong("wagon");
        if (to.depot() != null) {
            // вагон, переданный в депо, уже не в поезде: отцепка - временем передачи, до смены расположения
            compositionService.detachOnTransfer(wagon, time);
        }
        long opened = wagonJournal.moveLocation(wagon, time, to.locationType(), to.station(), to.depot(), to.yard());
        db.updateRec("transfer_wagon", Map.of("id", row.getLong("id"), "wagon_location", opened));
        if (!row.getBoolean("with_property")) {
            for (long checkList : checkService.zeroEquipment(wagon, receiver, time)) {
                db.insertRec("transfer_check_list",
                        Map.of("transfer_wagon", row.getLong("id"), "check_list", checkList));
            }
        }
        switchFulfilledPlan(row, TransferPlanStatus.DONE);
    }

    /**
     * Вернуть вагон в расположение до приёма: запись журнала и нулевые описи удаляются, отработанный план снова
     * ожидает.
     */
    void undoMove(DbRec row) throws Exception {
        deleteZeroEquipment(row.getLong("id"));
        Long location = row.getLong("wagon_location");
        if (location != null) {
            if (to(row).depot() != null) {
                compositionService.undoDetachOnTransfer(row.getLong("wagon"), row.getDateTimeTZ("received_dt"));
            }
            Map<String, Object> values = new HashMap<>();
            values.put("id", row.getLong("id"));
            values.put("wagon_location", null);
            db.updateRec("transfer_wagon", values);
            wagonJournal.undoLocation(location);
            switchFulfilledPlan(row, TransferPlanStatus.WAITING);
        }
    }

    private void switchFulfilledPlan(DbRec fact, int status) throws Exception {
        Long plan = fact.getLong("transfer_wagon_plan");
        if (plan != null) {
            db.updateRec("transfer_wagon", Map.of("id", plan, "plan_status", status));
        }
    }

    /**
     * Удалить нулевые описи экипировки, которыми передача обнулила имущество вагона (запись transfer_wagon): последней
     * снова становится прежняя опись.
     */
    private void deleteZeroEquipment(long transferWagon) throws Exception {
        List<DbRec> links = db.loadList("transfer_check_list", Map.of("transfer_wagon", transferWagon));
        for (DbRec link : links) {
            db.deleteRec("transfer_check_list", link.getLong("id"));
        }
        checkService.deleteZeroEquipment(links.stream().map(r -> r.getLong("check_list")).toList());
    }

    /** Отмечаемый план вагона: ожидает и по нему нет передачи, ждущей приёма. */
    private DbRec requireMarkedPlan(long id, long wagon) throws Exception {
        DbRec plan = db.loadRec("transfer_wagon", id);
        if (plan == null || plan.getLong("wagon") != wagon || plan.getLong("kind") != TransferKind.PLAN
                || plan.getLong("plan_status") != TransferPlanStatus.WAITING) {
            throw ApiException.conflict("Отмечается только ожидающий план передачи вагона");
        }
        if (planPending(id)) {
            throw ApiException.conflict("По плану вагон уже сдан и ждёт приёма");
        }
        return plan;
    }

    /** По плану вагон сдан и передача ждёт приёма: такой план не отмечают, не исправляют и не отменяют. */
    boolean planPending(long plan) throws Exception {
        return !db.loadList("transfer_wagon",
                Map.of("transfer_wagon_plan", plan, "transfer_status_type", TransferStatus.PENDING)).isEmpty();
    }

    /**
     * План, который отрабатывает факт без указания плана: самый ранний наступивший к time ожидающий план вагона с теми
     * же «откуда» и «куда»; нет - null.
     */
    DbRec matchingPlan(long wagon, TransferPlace from, TransferPlace to, OffsetDateTime time) throws Exception {
        Map<String, Object> params = places(from, to);
        params.put("wagon", wagon);
        params.put("kind", TransferKind.PLAN);
        params.put("plan_status", TransferPlanStatus.WAITING);
        List<DbRec> plans = db.loadList("transfer_wagon", params).stream()
                .filter(p -> !p.getDateTimeTZ("dt").isAfter(time))
                .sorted(Comparator.<DbRec, OffsetDateTime>comparing(p -> p.getDateTimeTZ("dt")))
                .toList();
        for (DbRec p : plans) {
            if (!planPending(p.getLong("id"))) {
                return p;
            }
        }
        return null;
    }

    /** Поля «откуда» и «куда» записи передачи. */
    static Map<String, Object> places(TransferPlace from, TransferPlace to) {
        Map<String, Object> res = new HashMap<>();
        res.put("from_station", from.station());
        res.put("from_depot", from.depot());
        res.put("from_yard", from.yard());
        res.put("to_station", to.station());
        res.put("to_depot", to.depot());
        res.put("to_yard", to.yard());
        return res;
    }

    static TransferPlace from(DbRec row) {
        return new TransferPlace(row.getLong("from_station"), row.getLong("from_depot"), row.getLong("from_yard"));
    }

    static TransferPlace to(DbRec row) {
        return new TransferPlace(row.getLong("to_station"), row.getLong("to_depot"), row.getLong("to_yard"));
    }

    static List<WagonItem> requireItems(List<WagonItem> items) {
        if (items == null || items.isEmpty()) {
            throw ApiException.badRequest("Отметьте вагоны");
        }
        if (items.stream().map(WagonItem::wagon).distinct().count() != items.size()) {
            throw ApiException.badRequest("Вагон указан дважды");
        }
        return items;
    }

    /** Плановое время передачи задано; план - в любое время, и задним числом. */
    static OffsetDateTime requirePlanTime(OffsetDateTime time) {
        if (time == null) {
            throw ApiException.badRequest("Укажите плановое время");
        }
        return time;
    }

    long insertAct(CurrentUser me, String comment) throws Exception {
        Map<String, Object> act = new HashMap<>();
        act.put("number", number("transfer_act", "P"));
        act.put("comment", text(comment));
        act.put("created_by_usr", me.id());
        act.put("created_dt", OffsetDateTime.now());
        return db.insertRec("transfer_act", act);
    }

    private long insertReceiveAct(CurrentUser me, String comment, String reason) throws Exception {
        Map<String, Object> act = new HashMap<>();
        act.put("number", number("transfer_receive_act", "R"));
        act.put("comment", comment);
        act.put("reject_reason", reason);
        act.put("created_by_usr", me.id());
        act.put("created_dt", OffsetDateTime.now());
        return db.insertRec("transfer_receive_act", act);
    }

    String number(String table, String prefix) throws Exception {
        return String.format("%s-%05d", prefix,
                db.loadSqlRec(TransferSql.nextId(table), Map.of()).getLong("next_id"));
    }

    static String text(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    void insertPlanUsrs(long transferWagon, List<Long> usrs) throws Exception {
        if (usrs == null) {
            return;
        }
        for (Long usr : usrs.stream().filter(Objects::nonNull).distinct().toList()) {
            db.insertRec("transfer_wagon_usr", Map.of("transfer_wagon", transferWagon, "usr", usr));
        }
    }

    Long optionalPerson(Long usr) throws Exception {
        if (usr != null && db.loadRec("usr", usr) == null) {
            throw ApiException.badRequest("Сотрудник не найден");
        }
        return usr;
    }

    DbRec requireAct(long id) throws Exception {
        DbRec act = db.loadRec("transfer_act", id);
        if (act == null) {
            throw ApiException.notFound("Акт не найден");
        }
        return act;
    }

    /** Записи вагонов акта с этими id; список не пуст. */
    List<DbRec> requireRows(long act, List<Long> ids) throws Exception {
        requireAct(act);
        if (ids == null || ids.isEmpty()) {
            throw ApiException.badRequest("Отметьте вагоны");
        }
        List<DbRec> res = db.loadList("transfer_wagon", Map.of("transfer_act", act, "id", ids));
        if (res.size() != ids.stream().distinct().count()) {
            throw ApiException.notFound("Вагон акта не найден");
        }
        return res;
    }

    private List<DbRec> requirePendingForMe(long act, List<Long> ids, CurrentUser me) throws Exception {
        List<DbRec> rows = requireRows(act, ids);
        for (DbRec row : rows) {
            if (row.get("transfer_status_type") == null
                    || row.getLong("transfer_status_type") != TransferStatus.PENDING) {
                throw ApiException.conflict("Вагон не ожидает приёма");
            }
            if (!canTake(me, to(row), sectionOf(from(row)))) {
                throw ApiException.forbidden("Принимает другая сторона в участке своего депо");
            }
        }
        return rows;
    }

    /** Вагоны, которые стоят в расположении; с номером акта, который ждёт приёма по вагону. */
    private List<DbRec> candidates(TransferPlace place) throws Exception {
        Map<String, Object> params = new HashMap<>();
        params.put("pending", TransferStatus.PENDING);
        if (place.station() != null) {
            params.put("station", place.station());
            return db.loadSql(TransferSql.stationWagons(), params);
        }
        if (place.depot() != null) {
            params.put("depot", place.depot());
            return db.loadSql(TransferSql.depotWagons(), params);
        }
        params.put("yard", place.yard());
        return db.loadSql(TransferSql.yardWagons(), params);
    }

    /**
     * Проверить «откуда» и «куда»: по одному расположению, разные, в одном узле: на станциях одного участка, в их депо
     * и парках отстоя. Между участками вагоны передаются только рейсом.
     *
     * @return участок передачи
     */
    long requirePlaces(TransferPlace from, TransferPlace to) throws Exception {
        if (from.filled() != 1) {
            throw ApiException.badRequest("Укажите, откуда передаются вагоны: станция, депо или парк отстоя");
        }
        if (to.filled() != 1) {
            throw ApiException.badRequest("Укажите, куда передаются вагоны: станция, депо или парк отстоя");
        }
        if (from.equals(to)) {
            throw ApiException.badRequest("Откуда и куда - одно и то же расположение");
        }
        Long section = sectionOf(from);
        if (section == null || !section.equals(sectionOf(to))) {
            throw ApiException.badRequest("Откуда и куда - расположения разных участков или без участка: между "
                    + "участками вагоны передаются только рейсом");
        }
        return section;
    }

    /** Участок расположения: станции, депо или парка отстоя; null - у расположения участка нет. */
    Long sectionOf(TransferPlace place) throws Exception {
        if (place.station() != null) {
            return sectionService.sectionOf("station", place.station());
        }
        String table = place.depot() != null ? "depot" : "yard";
        DbRec rec = db.loadRec(table, place.depot() != null ? place.depot() : place.yard());
        if (rec == null) {
            throw ApiException.badRequest("Депо или парк отстоя не найдены");
        }
        return rec.getLong("section");
    }

    // --- права

    /** Планировщик вагонов и администратор действуют за обе стороны передачи в любом участке. */
    static boolean planner(CurrentUser me) {
        return me.hasRole(RoleType.WAGON_PLANNER) || me.hasRole(RoleType.ADMIN);
    }

    /** Кто сдаёт: со станции - приёмщик, из депо или парка отстоя - мастер депо. */
    private static long giverRole(TransferPlace from) {
        return from.station() != null ? RoleType.RECEIVER : RoleType.MASTER;
    }

    /** Кто принимает: на станцию - приёмщик, в депо или парк отстоя - мастер депо. */
    private static long takerRole(TransferPlace to) {
        return to.station() != null ? RoleType.RECEIVER : RoleType.MASTER;
    }

    boolean canGive(CurrentUser me, TransferPlace from, Long section) {
        return planner(me) || (me.hasRole(giverRole(from)) && section != null && section.equals(me.section()));
    }

    boolean canTake(CurrentUser me, TransferPlace to, Long section) {
        return planner(me) || (me.hasRole(takerRole(to)) && section != null && section.equals(me.section()));
    }

    void requirePlanRight(CurrentUser me, TransferPlace from, TransferPlace to, Long section) {
        if (!canGive(me, from, section) && !canTake(me, to, section)) {
            throw ApiException.forbidden("Передачу планируют приёмщик и мастер депо в участке своего депо и "
                    + "планировщик вагонов");
        }
    }

    /**
     * Может ли сотрудник отменить передачу вагона: тот, кто мог её оформить, - приёмщик либо мастер депо сдающей или
     * принимающей стороны в узле, планировщик вагонов или администратор. Отменённая передача не отменяется.
     */
    public boolean canCancel(CurrentUser me, long status, TransferPlace from, TransferPlace to, Long section) {
        return status != TransferStatus.CANCELLED && (canTake(me, to, section) || canGive(me, from, section));
    }

    // --- строки актов

    TransferRow row(long id, CurrentUser me) throws Exception {
        return rows(db.loadSql(TransferSql.one(), Map.of("id", id), TransferRow.class), me).get(0);
    }

    private List<TransferRow> rows(List<TransferRow> acts, CurrentUser me) throws Exception {
        if (acts.isEmpty()) {
            return acts;
        }
        Set<Long> ids = acts.stream().map(TransferRow::getId).collect(Collectors.toSet());
        List<TransferRow.Wagon> wagons = DbRecMapper.toList(db.loadSql(TransferSql.actWagons(),
                Map.of("acts", ids, "pending", TransferStatus.PENDING)), TransferRow.Wagon.class);
        addUsrs(wagons);
        addReceiveComments(wagons);
        refResolver.resolve(wagons);
        refResolver.resolve(wagons.stream().flatMap(w -> w.getUsrs().stream()).toList());
        Map<Long, List<TransferRow.Wagon>> byAct = wagons.stream()
                .collect(Collectors.groupingBy(TransferRow.Wagon::getTransferAct));
        for (TransferRow a : acts) {
            List<TransferRow.Wagon> list = byAct.getOrDefault(a.getId(), List.of());
            a.setWagons(list);
            if (!list.isEmpty()) {
                describe(a, list, me);
            }
        }
        refResolver.resolve(acts);
        return acts;
    }

    /** Поля акта по записям его вагонов и что может текущий сотрудник. */
    private void describe(TransferRow a, List<TransferRow.Wagon> wagons, CurrentUser me) {
        TransferRow.Wagon first = wagons.get(0);
        a.setKind(first.getKind());
        a.setFromStation(first.getFromStation());
        a.setFromDepot(first.getFromDepot());
        a.setFromYard(first.getFromYard());
        a.setToStation(first.getToStation());
        a.setToDepot(first.getToDepot());
        a.setToYard(first.getToYard());
        a.setSection(first.getSection());
        a.setDt(first.getDt());
        a.setTransferredByUsr(first.getTransferredByUsr());
        a.setReceivedByUsr(first.getReceivedByUsr());
        wagons.stream()
                .filter(w -> w.getReceivedDt() != null)
                .max(Comparator.comparing(TransferRow.Wagon::getReceivedDt))
                .ifPresent(w -> {
                    a.setReceivedByUsr(w.getReceivedByUsr());
                    a.setReceivedDt(w.getReceivedDt());
                });
        a.setRejectReason(wagons.stream().map(TransferRow.Wagon::getRejectReason).filter(Objects::nonNull)
                .findFirst().orElse(null));
        a.setCanGive(canGive(me, new TransferPlace(a.getFromStation(), a.getFromDepot(), a.getFromYard()),
                a.getSection()));
        a.setCanTake(canTake(me, new TransferPlace(a.getToStation(), a.getToDepot(), a.getToYard()),
                a.getSection()));
    }

    /** Примечания приёма - из актов приёма записей. */
    private void addReceiveComments(List<TransferRow.Wagon> wagons) throws Exception {
        Set<Long> ids = wagons.stream().map(TransferRow.Wagon::getTransferReceiveAct).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return;
        }
        Map<Long, DbRec> acts = UtDb.collectGroupBy_record(db.loadList("transfer_receive_act", Map.of("id", ids)), "id");
        for (TransferRow.Wagon w : wagons) {
            if (w.getTransferReceiveAct() != null) {
                w.setReceiveComment((String) acts.get(w.getTransferReceiveAct()).get("comment"));
            }
        }
    }

    /** Ответственные: у факта - состав открытой передачей записи журнала, у плана - выбранные в плане. */
    private void addUsrs(List<TransferRow.Wagon> wagons) throws Exception {
        Map<Long, TransferRow.Wagon> byRecord = new HashMap<>();
        Map<Long, TransferRow.Wagon> byPlan = new HashMap<>();
        for (TransferRow.Wagon w : wagons) {
            if (w.getKind() == TransferKind.PLAN) {
                byPlan.put(w.getId(), w);
            } else if (w.getWagonResponsible() != null) {
                byRecord.put(w.getWagonResponsible(), w);
            }
        }
        if (!byRecord.isEmpty()) {
            for (DbRec rec : db.loadSql(WagonSql.responsibleUsrs(),
                    Map.of("records", List.copyOf(byRecord.keySet())))) {
                byRecord.get(rec.getLong("wagon_responsible")).getUsrs().add(new UserRef(rec.getLong("usr")));
            }
        }
        if (!byPlan.isEmpty()) {
            for (DbRec rec : db.loadSql(TransferSql.planUsrs(), Map.of("records", List.copyOf(byPlan.keySet())))) {
                byPlan.get(rec.getLong("transfer_wagon")).getUsrs().add(new UserRef(rec.getLong("usr")));
            }
        }
    }

}
