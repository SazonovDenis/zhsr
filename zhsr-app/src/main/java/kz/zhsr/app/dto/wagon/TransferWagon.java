package kz.zhsr.app.dto.wagon;

import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * Вагон для передачи: строка таблицы вагонов, передача, которая ждёт приёма по этому вагону, и ближайший ожидающий план
 * передачи.
 */
@Getter
@Setter
public class TransferWagon extends WagonRow {
    /** номер акта, ожидающего приёма, по этому вагону; null - такого акта нет */
    private String pendingAct;
    /** в акте, ожидающем приёма, вагон передаётся с имуществом; null - такого акта нет */
    private Boolean pendingWithProperty;
    /** акт ближайшего ожидающего плана передачи вагона (transfer_act.id); null - плана нет - вычисляемое */
    private Long plannedAct;
    /** плановое время этого плана - вычисляемое */
    private OffsetDateTime plannedDt;
    /** номер акта этого плана (transfer_act.number) - вычисляемое */
    private String plannedActNumber;
    /** откуда по этому плану: одно из трёх - вычисляемое */
    private Long plannedFromStation;
    private Long plannedFromDepot;
    private Long plannedFromYard;
    /** куда по этому плану: одно из трёх - вычисляемое */
    private Long plannedToStation;
    private Long plannedToDepot;
    private Long plannedToYard;
    /** когда вагон окажется в расположении «откуда» по другим планам; null - стоит там или не окажется - вычисляемое */
    private OffsetDateTime expectedDt;
}
