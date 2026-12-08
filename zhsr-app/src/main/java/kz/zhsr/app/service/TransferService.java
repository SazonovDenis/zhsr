package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kiscore.utils.UtDb;
import kz.kis.kisdbtools.ref.RefResolver;
import kz.kis.kisdbtools.repository.Db;
import kz.kis.kisdbtools.repository.DbRecMapper;
import kz.zhsr.app.auth.CurrentUser;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.dto.common.ListSort;
import kz.zhsr.app.dto.ref.TripRef;
import kz.zhsr.app.dto.ref.UserRef;
import kz.zhsr.app.dto.wagon.TransferFilter;
import kz.zhsr.app.dto.wagon.TransferPlace;
import kz.zhsr.app.dto.wagon.TransferPlaceWagons;
import kz.zhsr.app.dto.wagon.TransferRow;
import kz.zhsr.app.dto.wagon.TransferUser;
import kz.zhsr.app.dto.wagon.TransferWagon;
import kz.zhsr.app.service.check.CheckService;
import kz.zhsr.app.service.telegram.TgNotify;
import kz.zhsr.core.constants.ActStatus;
import kz.zhsr.core.constants.RoleType;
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
 * Передача вагонов между депо, станцией и парком отстоя (Ф-АКТ-02).
 * <p>
 * Откуда и куда - разные расположения одного узла: станции одного участка (станция без участка - узел из одной
 * станции), их депо и парки отстоя; между участками вагоны передаются только рейсом. Передаёт: со станции - приёмщик,
 * из депо или парка отстоя - мастер депо. Принимает: на станцию - приёмщик, в депо или парк отстоя - мастер депо. Обе
 * стороны работают только в узле своего депо. Акт передающей стороны ждёт приёма; акт принимающей стороны проводится сразу, с
 * указанием, кто сдал. Администратор может всё, его акт проводится сразу. Расположение вагонов меняется только при
 * приёме. Ответственный за вагоны назначается уже при оформлении акта; при приёме его можно сменить, отказ в приёме
 * снимает назначение. Вагон, переданный без имущества, при смене расположения получает нулевые описи экипировки
 * (имущество обнуляется); отмена приёмки и отмена акта их удаляют.
 */
@Service
public class TransferService {

    /**
     * Вагон акта.
     *
     * @param number   номер вагона
     * @param withProperty передаётся с имуществом (with_property)
     */
    public record WagonItem(long wagon, boolean withProperty) {
    }

    /**
     * Новый акт.
     *
     * @param fromStation      откуда: станция; ровно одно из fromStation, fromDepot, fromYard
     * @param fromDepot        откуда: депо
     * @param fromYard         откуда: парк отстоя
     * @param toStation        куда: станция; ровно одно из toStation, toDepot, toYard
     * @param toDepot          куда: депо
     * @param toYard           куда: парк отстоя
     * @param workType         вид работ (work_type); не вводится, null
     * @param transferredByUsr кто сдал вагоны: для акта, проведённого сразу; null - сам составитель
     * @param transferredByName кто сдал вагоны строкой, когда сдающий не выбран из сотрудников; вместе с
     *                         transferredByUsr не задаётся
     * @param receivedByUsr    кто принял вагоны: для акта, проведённого сразу; null - сам составитель
     * @param receivedByName   кто принял вагоны строкой; вместе с receivedByUsr не задаётся
     * @param transferredDt  время акта, ISO с часовым поясом; null - сейчас
     * @param wagons           вагоны
     * @param responsibleUsrs  ответственные за вагоны акта; пусто - ответственный не назначен
     */
    public record TransferBody(Long fromStation, Long fromDepot, Long fromYard, Long toStation, Long toDepot,
                               Long toYard, Long workType, Long transferredByUsr, String transferredByName,
                               Long receivedByUsr, String receivedByName, OffsetDateTime transferredDt,
                               List<WagonItem> wagons, List<Long> responsibleUsrs) {

        TransferPlace from() {
            return new TransferPlace(fromStation, fromDepot, fromYard);
        }

        TransferPlace to() {
            return new TransferPlace(toStation, toDepot, toYard);
        }
    }

    /**
     * Приём.
     *
     * @param responsibleUsrs ответственные за вагоны акта; пусто - ответственный не назначен
     */
    public record AcceptBody(List<Long> responsibleUsrs, Long receivedByUsr, String receivedByName) {
    }

    /**
     * Отказ в приёме.
     *
     * @param reason причина
     */
    public record RejectBody(String reason) {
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

    public TransferService(Db db, CurrentUserService currentUserService, Visibility visibility,
                           WagonJournal wagonJournal, ResponsibleService responsibleService,
                           ListService listService, RefResolver refResolver,
                           SectionService sectionService, CheckService checkService, TgNotify tgNotify) {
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
     * Акты, новые первыми: все при видимости всех депо, иначе акты узла депо сотрудника. Фильтр: состояния, номер
     * вагона, период (акт сдан или принят в период).
     *
     * @param sort сортировка; поле не задано - новые сдачи первыми
     */
    public List<TransferRow> list(TransferFilter filter, ListSort sort) throws Exception {
        CurrentUser me = currentUserService.get();
        Visibility.Access access = visibility.access(me, null);
        boolean all = access.byDepot() && access.depot() == null;
        if (!all && me.depotStation() == null) {
            return List.of();
        }
        List<Long> stations = all ? null : sectionService.node(me.depotStation()).stations();
        SqlQuery q = TransferSql.list(filter, stations, sort);
        return rows(db.loadSql(q.sql(), q.params(), TransferRow.class), me);
    }

    /**
     * Акт по номеру: для просмотра и приёма.
     */
    public TransferRow one(long id) throws Exception {
        CurrentUser me = currentUserService.get();
        if (db.loadRec("transfer_act", id) == null) {
            throw ApiException.notFound("Акт не найден");
        }
        return row(id, me);
    }

    /**
     * Вагоны акта: строки таблицы вагонов в их нынешнем расположении.
     */
    public List<TransferWagon> actWagons(long id) throws Exception {
        currentUserService.get();
        List<Long> ids = db.loadList("transfer_act_wagon", Map.of("transfer_act", id)).stream()
                .map(r -> r.getLong("wagon")).toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        List<TransferWagon> res = DbRecMapper.toList(
                db.loadSql(TransferSql.wagonsByIds(), Map.of("pending", ActStatus.PENDING, "wagons", ids)),
                TransferWagon.class);
        refResolver.resolve(res);
        listService.addWagonResponsibles(res);
        return res;
    }

    /**
     * Вагоны для акта: те, что стоят в расположении «откуда»; оно не задано - пусто.
     */
    public List<TransferWagon> wagons(TransferPlace from) throws Exception {
        currentUserService.get();
        if (from.filled() != 1) {
            return List.of();
        }
        List<TransferWagon> res = DbRecMapper.toList(candidates(from), TransferWagon.class);
        refResolver.resolve(res);
        listService.addWagonResponsibles(res);
        return res;
    }

    /**
     * Сколько вагонов стоит в каждом расположении узла станции (сама станция, другие станции участка, их депо и парки
     * отстоя) - для выбора «откуда»; расположений без вагонов в ответе нет.
     */
    public List<TransferPlaceWagons> placeWagons(long station) throws Exception {
        currentUserService.get();
        return db.loadSql(TransferSql.placeWagons(), Map.of("stations", sectionService.node(station).stations()),
                TransferPlaceWagons.class);
    }

    /**
     * Сотрудники узла станции любой роли - кандидаты в ответственные за вагоны акта.
     */
    public List<TransferUser> staff(long station) throws Exception {
        currentUserService.get();
        List<Long> node = sectionService.staff(station);
        return users(node, node, sectionService.node(station).stations());
    }

    /**
     * Все включённые сотрудники - для выбора сдающего и принимающего администратором. Рекомендованные - сотрудники
     * узла станции с ролью role; не из узла станции помечены.
     *
     * @param role роль, которой должен обладать рекомендованный сотрудник (role_type)
     */
    public List<TransferUser> users(long station, long role) throws Exception {
        currentUserService.get();
        List<Long> ids = db.loadSql(TransferSql.allUsers(), Map.of()).stream().map(r -> r.getLong("id")).toList();
        List<Long> node = sectionService.staff(station);
        List<Long> recommended = node.isEmpty() ? List.of()
                : db.loadSql(TransferSql.roleStaff(), Map.of("role", role, "staff", node)).stream()
                .map(r -> r.getLong("id")).toList();
        List<TransferUser> res = users(ids, node, sectionService.node(station).stations());
        res.forEach(u -> u.setRecommended(recommended.contains(u.getId())));
        return res;
    }

    /** ФИО строкой: без пробелов по краям; пусто - null. */
    private static String personName(String name) {
        return name == null || name.isBlank() ? null : name.trim();
    }

    /**
     * Сотрудник акта: usr из списка или ФИО строкой name (тогда сотрудник акта - оформивший, а ФИО хранится отдельно).
     * Не указан никто - оформивший, а если задан required - ошибка с этим текстом.
     */
    private long person(CurrentUser me, Long usr, String name, String required) throws Exception {
        if (usr != null && name != null) {
            throw ApiException.badRequest("Сотрудник из списка или ФИО строкой, не вместе");
        }
        if (usr == null) {
            if (required != null && name == null) {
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
            DbRec rel = relation.get(id);
            if (rel != null) {
                u.setDepot(rel.getLong("depot"));
                u.setStation(rel.getLong("station"));
                u.setSection(rel.getLong("section"));
            }
            DbRec loc = location.get(id);
            if (loc != null) {
                u.setLocationStation(loc.getLong("station"));
                u.setTrip(loc.getLong("trip") == null ? null : new TripRef(loc.getLong("trip")));
            }
            u.setOutside(!node.contains(id));
            res.add(u);
        }
        addArrivals(res, stations);
        refResolver.resolve(res);
        refResolver.resolve(res.stream().map(TransferUser::getTrip).filter(Objects::nonNull).toList());
        return res;
    }

    /**
     * Сотрудникам в рейсе - когда рейс по расписанию придёт на станцию узла акта: первая остановка рейса на станции
     * узла и время прибытия на неё по расписанию (рейс может идти с опозданием). Рейс не заходит на станции узла -
     * ничего.
     */
    private void addArrivals(List<TransferUser> users, List<Long> stations) throws Exception {
        List<Long> trips = users.stream().map(TransferUser::getTrip).filter(Objects::nonNull).map(TripRef::getId)
                .distinct().toList();
        if (trips.isEmpty()) {
            return;
        }
        Map<Long, DbRec> tripRecs = UtDb.collectGroupBy_record(db.loadList("trip", Map.of("id", trips)), "id");
        List<Long> routes = tripRecs.values().stream().map(r -> r.getLong("route")).distinct().toList();
        Map<Long, List<DbRec>> stops = UtDb.collectGroupBy_records(db.loadList("route_station", Map.of("route", routes)),
                "route");
        for (TransferUser u : users) {
            if (u.getTrip() == null) {
                continue;
            }
            DbRec trip = tripRecs.get(u.getTrip().getId());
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
     * Сколько актов ждёт приёма текущим сотрудником (счётчик меню «Передача»): то же правило, что у canReceive.
     */
    public int pendingCount() throws Exception {
        CurrentUser me = currentUserService.get();
        boolean admin = me.hasRole(RoleType.ADMIN);
        if (!admin && me.depotStation() == null) {
            return 0;
        }
        Map<String, Object> params = new HashMap<>();
        params.put("pending", ActStatus.PENDING);
        params.put("admin", admin);
        params.put("receiver", me.hasRole(RoleType.RECEIVER));
        params.put("master", me.hasRole(RoleType.MASTER));
        params.put("stations", me.depotStation() == null ? List.of(0L)
                : sectionService.node(me.depotStation()).stations());
        return db.loadSqlRec(TransferSql.pendingForMe(), params).getLong("pending_count").intValue();
    }

    /**
     * Оформить акт: принимающая сторона и администратор проводят его сразу, передающая - оставляет ждать приёма
     * (сообщение принимающей стороне в Telegram). Ответственный за вагоны назначается сразу, временем акта.
     */
    @Transactional
    public TransferRow create(TransferBody body) throws Exception {
        CurrentUser me = currentUserService.get();
        TransferPlace from = body.from();
        TransferPlace to = body.to();
        long station = requirePlaces(from, to);
        boolean immediate = canTake(me, to, station);
        if (!immediate && !canGive(me, from, station)) {
            throw ApiException.forbidden("Акт оформляют приёмщик и мастер депо в участке своего депо");
        }
        List<WagonItem> items = body.wagons() == null ? List.of() : body.wagons();
        if (items.isEmpty()) {
            throw ApiException.badRequest("Отметьте вагоны");
        }
        Map<Long, DbRec> available = UtDb.collectGroupBy_record(candidates(from), "id");
        for (WagonItem item : items) {
            DbRec w = available.get(item.wagon());
            if (w == null) {
                throw ApiException.conflict("Вагон не там, откуда передаётся");
            }
            if (w.get("pending_act") != null) {
                throw ApiException.conflict("Вагон " + w.getString("number") + " ожидает приёма по акту "
                        + w.getString("pending_act"));
            }
        }

        OffsetDateTime time = ActTime.check(body.transferredDt());
        // сдающий и принимающий акта, проведённого сразу, - оформивший; другого указывает только администратор:
        // сотрудником или ФИО строкой (тогда сотрудник акта - оформивший, а ФИО хранится отдельно)
        String giverName = personName(body.transferredByName());
        String receiverName = personName(body.receivedByName());
        long giver = person(me, body.transferredByUsr(), giverName, immediate ? "Укажите, кто сдал вагоны" : null);
        // принявший указывается только в акте, проведённом сразу; в двухшаговом его отметит приём
        long receiver = immediate ? person(me, body.receivedByUsr(), receiverName, "Укажите, кто принял вагоны") : 0;
        if (!immediate) {
            receiverName = null;
        }
        responsibleService.check(body.responsibleUsrs(), station, null,
                items.stream().map(WagonItem::wagon).toList());

        Map<String, Object> act = new HashMap<>();
        act.put("number", String.format("P-%05d", db.loadSqlRec(TransferSql.nextActId(), Map.of()).getLong("next_id")));
        act.put("from_station", from.station());
        act.put("from_depot", from.depot());
        act.put("from_yard", from.yard());
        act.put("to_station", to.station());
        act.put("to_depot", to.depot());
        act.put("to_yard", to.yard());
        act.put("work_type", body.workType());
        act.put("act_status_type", immediate ? ActStatus.DONE : ActStatus.PENDING);
        act.put("transferred_by_usr", giver);
        act.put("created_by_usr", me.id());
        act.put("transferred_by_name", giverName);
        act.put("transferred_dt", time);
        if (immediate) {
            act.put("received_by_usr", receiver);
            act.put("received_by_name", receiverName);
            act.put("received_dt", time);
        }
        long id;
        try {
            id = db.insertRec("transfer_act", act);
            int seq = 1;
            for (WagonItem item : items) {
                long wagon = item.wagon();
                WagonJournal.Responsibles responsibles = wagonJournal.assign(wagon, time, body.responsibleUsrs());
                Map<String, Object> row = new HashMap<>();
                row.put("transfer_act", id);
                row.put("wagon", wagon);
                row.put("seq", seq++);
                row.put("with_property", item.withProperty());
                row.put("wagon_responsible", responsibles.opened());
                row.put("closed_wagon_responsible", responsibles.closed());
                db.insertRec("transfer_act_wagon", row);
            }
            if (immediate) {
                moveWagons(id, time);
            } else {
                tgNotify.actPending(id, station, takerRole(to), me.id(), time);
            }
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        return row(id, me);
    }

    /**
     * Принять все вагоны акта: вагоны переходят в новое расположение. Ответственные, назначенные актом, меняются на
     * выбранных при приёме; без тела запроса - остаются.
     */
    @Transactional
    public TransferRow accept(long id, AcceptBody body) throws Exception {
        CurrentUser me = currentUserService.get();
        DbRec act = requirePendingForMe(id, me);
        OffsetDateTime now = OffsetDateTime.now();
        // принявший: сотрудник из списка или ФИО строкой (тогда сотрудник акта - принимающий приём); обязателен
        String receiverName = personName(body == null ? null : body.receivedByName());
        long receiver = person(me, body == null ? null : body.receivedByUsr(), receiverName,
                "Укажите, кто принял вагоны");
        if (body != null && body.responsibleUsrs() != null) {
            List<DbRec> actWagons = db.loadList("transfer_act_wagon", Map.of("transfer_act", id));
            responsibleService.check(body.responsibleUsrs(), stationOf(from(act)), null,
                    actWagons.stream().map(r -> r.getLong("wagon")).toList());
            OffsetDateTime time = act.getDateTimeTZ("transferred_dt");
            for (DbRec row : actWagons) {
                WagonJournal.Responsibles responsibles = wagonJournal.reassign(row.getLong("wagon"), time,
                        responsibles(row), body.responsibleUsrs());
                Map<String, Object> values = new HashMap<>();
                values.put("id", row.getLong("id"));
                values.put("wagon_responsible", responsibles.opened());
                db.updateRec("transfer_act_wagon", values);
            }
        }
        Map<String, Object> done = new HashMap<>();
        done.put("id", id);
        done.put("act_status_type", ActStatus.DONE);
        done.put("received_by_usr", receiver);
        done.put("received_by_name", receiverName);
        done.put("received_dt", now);
        db.updateRec("transfer_act", done);
        moveWagons(id, now);
        return row(id, me);
    }

    /**
     * Отказать в приёме с причиной: расположение вагонов не меняется.
     */
    @Transactional
    public TransferRow reject(long id, RejectBody body) throws Exception {
        CurrentUser me = currentUserService.get();
        requirePendingForMe(id, me);
        if (body.reason() == null || body.reason().isBlank()) {
            throw ApiException.badRequest("Укажите причину отказа");
        }
        db.updateRec("transfer_act", Map.of("id", id, "act_status_type", ActStatus.REJECTED, "received_by_usr", me.id(),
                "received_dt", OffsetDateTime.now(), "reject_reason", body.reason().trim()));
        // назначение ответственных, сделанное актом, снимается: прежние снова текущие; сначала ссылки - на записи
        // стоят внешние ключи
        for (DbRec row : db.loadList("transfer_act_wagon", Map.of("transfer_act", id))) {
            WagonJournal.Responsibles responsibles = responsibles(row);
            if (responsibles.opened() != null || responsibles.closed() != null) {
                Map<String, Object> values = new HashMap<>();
                values.put("id", row.getLong("id"));
                values.put("wagon_responsible", null);
                values.put("closed_wagon_responsible", null);
                db.updateRec("transfer_act_wagon", values);
                wagonJournal.unassign(row.getLong("wagon"), responsibles);
            }
        }
        return row(id, me);
    }

    // --- внутреннее

    /** Записи факта ответственных, открытая и закрытая актом по вагону (строка transfer_act_wagon). */
    static WagonJournal.Responsibles responsibles(DbRec row) {
        return new WagonJournal.Responsibles(row.getLong("wagon_responsible"),
                row.getLong("closed_wagon_responsible"));
    }

    /**
     * Перевести вагоны акта в расположение «куда»; запись журнала, открытая приёмом, - в строке вагона акта. Вагон без
     * имущества получает нулевые описи экипировки временем смены расположения; автор описей - принявший акт.
     */
    private void moveWagons(long id, OffsetDateTime time) throws Exception {
        DbRec act = db.loadRec("transfer_act", id);
        TransferPlace to = to(act);
        for (DbRec row : db.loadList("transfer_act_wagon", Map.of("transfer_act", id))) {
            long wagon = row.getLong("wagon");
            long opened = wagonJournal.moveLocation(wagon, time, to.locationType(), to.station(),
                    to.depot(), to.yard());
            db.updateRec("transfer_act_wagon", Map.of("id", row.getLong("id"), "wagon_location", opened));
            if (!row.getBoolean("with_property")) {
                for (long checkList : checkService.zeroEquipment(wagon, act.getLong("received_by_usr"), time)) {
                    db.insertRec("transfer_act_check_list",
                            Map.of("transfer_act_wagon", row.getLong("id"), "check_list", checkList));
                }
            }
        }
    }

    /**
     * Удалить нулевые описи экипировки, которыми акт обнулил имущество вагона (строка transfer_act_wagon): последней
     * снова становится прежняя опись.
     */
    void deleteZeroEquipment(long actWagon) throws Exception {
        List<DbRec> links = db.loadList("transfer_act_check_list", Map.of("transfer_act_wagon", actWagon));
        for (DbRec link : links) {
            db.deleteRec("transfer_act_check_list", link.getLong("id"));
        }
        checkService.deleteZeroEquipment(links.stream().map(r -> r.getLong("check_list")).toList());
    }

    /** Вагоны, которые стоят в расположении; с номером акта, который ждёт приёма по вагону. */
    private List<DbRec> candidates(TransferPlace place) throws Exception {
        Map<String, Object> params = Map.of("pending", ActStatus.PENDING);
        if (place.station() != null) {
            return db.loadSql(TransferSql.stationWagons(), with(params, "station", place.station()));
        }
        if (place.depot() != null) {
            return db.loadSql(TransferSql.depotWagons(), with(params, "depot", place.depot()));
        }
        return db.loadSql(TransferSql.yardWagons(), with(params, "yard", place.yard()));
    }

    private static Map<String, Object> with(Map<String, Object> params, String name, Object value) {
        Map<String, Object> res = new HashMap<>(params);
        res.put(name, value);
        return res;
    }

    /**
     * Проверить «откуда» и «куда»: по одному расположению, разные, в одном узле: на одной станции или на станциях
     * одного участка. Между участками вагоны передаются только рейсом.
     *
     * @return станция акта
     */
    private long requirePlaces(TransferPlace from, TransferPlace to) throws Exception {
        if (from.filled() != 1) {
            throw ApiException.badRequest("Укажите, откуда передаются вагоны: станция, депо или парк отстоя");
        }
        if (to.filled() != 1) {
            throw ApiException.badRequest("Укажите, куда передаются вагоны: станция, депо или парк отстоя");
        }
        if (from.equals(to)) {
            throw ApiException.badRequest("Откуда и куда - одно и то же расположение");
        }
        long station = stationOf(from);
        if (!sectionService.sameNode(station, stationOf(to))) {
            throw ApiException.badRequest("Откуда и куда - расположения разных участков: между участками вагоны "
                    + "передаются только рейсом");
        }
        return station;
    }

    /** Станция расположения: сама станция или станция депо или парка отстоя. */
    private long stationOf(TransferPlace place) throws Exception {
        if (place.station() != null) {
            return place.station();
        }
        DbRec rec = place.depot() != null ? db.loadRec("depot", place.depot()) : db.loadRec("yard", place.yard());
        if (rec == null) {
            throw ApiException.badRequest("Депо или парк отстоя не найдены");
        }
        Long station = rec.getLong("station");
        if (station == null) {
            throw ApiException.badRequest("У депо или парка отстоя не задана станция");
        }
        return station;
    }

    private static TransferPlace from(DbRec act) {
        return new TransferPlace(act.getLong("from_station"), act.getLong("from_depot"),
                act.getLong("from_yard"));
    }

    private static TransferPlace to(DbRec act) {
        return new TransferPlace(act.getLong("to_station"), act.getLong("to_depot"),
                act.getLong("to_yard"));
    }

    private DbRec requirePendingForMe(long id, CurrentUser me) throws Exception {
        DbRec act = db.loadRec("transfer_act", id);
        if (act == null) {
            throw ApiException.notFound("Акт не найден");
        }
        if (act.getLong("act_status_type") != ActStatus.PENDING) {
            throw ApiException.conflict("Акт не ожидает приёма");
        }
        if (!canTake(me, to(act), stationOf(from(act)))) {
            throw ApiException.forbidden("Принимает другая сторона в участке своего депо");
        }
        return act;
    }

    /** Кто сдаёт: со станции - приёмщик, из депо или парка отстоя - мастер депо. */
    private static long giverRole(TransferPlace from) {
        return from.station() != null ? RoleType.RECEIVER : RoleType.MASTER;
    }

    /** Кто принимает: на станцию - приёмщик, в депо или парк отстоя - мастер депо. */
    private static long takerRole(TransferPlace to) {
        return to.station() != null ? RoleType.RECEIVER : RoleType.MASTER;
    }

    private boolean canGive(CurrentUser me, TransferPlace from, long station) throws Exception {
        return me.hasRole(giverRole(from)) && sectionService.sameNode(station, me.depotStation());
    }

    private boolean canTake(CurrentUser me, TransferPlace to, long station) throws Exception {
        return me.hasRole(RoleType.ADMIN)
                || (me.hasRole(takerRole(to)) && sectionService.sameNode(station, me.depotStation()));
    }

    /**
     * Может ли сотрудник отменить акт: тот, кто мог его оформить, - администратор или приёмщик либо мастер депо сдающей
     * или принимающей стороны в узле акта. Отменённый акт не отменяется.
     */
    public boolean canCancel(CurrentUser me, long actStatus, TransferPlace from, TransferPlace to, long station)
            throws Exception {
        return actStatus != ActStatus.CANCELLED && (canTake(me, to, station) || canGive(me, from, station));
    }

    /**
     * Может ли сотрудник отменить приёмку: акт принят в два шага (время приёма не совпадает со временем сдачи, а у акта,
     * проведённого сразу, совпадает), и сотрудник - принимающая сторона узла акта или администратор.
     */
    public boolean canUnaccept(CurrentUser me, long actStatus, OffsetDateTime transferred, OffsetDateTime received,
                               TransferPlace to, long station) throws Exception {
        return actStatus == ActStatus.DONE && received != null && !received.isEqual(transferred)
                && canTake(me, to, station);
    }

    /**
     * Отменить приёмку двухшагового акта: вагоны возвращаются в расположение «откуда», нулевые описи вагонов без
     * имущества удаляются, акт снова ждёт приёма, принявший и время приёма очищаются. Ответственные остаются такими,
     * какими их назначили при приёме.
     *
     * @throws ApiException 404 - акта нет; 403 - не принимающая сторона; 409 - акт не принят в два шага или после
     *                      приёма вагоны менялись
     */
    @Transactional
    public TransferRow unaccept(long id) throws Exception {
        CurrentUser me = currentUserService.get();
        DbRec act = db.loadRec("transfer_act", id);
        if (act == null) {
            throw ApiException.notFound("Акт не найден");
        }
        if (act.getLong("act_status_type") != ActStatus.DONE || act.getDateTimeTZ("received_dt") == null
                || act.getDateTimeTZ("received_dt").isEqual(act.getDateTimeTZ("transferred_dt"))) {
            throw ApiException.conflict("Приёмку отменяют у акта, принятого в два шага");
        }
        if (!canTake(me, to(act), stationOf(from(act)))) {
            throw ApiException.forbidden("Приёмку отменяет принимающая сторона узла акта или администратор");
        }
        for (DbRec row : db.loadList("transfer_act_wagon", Map.of("transfer_act", id))) {
            deleteZeroEquipment(row.getLong("id"));
            Long location = row.getLong("wagon_location");
            if (location != null) {
                wagonJournal.undoLocation(location);
                Map<String, Object> values = new HashMap<>();
                values.put("id", row.getLong("id"));
                values.put("wagon_location", null);
                db.updateRec("transfer_act_wagon", values);
            }
        }
        Map<String, Object> values = new HashMap<>();
        values.put("id", id);
        values.put("act_status_type", ActStatus.PENDING);
        values.put("received_by_usr", null);
        values.put("received_by_name", null);
        values.put("received_dt", null);
        db.updateRec("transfer_act", values);
        return row(id, me);
    }

    /** То же для акта-записи. */
    public boolean canCancel(CurrentUser me, DbRec act) throws Exception {
        return canCancel(me, act.getLong("act_status_type"), from(act), to(act), stationOf(from(act)));
    }

    private TransferRow row(long id, CurrentUser me) throws Exception {
        return rows(db.loadSql(TransferSql.one(), Map.of("id", id), TransferRow.class), me).get(0);
    }

    private List<TransferRow> rows(List<TransferRow> acts, CurrentUser me) throws Exception {
        if (acts.isEmpty()) {
            return acts;
        }
        Set<Long> ids = acts.stream().map(TransferRow::getId).collect(Collectors.toSet());
        Map<Long, List<TransferRow.Wagon>> wagons = new HashMap<>();
        for (DbRec r : db.loadSql(TransferSql.actWagons(), Map.of("acts", ids))) {
            wagons.computeIfAbsent(r.getLong("transfer_act"), k -> new ArrayList<>())
                    .add(DbRecMapper.toObject(r, TransferRow.Wagon.class));
        }
        addActResponsibles(wagons.values().stream().flatMap(List::stream).toList());
        for (TransferRow a : acts) {
            a.setWagons(wagons.getOrDefault(a.getId(), List.of()));
            a.setCanReceive(a.getActStatusType() == ActStatus.PENDING
                    && canTake(me, new TransferPlace(a.getToStation(), a.getToDepot(), a.getToYard()),
                    a.getStation()));
            a.setCanUnaccept(canUnaccept(me, a.getActStatusType(), a.getTransferredDt(), a.getReceivedDt(),
                    new TransferPlace(a.getToStation(), a.getToDepot(), a.getToYard()), a.getStation()));
            a.setCanCancel(canCancel(me, a.getActStatusType(), new TransferPlace(a.getFromStation(), a.getFromDepot(), a.getFromYard()),
                    new TransferPlace(a.getToStation(), a.getToDepot(), a.getToYard()), a.getStation()));
        }
        refResolver.resolve(acts);
        return acts;
    }

    /** Второй проход вагонов актов: ответственные, назначенные актом, - состав открытых актом записей. */
    private void addActResponsibles(List<TransferRow.Wagon> wagons) throws Exception {
        Map<Long, TransferRow.Wagon> byRecord = new HashMap<>();
        for (TransferRow.Wagon w : wagons) {
            if (w.getWagonResponsible() != null) {
                byRecord.put(w.getWagonResponsible(), w);
            }
        }
        if (byRecord.isEmpty()) {
            return;
        }
        for (DbRec rec : db.loadSql(WagonSql.responsibleUsrs(), Map.of("records", List.copyOf(byRecord.keySet())))) {
            byRecord.get(rec.getLong("wagon_responsible")).getUsrs().add(new UserRef(rec.getLong("usr")));
        }
        refResolver.resolve(wagons.stream().flatMap(w -> w.getUsrs().stream()).toList());
    }

}
