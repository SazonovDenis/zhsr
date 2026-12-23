package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kiscore.utils.UtDb;
import kz.kis.kisdbtools.ref.RefResolver;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.auth.CurrentUser;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.constants.LogChangeType;
import kz.zhsr.app.constants.TripRouteWagonChangeType;
import kz.zhsr.app.constants.WagonResponsibleKind;
import kz.zhsr.app.dto.ref.CheckTemplateRef;
import kz.zhsr.app.dto.ref.TripRouteRef;
import kz.zhsr.app.dto.ref.UserRef;
import kz.zhsr.app.dto.wagon.TransferPlace;
import kz.zhsr.app.dto.wagon.WagonJournalRow;
import kz.zhsr.app.dto.wagon.WagonPlace;
import kz.zhsr.core.constants.LocationType;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Журнал вагона (Ф-ВАГ-05): история расположения, состояния и ответственного с основаниями.
 */
@Service
public class WagonService {

    /**
     * Документ, который открыл запись журнала.
     *
     * @param type   константа WagonJournalRow.BASIS_*
     * @param id     id документа: акта, прицепки или отцепки (trip_route_wagon_change) или рейса
     * @param number номер акта; null - не акт
     * @param tripRoute маршрут рейса; null - нет
     * @param byUsr  кто провёл документ; null - не отмечено
     * @param reason    причина из документа; null - нет
     * @param canCancel текущий сотрудник может отменить документ: акт (Ф-АКТ-06), прицепку или отцепку (Ф-АКТ-01)
     */
    private record Basis(int type, long id, String number, Long tripRoute, Long byUsr, String reason, boolean canCancel) {
    }

    /**
     * Событие журнала: записи расположения, состояния и ответственных, открытые одним документом в одно время; снятие
     * всех ответственных - закрытая запись ответственных без новой.
     */
    private static final class Event {
        OffsetDateTime dbeg;
        Basis basis;
        DbRec location;
        DbRec status;
        DbRec responsible;
        /** запись факта ответственных, которую событие закрыло без новой: сняты все ответственные */
        DbRec responsibleClosed;
        /** чек-лист или опись (check_list) вагона; null - событие журналов */
        DbRec document;
        /** число нарушений документа */
        int violations;
    }

    private final Db db;
    private final CurrentUserService currentUserService;
    private final CompositionService compositionService;
    private final RefResolver refResolver;

    private final TransferService transferService;
    private final ActionLog actionLog;

    public WagonService(Db db, CurrentUserService currentUserService, CompositionService compositionService,
                        RefResolver refResolver, TransferService transferService,
                        ActionLog actionLog) {
        this.actionLog = actionLog;
        this.transferService = transferService;
        this.db = db;
        this.currentUserService = currentUserService;
        this.compositionService = compositionService;
        this.refResolver = refResolver;
    }

    /**
     * Журнал вагона за период (GET /wagons/{id}/journal): события с dbeg в [from, to), новые первыми.
     *
     * @param from начало периода; null - без начала
     * @param to   конец периода, не включая; null - без конца
     */
    public List<WagonJournalRow> journal(long wagon, OffsetDateTime from, OffsetDateTime to) throws Exception {
        if (db.loadRec("wagon", Map.of("id", wagon)) == null) {
            throw ApiException.notFound("Вагон не найден");
        }
        List<DbRec> locations = db.loadSql(WagonSql.locations(), Map.of("wagon", wagon));
        List<DbRec> statuses = db.loadSql(WagonSql.statuses(), Map.of("wagon", wagon));
        List<DbRec> responsibles = db.loadSql(WagonSql.responsibles(),
                Map.of("wagon", wagon, "fact", WagonResponsibleKind.FACT));
        Map<Long, List<UserRef>> usrs = responsibleUsrs(responsibles);
        Map<Long, ActionLog.Author> authors = actionLog.authors(ActionLog.RESPONSIBLE,
                responsibles.stream().map(r -> r.getLong("id")).toList(), LogChangeType.CREATED);
        Map<Long, Basis> locationBasis = new HashMap<>();
        Map<Long, Basis> statusBasis = new HashMap<>();
        Map<Long, Basis> responsibleBasis = new HashMap<>();
        Map<Long, Basis> closedBasis = new HashMap<>();
        loadBases(wagon, locations, statuses, responsibles, locationBasis, statusBasis, responsibleBasis,
                closedBasis);

        // события по времени и документу: перевод открывает записи обоих журналов одним временем
        Map<String, Event> events = new LinkedHashMap<>();
        for (DbRec rec : locations) {
            event(events, rec, locationBasis.get(rec.getLong("id"))).location = rec;
        }
        for (DbRec rec : statuses) {
            event(events, rec, statusBasis.get(rec.getLong("id"))).status = rec;
        }
        for (DbRec rec : responsibles) {
            event(events, rec, responsibleBasis.get(rec.getLong("id"))).responsible = rec;
        }
        // сняты все ответственные: запись закрыта, а следующая с её концом не начинается
        for (DbRec rec : responsibles) {
            OffsetDateTime dend = rec.getDateTimeTZ("dend");
            if (dend != null && responsibles.stream().noneMatch(r -> r.getDateTimeTZ("dbeg").isEqual(dend))) {
                DbRec time = new DbRec();
                time.put("dbeg", dend);
                event(events, time, closedBasis.get(rec.getLong("id"))).responsibleClosed = rec;
            }
        }

        documents(events, wagon);

        List<WagonJournalRow> res = new ArrayList<>();
        for (Event e : events.values()) {
            if ((from != null && e.dbeg.isBefore(from)) || (to != null && !e.dbeg.isBefore(to))) {
                continue;
            }
            res.add(row(e, locations, statuses, responsibles, usrs, authors));
        }
        res.sort((a, b) -> b.getDbeg().compareTo(a.getDbeg()));
        refResolver.resolve(res);
        refResolver.resolve(res.stream().flatMap(r -> Stream.concat(
                r.getResponsibleUsrs().stream(), r.getPrevResponsibleUsrs().stream())).toList());
        return res;
    }

    /** Состав записей журнала ответственных: запись - ответственные по ФИО. */
    private Map<Long, List<UserRef>> responsibleUsrs(List<DbRec> responsibles) throws Exception {
        Map<Long, List<UserRef>> res = new HashMap<>();
        if (responsibles.isEmpty()) {
            return res;
        }
        List<Long> records = responsibles.stream().map(r -> r.getLong("id")).toList();
        for (DbRec rec : db.loadSql(WagonSql.responsibleUsrs(), Map.of("records", records))) {
            res.computeIfAbsent(rec.getLong("wagon_responsible"), k -> new ArrayList<>())
                    .add(new UserRef(rec.getLong("usr")));
        }
        return res;
    }

    /**
     * События чек-листов и описей вагона: время - начало документа; расположение и состояние документ не меняет.
     */
    private void documents(Map<String, Event> events, long wagon) throws Exception {
        List<DbRec> docs = db.loadList("check_list", Map.of("wagon", wagon));
        if (docs.isEmpty()) {
            return;
        }
        Map<Long, List<DbRec>> violations = UtDb.collectGroupBy_records(db.loadList("check_list_value",
                Map.of("check_list", docs.stream().map(d -> d.getLong("id")).toList(), "violation", true)),
                "check_list");
        for (DbRec doc : docs) {
            Basis basis = new Basis(WagonJournalRow.BASIS_CHECK, doc.getLong("id"), null, doc.getLong("trip_route"),
                    doc.getLong("created_by_usr"), null, false);
            DbRec time = new DbRec();
            time.put("dbeg", doc.get("created_dt"));
            Event e = event(events, time, basis);
            e.document = doc;
            e.violations = violations.getOrDefault(doc.getLong("id"), List.of()).size();
        }
    }

    private static String key(OffsetDateTime dbeg, Basis basis) {
        return dbeg.toInstant() + "|" + (basis == null ? "" : basis.type() + ":" + basis.id());
    }

    private static Event event(Map<String, Event> events, DbRec rec, Basis basis) {
        OffsetDateTime dbeg = rec.getDateTimeTZ("dbeg");
        return events.computeIfAbsent(key(dbeg, basis), k -> {
            Event e = new Event();
            e.dbeg = dbeg;
            e.basis = basis;
            return e;
        });
    }

    private static WagonJournalRow row(Event e, List<DbRec> locations, List<DbRec> statuses,
                                       List<DbRec> responsibles, Map<Long, List<UserRef>> usrs,
                                       Map<Long, ActionLog.Author> authors) {
        WagonJournalRow row = new WagonJournalRow();
        row.setDbeg(e.dbeg);

        DbRec location = e.location != null ? e.location : actual(locations, e.dbeg);
        DbRec prevLocation = e.location != null ? previous(locations, e.location) : null;
        row.setLocation(location == null ? null : place(location));
        row.setPrevLocation(prevLocation == null ? null : place(prevLocation));
        row.setLocationChanged(e.location != null);

        DbRec status = e.status != null ? e.status : actual(statuses, e.dbeg);
        DbRec prevStatus = e.status != null ? previous(statuses, e.status) : null;
        row.setWagonStatusType(status == null ? 0 : status.getLong("wagon_status_type"));
        row.setPrevWagonStatusType(prevStatus == null ? null : prevStatus.getLong("wagon_status_type"));
        row.setStatusChanged(e.status != null);

        boolean responsibleChanged = e.responsible != null || e.responsibleClosed != null;
        row.setResponsibleUsrs(usrsOf(covering(responsibles, e.dbeg), usrs));
        row.setPrevResponsibleUsrs(responsibleChanged ? usrsOf(coveringBefore(responsibles, e.dbeg), usrs) : List.of());
        row.setResponsibleChanged(responsibleChanged);

        Basis basis = e.basis;
        if (basis == null) {
            // без документа: первая запись журнала - ввод вагона, иначе ручная правка
            boolean first = (e.location != null || e.status != null)
                    && (e.location == null || previous(locations, e.location) == null)
                    && (e.status == null || previous(statuses, e.status) == null);
            row.setBasisType(first ? WagonJournalRow.BASIS_ENTRY : WagonJournalRow.BASIS_MANUAL);
            // смена ответственных без документа (Ф-РЕЙ-08): кто внёс - в истории действий
            ActionLog.Author author = e.responsible == null ? null : authors.get(e.responsible.getLong("id"));
            if (author != null) {
                row.setByUsr(new UserRef(author.usr()));
            }
            return row;
        }
        row.setBasisType(basis.type());
        row.setActNumber(basis.number());
        row.setBasisTripRoute(basis.tripRoute() == null ? null : new TripRouteRef(basis.tripRoute()));
        row.setByUsr(basis.byUsr() == null ? null : new UserRef(basis.byUsr()));
        row.setComment(basis.reason());
        if (basis.type() == WagonJournalRow.BASIS_TRANSFER || basis.type() == WagonJournalRow.BASIS_DETACH
                || basis.type() == WagonJournalRow.BASIS_ATTACH) {
            row.setAct(basis.id());
            row.setCanCancel(basis.canCancel());
        }
        if (e.document != null) {
            row.setViolationCount(e.violations);
            row.setCheckList(basis.id());
            row.setCheckListTemplate(new CheckTemplateRef(e.document.getLong("check_list_template")));
        }
        return row;
    }

    /** Кто изменил запись id; в истории действий нет - null. */
    private static Long usrOf(Map<Long, ActionLog.Author> authors, long id) {
        ActionLog.Author author = authors.get(id);
        return author == null ? null : author.usr();
    }

    /** Ответственные записи журнала; записи нет - пусто. Копии ссылок: строка журнала - своя. */
    private static List<UserRef> usrsOf(DbRec rec, Map<Long, List<UserRef>> usrs) {
        if (rec == null) {
            return List.of();
        }
        return usrs.getOrDefault(rec.getLong("id"), List.of()).stream().map(u -> new UserRef(u.getId())).toList();
    }

    /** Запись журнала ответственных, действующая в момент time (dbeg <= time < dend); нет - null. */
    private static DbRec covering(List<DbRec> records, OffsetDateTime time) {
        for (DbRec rec : records) {
            OffsetDateTime dend = rec.getDateTimeTZ("dend");
            if (!rec.getDateTimeTZ("dbeg").isAfter(time) && (dend == null || dend.isAfter(time))) {
                return rec;
            }
        }
        return null;
    }

    /** Запись журнала ответственных, действовавшая перед моментом time (dbeg < time <= dend); нет - null. */
    private static DbRec coveringBefore(List<DbRec> records, OffsetDateTime time) {
        for (DbRec rec : records) {
            OffsetDateTime dend = rec.getDateTimeTZ("dend");
            if (rec.getDateTimeTZ("dbeg").isBefore(time) && (dend == null || !dend.isBefore(time))) {
                return rec;
            }
        }
        return null;
    }

    /** Запись журнала, действующая в момент time; null - вагона ещё не было. */
    private static DbRec actual(List<DbRec> records, OffsetDateTime time) {
        DbRec res = null;
        for (DbRec rec : records) {
            if (rec.getDateTimeTZ("dbeg").isAfter(time)) {
                break;
            }
            res = rec;
        }
        return res;
    }

    /** Предыдущая запись журнала; null - запись первая. Записи упорядочены по dbeg. */
    private static DbRec previous(List<DbRec> records, DbRec rec) {
        int i = records.indexOf(rec);
        return i > 0 ? records.get(i - 1) : null;
    }

    private static WagonPlace place(DbRec rec) {
        WagonPlace place = new WagonPlace();
        place.setLocationType(rec.getLong("location_type"));
        place.setPlace(rec.getLong("place"));
        Long tripRoute = rec.getLong("trip_route");
        place.setTripRoute(tripRoute == null ? null : new TripRouteRef(tripRoute));
        return place;
    }

    /**
     * Основания записей журналов: прицепки и отцепки, акты передачи, ручные правки, отправление и прибытие маршрутов
     * рейса. Отметка отправления (прибытия) ссылок не хранит: её записи - записи с началом во время отметки.
     */
    private void loadBases(long wagon, List<DbRec> locations, List<DbRec> statuses, List<DbRec> responsibles,
                           Map<Long, Basis> locationBasis, Map<Long, Basis> statusBasis,
                           Map<Long, Basis> responsibleBasis, Map<Long, Basis> closedBasis) throws Exception {
        CurrentUser me = currentUserService.get();
        Map<String, Object> params = Map.of("wagon", wagon);
        List<DbRec> changes = db.loadSql(WagonSql.changes(), params);
        Map<Long, ActionLog.Author> changeAuthors = actionLog.authors(ActionLog.WAGON_CHANGE,
                changes.stream().map(r -> r.getLong("id")).toList(), LogChangeType.CREATED);
        for (DbRec rec : changes) {
            int type = rec.getInt("change_type") == TripRouteWagonChangeType.DETACH
                    ? WagonJournalRow.BASIS_DETACH
                    : WagonJournalRow.BASIS_ATTACH;
            boolean canCancel = compositionService.canUndo(me, rec.getLong("id"));
            Basis basis = new Basis(type, rec.getLong("id"), null, rec.getLong("trip_route"),
                    usrOf(changeAuthors, rec.getLong("id")), rec.get("comment") == null ? null : rec.getString("comment"),
                    canCancel);
            put(locationBasis, rec.getLong("wagon_location"), basis);
            put(statusBasis, rec.getLong("wagon_status"), basis);
            put(responsibleBasis, rec.getLong("wagon_responsible"), basis);
            put(closedBasis, rec.getLong("closed_wagon_responsible"), basis);
        }
        for (DbRec rec : db.loadSql(WagonSql.transferActs(), params)) {
            // приём (расположение) провёл принявший, назначение ответственного при оформлении - сдавший
            boolean canCancel = transferService.canCancel(me, rec.getLong("transfer_status_type"),
                    new TransferPlace(rec.getLong("from_station"), rec.getLong("from_depot"), rec.getLong("from_yard")),
                    new TransferPlace(rec.getLong("to_station"), rec.getLong("to_depot"), rec.getLong("to_yard")),
                    rec.getLong("section"));
            String comment = rec.get("comment") == null ? null : rec.getString("comment");
            Basis received = new Basis(WagonJournalRow.BASIS_TRANSFER, rec.getLong("id"), rec.getString("number"),
                    null, rec.getLong("received_by_usr"), comment, canCancel);
            Basis transferred = new Basis(WagonJournalRow.BASIS_TRANSFER, rec.getLong("id"), rec.getString("number"),
                    null, rec.getLong("transferred_by_usr"), comment, canCancel);
            put(locationBasis, rec.getLong("wagon_location"), received);
            put(responsibleBasis, rec.getLong("wagon_responsible"), transferred);
            put(closedBasis, rec.getLong("closed_wagon_responsible"), transferred);
        }
        for (DbRec rec : db.loadList("wagon_edit", params)) {
            Basis basis = new Basis(WagonJournalRow.BASIS_MANUAL, rec.getLong("id"), null, null,
                    rec.getLong("created_by_usr"), rec.get("comment") == null ? null : rec.getString("comment"), false);
            put(locationBasis, rec.getLong("wagon_location"), basis);
            put(statusBasis, rec.getLong("wagon_status"), basis);
            put(responsibleBasis, rec.getLong("wagon_responsible"), basis);
            put(closedBasis, rec.getLong("closed_wagon_responsible"), basis);
        }
        markBases(locations, statuses, responsibles, locationBasis, statusBasis, responsibleBasis);
    }

    /**
     * Основания отметок отправления и прибытия: запись расположения «в рейсе» с началом во время отправления маршрута
     * рейса - отправление; запись после расположения «в рейсе» с началом во время прибытия маршрута рейса - прибытие. Записи состояния и
     * ответственного с тем же началом и без другого основания - та же отметка.
     */
    private void markBases(List<DbRec> locations, List<DbRec> statuses, List<DbRec> responsibles,
                           Map<Long, Basis> locationBasis, Map<Long, Basis> statusBasis,
                           Map<Long, Basis> responsibleBasis) throws Exception {
        List<Long> tripIds = locations.stream().map(r -> r.getLong("trip_route")).filter(t -> t != null)
                .distinct().toList();
        if (tripIds.isEmpty()) {
            return;
        }
        Map<Long, DbRec> trips = UtDb.collectGroupBy_record(db.loadList("trip_route", Map.of("id", tripIds)), "id");
        Map<Long, ActionLog.Author> departedBy = actionLog.authors(ActionLog.TRIP_ROUTE, tripIds,
                LogChangeType.DEPARTED);
        Map<Long, ActionLog.Author> arrivedBy = actionLog.authors(ActionLog.TRIP_ROUTE, tripIds,
                LogChangeType.ARRIVED);
        Map<OffsetDateTime, Basis> byTime = new HashMap<>();
        for (int i = 0; i < locations.size(); i++) {
            DbRec rec = locations.get(i);
            Long tripId = rec.getLong("trip_route");
            if (rec.getLong("location_type") != LocationType.TRIP || tripId == null) {
                continue;
            }
            DbRec trip = trips.get(tripId);
            OffsetDateTime departed = trip.getDateTimeTZ("departed_dt");
            if (departed != null && departed.isEqual(rec.getDateTimeTZ("dbeg"))) {
                Basis departure = new Basis(WagonJournalRow.BASIS_DEPARTURE, tripId, null, tripId,
                        usrOf(departedBy, tripId), null, false);
                locationBasis.putIfAbsent(rec.getLong("id"), departure);
                byTime.put(departed.toInstant().atOffset(ZoneOffset.UTC), departure);
            }
            OffsetDateTime arrived = trip.getDateTimeTZ("arrived_dt");
            if (arrived != null && i + 1 < locations.size()
                    && arrived.isEqual(locations.get(i + 1).getDateTimeTZ("dbeg"))) {
                Basis arrival = new Basis(WagonJournalRow.BASIS_ARRIVAL, tripId, null, tripId,
                        usrOf(arrivedBy, tripId), null, false);
                locationBasis.putIfAbsent(locations.get(i + 1).getLong("id"), arrival);
                byTime.put(arrived.toInstant().atOffset(ZoneOffset.UTC), arrival);
            }
        }
        for (DbRec rec : statuses) {
            Basis basis = byTime.get(rec.getDateTimeTZ("dbeg").toInstant().atOffset(ZoneOffset.UTC));
            if (basis != null) {
                statusBasis.putIfAbsent(rec.getLong("id"), basis);
            }
        }
        for (DbRec rec : responsibles) {
            Basis basis = byTime.get(rec.getDateTimeTZ("dbeg").toInstant().atOffset(ZoneOffset.UTC));
            if (basis != null) {
                responsibleBasis.putIfAbsent(rec.getLong("id"), basis);
            }
        }
    }

    private static void put(Map<Long, Basis> map, Long record, Basis basis) {
        if (record != null) {
            map.put(record, basis);
        }
    }

}
