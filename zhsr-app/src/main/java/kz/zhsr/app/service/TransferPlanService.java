package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.auth.CurrentUser;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.constants.TransferKind;
import kz.zhsr.app.constants.TransferPlanStatus;
import kz.zhsr.app.dto.train.PlanProblem;
import kz.zhsr.app.dto.wagon.TransferPlace;
import kz.zhsr.app.dto.wagon.TransferRow;
import kz.zhsr.core.constants.TransferStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Планы передачи вагонов (Ф-АКТ-02): исправление, отмена, возврат и предупреждения о том, что будет мешать планам
 * вагонов. Права - у того, кто мог бы передать вагоны по плану ({@link TransferService}). Противоречивые планы не
 * запрещаются: о них только предупреждают. План, по которому вагон сдан и ждёт приёма, не меняется.
 */
@Service
public class TransferPlanService {

    /** Отмена плана. */
    public static final String CANCEL = "cancel";
    /** Возврат отменённого плана. */
    public static final String RESTORE = "restore";
    /** Отмена передачи фактом. */
    public static final String UNDO = "undo";

    /**
     * Что будет мешать планам после действия action над записями вагонов акта.
     *
     * @param action cancel, restore или undo
     */
    public record PlanProblemsBody(List<Long> transferWagons, String action) {
    }

    /** Основания, примечания акта. */
    public record CommentBody(String comment) {
    }

    private final Db db;
    private final CurrentUserService currentUserService;
    private final TransferService transferService;
    private final ResponsibleService responsibleService;
    private final WagonProblems wagonProblems;

    public TransferPlanService(Db db, CurrentUserService currentUserService, TransferService transferService,
                               ResponsibleService responsibleService, WagonProblems wagonProblems) {
        this.db = db;
        this.currentUserService = currentUserService;
        this.transferService = transferService;
        this.responsibleService = responsibleService;
        this.wagonProblems = wagonProblems;
    }

    /**
     * Исправить ожидающие планы: body.wagons - исправляемые записи (WagonItem.plan). Исправляют не все вагоны акта -
     * исправленные переходят в новый акт: у вагонов одного акта расположения и время одинаковые.
     */
    @Transactional
    public TransferRow edit(long id, TransferService.TransferBody body) throws Exception {
        CurrentUser me = currentUserService.get();
        List<TransferService.WagonItem> items = TransferService.requireItems(body.wagons());
        List<DbRec> rows = requirePlans(me, id, items.stream().map(TransferService.WagonItem::plan)
                .filter(Objects::nonNull).toList(), TransferPlanStatus.WAITING);
        if (rows.size() != items.size()) {
            throw ApiException.badRequest("Вагон без плана в план не добавляется: оформите новый план");
        }
        TransferPlace from = body.from();
        TransferPlace to = body.to();
        long section = transferService.requirePlaces(from, to);
        transferService.requirePlanRight(me, from, to, section);
        OffsetDateTime time = TransferService.requireFuture(body.dt());
        Long giver = transferService.optionalPerson(body.transferredByUsr());
        Long receiver = transferService.optionalPerson(body.receivedByUsr());
        responsibleService.checkInSection(body.responsibleUsrs(), section,
                items.stream().map(TransferService.WagonItem::wagon).toList());
        try {
            long act = id;
            if (db.loadList("transfer_wagon", Map.of("transfer_act", id)).size() != rows.size()) {
                act = transferService.insertAct(me, body.comment());
            } else {
                Map<String, Object> values = new HashMap<>();
                values.put("id", id);
                values.put("comment", TransferService.text(body.comment()));
                db.updateRec("transfer_act", values);
            }
            for (TransferService.WagonItem item : items) {
                Map<String, Object> values = TransferService.places(from, to);
                values.put("id", item.plan());
                values.put("transfer_act", act);
                values.put("dt", time);
                values.put("with_property", item.withProperty());
                values.put("transferred_by_usr", giver);
                values.put("received_by_usr", receiver);
                db.updateRec("transfer_wagon", values);
                db.deleteRec("transfer_wagon_usr", Map.of("transfer_wagon", item.plan()));
                transferService.insertPlanUsrs(item.plan(), body.responsibleUsrs());
            }
            return transferService.row(act, me);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
    }

    /** Исправить основания, примечания акта. */
    @Transactional
    public TransferRow comment(long id, CommentBody body) throws Exception {
        CurrentUser me = currentUserService.get();
        transferService.requireAct(id);
        for (DbRec row : db.loadList("transfer_wagon", Map.of("transfer_act", id))) {
            TransferPlace from = TransferService.from(row);
            transferService.requirePlanRight(me, from, TransferService.to(row), transferService.sectionOf(from));
        }
        Map<String, Object> values = new HashMap<>();
        values.put("id", id);
        values.put("comment", TransferService.text(body.comment()));
        db.updateRec("transfer_act", values);
        return transferService.row(id, me);
    }

    /** Отменить ожидающие планы вагонов. */
    @Transactional
    public TransferRow cancel(long id, TransferService.WagonsBody body) throws Exception {
        CurrentUser me = currentUserService.get();
        for (DbRec row : requirePlans(me, id, body.transferWagons(), TransferPlanStatus.WAITING)) {
            db.updateRec("transfer_wagon",
                    Map.of("id", row.getLong("id"), "plan_status", TransferPlanStatus.CANCELLED));
        }
        return transferService.row(id, me);
    }

    /** Вернуть отменённые планы вагонов; план с прошедшим временем не возвращается. */
    @Transactional
    public TransferRow restore(long id, TransferService.WagonsBody body) throws Exception {
        CurrentUser me = currentUserService.get();
        for (DbRec row : requirePlans(me, id, body.transferWagons(), TransferPlanStatus.CANCELLED)) {
            if (!row.getDateTimeTZ("dt").isAfter(OffsetDateTime.now())) {
                throw ApiException.conflict("Плановое время прошло: внесите новый план");
            }
            db.updateRec("transfer_wagon",
                    Map.of("id", row.getLong("id"), "plan_status", TransferPlanStatus.WAITING));
        }
        return transferService.row(id, me);
    }

    /**
     * Что будет мешать планам вагонов, если сохранить передачу body: новый план, исправление плана или факт. Расположения
     * или время не заданы - пусто.
     */
    public List<PlanProblem> problems(TransferService.TransferBody body) throws Exception {
        currentUserService.get();
        TransferPlace from = body.from();
        TransferPlace to = body.to();
        OffsetDateTime time = body.dt() != null ? body.dt() : body.fact() ? OffsetDateTime.now() : null;
        if (from.filled() != 1 || to.filled() != 1 || time == null || body.wagons() == null
                || body.wagons().isEmpty()) {
            return List.of();
        }
        Set<Long> removed = body.wagons().stream().map(TransferService.WagonItem::plan).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        List<DbRec> added = new ArrayList<>();
        for (TransferService.WagonItem item : body.wagons()) {
            if (body.fact() && item.plan() == null) {
                DbRec matched = transferService.matchingPlan(item.wagon(), from, to, time);
                if (matched != null) {
                    removed.add(matched.getLong("id"));
                }
            }
            added.add(change(item.wagon(), from, to, time, body.fact()));
        }
        return wagonProblems.previewTransfer(body.wagons().stream().map(TransferService.WagonItem::wagon).toList(),
                removed, added);
    }

    /** Что будет мешать планам вагонов после отмены плана, его возврата или отмены факта. */
    public List<PlanProblem> planProblems(long id, PlanProblemsBody body) throws Exception {
        currentUserService.get();
        List<DbRec> rows = transferService.requireRows(id, body.transferWagons());
        Set<Long> removed = new HashSet<>();
        List<DbRec> added = new ArrayList<>();
        for (DbRec row : rows) {
            long wagon = row.getLong("wagon");
            if (CANCEL.equals(body.action())) {
                removed.add(row.getLong("id"));
            } else if (RESTORE.equals(body.action())) {
                added.add(change(wagon, TransferService.from(row), TransferService.to(row),
                        row.getDateTimeTZ("dt"), false));
            } else if (UNDO.equals(body.action()) && row.getLong("kind") == TransferKind.FACT
                    && row.getLong("transfer_status_type") == TransferStatus.DONE) {
                // вагон вернётся в «откуда», отработанный план снова будет ожидать
                added.add(change(wagon, TransferService.to(row), TransferService.from(row), OffsetDateTime.now(),
                        true));
                Long plan = row.getLong("transfer_wagon_plan");
                if (plan != null) {
                    DbRec rec = db.loadRec("transfer_wagon", plan);
                    added.add(change(wagon, TransferService.from(rec), TransferService.to(rec),
                            rec.getDateTimeTZ("dt"), false));
                }
            }
        }
        return wagonProblems.previewTransfer(rows.stream().map(r -> r.getLong("wagon")).toList(), removed, added);
    }

    /** Передача в памяти для предупреждений: поля записи передачи и признак факта. */
    private static DbRec change(long wagon, TransferPlace from, TransferPlace to, OffsetDateTime time, boolean fact) {
        DbRec rec = new DbRec();
        TransferService.places(from, to).forEach(rec::put);
        rec.put("wagon", wagon);
        rec.put("dt", time);
        rec.put("fact", fact);
        return rec;
    }

    /** Записи планов акта в состоянии status, по которым вагон не ждёт приёма; с проверкой прав. */
    private List<DbRec> requirePlans(CurrentUser me, long act, List<Long> ids, int status) throws Exception {
        List<DbRec> rows = transferService.requireRows(act, ids);
        for (DbRec row : rows) {
            if (row.getLong("kind") != TransferKind.PLAN || row.getLong("plan_status") != status) {
                throw ApiException.conflict(status == TransferPlanStatus.CANCELLED
                        ? "Возвращается только отменённый план передачи"
                        : "Меняется только ожидающий план передачи");
            }
            if (transferService.planPending(row.getLong("id"))) {
                throw ApiException.conflict("По плану вагон уже сдан и ждёт приёма");
            }
            TransferPlace from = TransferService.from(row);
            transferService.requirePlanRight(me, from, TransferService.to(row), transferService.sectionOf(from));
        }
        return rows;
    }

}
