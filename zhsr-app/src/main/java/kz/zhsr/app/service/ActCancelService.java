package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.auth.CurrentUser;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.constants.LogActionType;
import kz.zhsr.app.constants.TransferKind;
import kz.zhsr.app.dto.wagon.TransferPlace;
import kz.zhsr.app.dto.wagon.TransferRow;
import kz.zhsr.core.constants.TransferStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Отмена передачи вагонов (Ф-АКТ-06): акт отмены с причиной и состояние «отменён»; записи журналов вагона, которые
 * открыла передача, и нулевые описи вагона, переданного без имущества, удаляются, прежние снова текущие; отработанный
 * план снова ожидает. Отменяет тот, кто мог оформить передачу. Передача отменяется, только пока открытые ею записи
 * журналов остаются текущими. Прицепка и отцепка отменяются без акта отмены ({@link TrainService#undo}).
 */
@Service
public class ActCancelService {

    /**
     * Отмена передачи вагонов акта.
     *
     * @param transferWagons записи вагонов (transfer_wagon.id)
     * @param reason         причина отмены
     */
    public record CancelBody(List<Long> transferWagons, String reason) {
    }

    private final Db db;
    private final CurrentUserService currentUserService;
    private final WagonJournal wagonJournal;
    private final TransferService transferService;
    private final ActionLog actionLog;

    public ActCancelService(Db db, CurrentUserService currentUserService, WagonJournal wagonJournal,
                            TransferService transferService,
                            ActionLog actionLog) {
        this.actionLog = actionLog;
        this.transferService = transferService;
        this.db = db;
        this.currentUserService = currentUserService;
        this.wagonJournal = wagonJournal;
    }

    /**
     * Отменить передачу вагонов. Принятый вагон возвращается в прежнее расположение; у ожидающего приёма снимается
     * назначенный передачей ответственный; отклонённая передача отменяется без изменений вагона.
     *
     * @throws ApiException 404 - акта нет; 403 - нет права; 409 - уже отменена или после неё вагон менялся
     */
    @Transactional
    public TransferRow cancelTransfer(long id, CancelBody body) throws Exception {
        actionLog.start(LogActionType.TRANSFER_CANCEL);
        CurrentUser me = currentUserService.get();
        List<DbRec> rows = transferService.requireRows(id, body.transferWagons());
        for (DbRec row : rows) {
            if (row.getLong("kind") != TransferKind.FACT) {
                throw ApiException.conflict("Отменяется передача, проведённая фактом: план отменяют отдельно");
            }
            if (row.getLong("transfer_status_type") == TransferStatus.CANCELLED) {
                throw ApiException.conflict("Передача уже отменена");
            }
            TransferPlace from = TransferService.from(row);
            if (!transferService.canCancel(me, row.getLong("transfer_status_type"), from, TransferService.to(row),
                    transferService.sectionOf(from))) {
                throw ApiException.forbidden("Передачу отменяет тот, кто мог её оформить: приёмщик или мастер депо "
                        + "узла акта, планировщик вагонов или администратор");
            }
        }
        long cancelAct = cancelAct(me, body);
        for (DbRec row : rows) {
            WagonJournal.Responsibles responsibles = TransferService.responsibles(row);
            transferService.undoMove(row);
            Map<String, Object> values = new HashMap<>();
            values.put("id", row.getLong("id"));
            values.put("wagon_responsible", null);
            values.put("closed_wagon_responsible", null);
            values.put("transfer_status_type", TransferStatus.CANCELLED);
            values.put("transfer_cancel_act", cancelAct);
            db.updateRec("transfer_wagon", values);
            wagonJournal.unassign(row.getLong("wagon"), responsibles);
        }
        return transferService.row(id, me);
    }

    /** Акт отмены: номер, кто, когда, причина. @return id */
    private long cancelAct(CurrentUser me, CancelBody body) throws Exception {
        if (body.reason() == null || body.reason().isBlank()) {
            throw ApiException.badRequest("Укажите причину отмены");
        }
        return db.insertRec("transfer_cancel_act", Map.of("number", transferService.number("transfer_cancel_act", "C"),
                "created_by_usr", me.id(), "created_dt", OffsetDateTime.now(), "cancel_reason", body.reason().trim()));
    }

}
