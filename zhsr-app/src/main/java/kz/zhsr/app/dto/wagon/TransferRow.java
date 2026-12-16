package kz.zhsr.app.dto.wagon;

import kz.zhsr.app.dto.ref.UserRef;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Передача вагонов одним действием: акт передачи и записи его вагонов (transfer_wagon). Расположения, время и сдавший
 * у записей одного действия одинаковые и повторены здесь - вычисляемые по записям; состояние у каждого вагона своё.
 */
@Getter
@Setter
public class TransferRow {
    private long id;
    private String number;
    /** основания, примечания (transfer_act.comment) */
    private String comment;
    /** кто оформил: может быть не сдавшим и не принявшим */
    private UserRef createdByUsr;
    private OffsetDateTime createdDt;

    /** слой записей вагонов - константы TransferKind */
    private int kind;
    private Long fromStation;
    private Long fromDepot;
    private Long fromYard;
    private Long toStation;
    private Long toDepot;
    private Long toYard;
    /** участок расположения «откуда»; null - у расположения участка нет */
    private Long section;
    /** плановое время у плана, время сдачи у факта */
    private OffsetDateTime dt;
    /** кто сдал (у плана - кто должен сдать); null - в плане не указан */
    private UserRef transferredByUsr;
    /** кто принял или отказал последним (у плана - кто должен принять); null - не указан */
    private UserRef receivedByUsr;
    private OffsetDateTime receivedDt;
    private String rejectReason;
    private List<Wagon> wagons = new ArrayList<>();
    /** текущий сотрудник может сдать вагоны: сдающая сторона или планировщик */
    private boolean canGive;
    /** текущий сотрудник может принять вагоны: принимающая сторона, планировщик или администратор */
    private boolean canTake;

    /**
     * Запись передачи одного вагона (transfer_wagon).
     */
    @Getter
    @Setter
    public static class Wagon {
        /** transfer_wagon.id */
        private long id;
        private long transferAct;
        /** вагон (wagon.id) */
        private long wagon;
        private String number;
        /** с имуществом; null - в плане не указано */
        private Boolean withProperty;
        private int kind;
        /** состояние плана - константы TransferPlanStatus; null - факт */
        private Integer planStatus;
        /** состояние приёма (transfer_status_type); null - план */
        private Long transferStatusType;
        private OffsetDateTime dt;
        private Long fromStation;
        private Long fromDepot;
        private Long fromYard;
        private Long toStation;
        private Long toDepot;
        private Long toYard;
        private Long section;
        private UserRef transferredByUsr;
        private UserRef receivedByUsr;
        private OffsetDateTime receivedDt;
        /** акт приёма; null - без акта */
        private Long transferReceiveAct;
        /** примечания акта приёма; null - нет; второй проход */
        private String receiveComment;
        private String rejectReason;
        private String cancelReason;
        private UserRef cancelledByUsr;
        private OffsetDateTime cancelledDt;
        /** плановое время плана, отработанного фактом; null - факт без плана или план (вычисляемое) */
        private OffsetDateTime planDt;
        /** по плану вагон уже сдан и ждёт приёма (вычисляемое) */
        private boolean planPending;
        /** запись факта ответственных, открытая передачей; null - не назначены или план */
        private Long wagonResponsible;
        /** ответственные: у факта - назначенные передачей, у плана - выбранные в плане; по ФИО; второй проход */
        private List<UserRef> usrs = new ArrayList<>();
    }
}
