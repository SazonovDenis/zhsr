package kz.zhsr.app.dto.wagon;

import kz.zhsr.app.dto.ref.UserRef;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Акт приёма-передачи.
 */
@Getter
@Setter
public class TransferRow {
    private long id;
    private String number;
    private Long fromStation;
    private Long fromDepot;
    private Long fromYard;
    private Long toStation;
    private Long toDepot;
    private Long toYard;
    /** участок акта - участок расположения «откуда»; null - у расположения участка нет (вычисляемое) */
    private Long section;
    private Long workType;
    private long actStatusType;
    private UserRef transferredByUsr;
    /** кто оформил акт: тот, кто нажал «оформить»; может быть не сдавшим и не принявшим */
    private UserRef createdByUsr;
    /** кто сдал строкой; null - сдающий выбран из сотрудников (или это оформивший акт) */
    private String transferredByName;
    private OffsetDateTime transferredDt;
    /** кто принял; null - акт не принят */
    private UserRef receivedByUsr;
    /** кто принял строкой; null - принял сотрудник из receivedByUsr */
    private String receivedByName;
    private OffsetDateTime receivedDt;
    private String rejectReason;
    private List<Wagon> wagons = List.of();
    /** текущий сотрудник может принять или отклонить акт */
    private boolean canReceive;
    /** текущий сотрудник может отменить акт (Ф-АКТ-06) */
    private boolean canCancel;
    /** текущий сотрудник может отменить приёмку двухшагового акта: акт снова ждёт приёма */
    private boolean canUnaccept;

    /**
     * Вагон акта.
     */
    @Getter
    @Setter
    public static class Wagon {
        /** вагон (wagon.id) */
        private long wagon;
        private String number;
        private boolean withProperty;
        /** запись факта ответственных, открытая актом (transfer_act_wagon.wagon_responsible); null - не назначены */
        private Long wagonResponsible;
        /** ответственные, назначенные актом, по ФИО; пусто - не назначены; второй проход */
        private List<UserRef> usrs = new ArrayList<>();
    }
}
