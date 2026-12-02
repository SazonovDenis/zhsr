package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.repository.Db;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Журнал принадлежности вагона (wagon_relation): депо приписки или участок, ровно одно из двух. Запись действует с
 * dbeg по dend (не включая); dend пуст - текущая запись. Изменение - закрыть текущую запись и открыть новую; ссылка на
 * текущую запись хранится в кэше wagon_info.wagon_relation. Меняет только администратор.
 */
@Component
public class WagonRelationJournal {

    private final Db db;

    public WagonRelationJournal(Db db) {
        this.db = db;
    }

    /**
     * Задать принадлежность вагона временем time. Совпадает с текущей - ничего не меняется.
     *
     * @param depot   депо приписки; null - принадлежность участком
     * @param section участок; null - принадлежность депо. Оба null - принадлежности больше нет
     */
    public void set(long wagon, Long depot, Long section, OffsetDateTime time) throws Exception {
        if (depot != null && section != null) {
            throw ApiException.badRequest("Принадлежность вагона - депо приписки или участок, не оба");
        }
        Map<String, Object> open = new HashMap<>();
        open.put("wagon", wagon);
        open.put("dend", null);
        DbRec current = db.loadRec("wagon_relation", open);
        if (current != null && Objects.equals(current.getLong("depot"), depot)
                && Objects.equals(current.getLong("section"), section)) {
            return;
        }
        if (current != null) {
            if (!time.isAfter(current.getDateTimeTZ("dbeg"))) {
                throw ApiException.badRequest("Время изменения должно быть позже начала текущей принадлежности");
            }
            db.updateRec("wagon_relation", Map.of("id", current.getLong("id"), "dend", time));
        }
        Long opened = null;
        if (depot != null || section != null) {
            Map<String, Object> rec = new HashMap<>();
            rec.put("wagon", wagon);
            rec.put("dbeg", time);
            rec.put("depot", depot);
            rec.put("section", section);
            opened = db.insertRec("wagon_relation", rec);
        }
        Map<String, Object> info = new HashMap<>();
        info.put("wagon_relation", opened);
        db.updateRec("wagon_info", info, Map.of("wagon", wagon));
    }

}
