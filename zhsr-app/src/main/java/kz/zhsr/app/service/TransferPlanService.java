package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.ref.RefResolver;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.auth.CurrentUser;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.constants.TransferKind;
import kz.zhsr.app.constants.TransferPlanStatus;
import kz.zhsr.app.dto.composition.PlanProblem;
import kz.zhsr.app.dto.wagon.TransferPlace;
import kz.zhsr.app.dto.wagon.TransferPreview;
import kz.zhsr.app.dto.wagon.TransferRow;
import kz.zhsr.core.constants.TransferStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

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
    private final WagonPlans wagonPlans;
    private final RefResolver refResolver;

    public TransferPlanService(Db db, CurrentUserService currentUserService, TransferService transferService,
                               ResponsibleService responsibleService, WagonPlans wagonPlans, RefResolver refResolver) {
        this.refResolver = refResolver;
        this.db = db;
        this.currentUserService = currentUserService;
        this.transferService = transferService;
        this.responsibleService = responsibleService;
        this.wagonPlans = wagonPlans;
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
        WagonPlans.require(transferService.verdict(plan(body), false));
        TransferPlace from = body.from();
        TransferPlace to = body.to();
        long section = transferService.sectionOf(from);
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
                values.put("dt", body.dt());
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

    /** Исправляется план: body.fact не учитывается. */
    private static TransferService.TransferBody plan(TransferService.TransferBody b) {
        return new TransferService.TransferBody(b.fromStation(), b.fromDepot(), b.fromYard(), b.toStation(),
                b.toDepot(), b.toYard(), false, b.dt(), b.transferredByUsr(), b.receivedByUsr(), b.comment(),
                b.wagons(), b.responsibleUsrs());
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

    /** Вернуть отменённые планы вагонов. */
    @Transactional
    public TransferRow restore(long id, TransferService.WagonsBody body) throws Exception {
        CurrentUser me = currentUserService.get();
        List<DbRec> rows = requirePlans(me, id, body.transferWagons(), TransferPlanStatus.CANCELLED);
        // вагоны одного акта передаются в одно время между одними расположениями
        DbRec first = rows.get(0);
        TransferPlace from = TransferService.from(first);
        TransferPlace to = TransferService.to(first);
        WagonPlans.require(transferService.verdict(new TransferService.TransferBody(from.station(), from.depot(),
                from.yard(), to.station(), to.depot(), to.yard(), false, first.getDateTimeTZ("dt"), null, null, null,
                rows.stream().map(r -> new TransferService.WagonItem(r.getLong("wagon"), null, r.getLong("id")))
                        .toList(), null), false));
        for (DbRec row : rows) {
            db.updateRec("transfer_wagon",
                    Map.of("id", row.getLong("id"), "plan_status", TransferPlanStatus.WAITING));
        }
        return transferService.row(id, me);
    }

    /**
     * Проверить передачу body перед сохранением: новый план, исправление плана или факт. «Откуда» или время не
     * заданы - проверять нечего, пусто; не задано только «куда» - где вагоны и конфликты планов, которым вагон нужен в
     * «откуда».
     */
    public TransferPreview problems(TransferService.TransferBody body) throws Exception {
        CurrentUser me = currentUserService.get();
        TransferPreview res = new TransferPreview();
        if (body.from().filled() != 1 || body.to().filled() > 1 || body.dt() == null && !body.fact()
                || body.wagons() == null || body.wagons().isEmpty()) {
            return res;
        }
        if (body.to().filled() == 0) {
            WagonPlans.Verdict verdict = transferService.takenAway(body);
            refResolver.resolve(verdict.problems());
            res.setWagons(WagonPlans.dto(verdict.checks()));
            res.setProblems(verdict.problems());
            return res;
        }
        WagonPlans.Verdict verdict = transferService.verdict(body, true);
        refResolver.resolve(verdict.problems());
        res.setWagons(WagonPlans.dto(verdict.checks()));
        res.setProblems(verdict.problems());
        try {
            transferService.requireUsrs(me, body);
        } catch (ApiException e) {
            res.setBlocker(e.getMsg().json());
        }
        return res;
    }

    /** Что будет мешать планам вагонов после отмены плана, его возврата или отмены факта. */
    public List<PlanProblem> planProblems(long id, PlanProblemsBody body) throws Exception {
        currentUserService.get();
        List<DbRec> rows = transferService.requireRows(id, body.transferWagons());
        if (CANCEL.equals(body.action())) {
            return wagonPlans.afterTransferCancel(rows);
        }
        if (RESTORE.equals(body.action())) {
            return wagonPlans.afterTransferRestore(rows);
        }
        if (UNDO.equals(body.action())) {
            return wagonPlans.afterTransferUndo(rows.stream()
                    .filter(r -> r.getLong("kind") == TransferKind.FACT
                            && r.getLong("transfer_status_type") == TransferStatus.DONE).toList());
        }
        return List.of();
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
