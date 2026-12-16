package kz.zhsr.core.constants;

/**
 * Состояние передачи вагона: id transfer_status_type (db/dict/transfer_status_type.tsv). Системный справочник: значения меняются только вместе с
 * кодом; при старте zhsr-app (SystemDicts) сверяет их с БД.
 * <p>
 * Сгенерировано zhsr-database/gen-constants.py из db/dict/transfer_status_type.tsv - не править вручную.
 */
public final class TransferStatus {

    public static final String TABLE = "transfer_status_type";

    /** Ожидает приёма - вагон сдан, приём не отмечен; расположение вагона не меняется */
    public static final long PENDING = 1;
    /** Принят - вагон принят: расположение вагона изменено */
    public static final long DONE = 2;
    /** Отказ - принимающая сторона отказала в приёме вагона с причиной; расположение вагона не меняется */
    public static final long REJECTED = 3;
    /** Отменён - передача вагона отменена с актом отмены transfer_cancel_act; записи журналов, открытые передачей, удалены */
    public static final long CANCELLED = 4;

    private TransferStatus() {
    }

}
