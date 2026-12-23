package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kiscore.utils.UtDb;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.constants.LogChangeType;
import kz.zhsr.app.constants.TripRouteWagonChangeType;
import kz.zhsr.app.constants.TripRouteWagonPlanStatus;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Записи журнала состава маршрута рейса: операция (trip_route_wagon_change) с её вагонами
 * (trip_route_wagon_change_item) и изменениями журналов вагона (trip_route_wagon_change_effect). У загруженной записи
 * есть поле change_type - TripRouteWagonChangeType. Прицепка и отцепка - операция с одним вагоном: в записи и поля его
 * строки (wagon, seq, num, train) и изменений журналов вагона (wagon_location, wagon_status, wagon_responsible,
 * closed_wagon_responsible). У порядка и нумерации этих полей нет, вагоны - {@link #items}. id записи -
 * trip_route_wagon_change.id. Операция вне рейса (trip_route пуст) - только отцепка от поезда на станции. Поле
 * place_station - станция операции: станция остановки маршрута, а у операции вне рейса - её станция.
 */
@Service
public class TripRouteJournalStore {

    private static final String TABLE = "trip_route_wagon_change";
    private static final String ITEM = "trip_route_wagon_change_item";
    private static final String EFFECT = "trip_route_wagon_change_effect";
    private static final String ITEMS = "items";

    /** Поля изменений журналов вагона (trip_route_wagon_change_effect). */
    private static final List<String> EFFECT_FIELDS = List.of("wagon_location", "wagon_status", "wagon_responsible",
            "closed_wagon_responsible");

    private static final List<Integer> ONE_WAGON = List.of(TripRouteWagonChangeType.ATTACH, TripRouteWagonChangeType.DETACH);

    /** Вагон операции порядка и нумерации: позиция и номер в составе маршрута рейса. */
    record Item(long wagon, int seq, int num) {
    }

    /**
     * Порядок записей журнала: по времени; в один момент порядок и нумерация - после прицепок и отцепок; затем по id.
     */
    static final Comparator<DbRec> JOURNAL_ORDER = Comparator.<DbRec, OffsetDateTime>comparing(
                    r -> r.getDateTimeTZ("dt"))
            .thenComparing(TripRouteJournalStore::isSeq)
            .thenComparing(r -> r.getLong("id"));

    private final Db db;
    private final ActionLog actionLog;

    public TripRouteJournalStore(Db db, ActionLog actionLog) {
        this.db = db;
        this.actionLog = actionLog;
    }

    /** Это операция порядка и нумерации вагонов. */
    static boolean isSeq(DbRec rec) {
        return rec.getInt("change_type") == TripRouteWagonChangeType.SEQ_NUM;
    }

    /** Запись - операция вида type (TripRouteWagonChangeType). */
    static boolean isType(DbRec rec, int type) {
        return rec.getInt("change_type") == type;
    }

    /** Вагоны операции порядка и нумерации, по позиции. */
    @SuppressWarnings("unchecked")
    static List<Item> items(DbRec rec) {
        return (List<Item>) rec.get(ITEMS);
    }

    /** Записи всех видов по равенству полей операции (как Db.loadList), в порядке журнала. */
    List<DbRec> list(Map<String, Object> params) throws Exception {
        List<DbRec> recs = db.loadList(TABLE, params);
        if (recs.isEmpty()) {
            return new ArrayList<>();
        }
        List<DbRec> res = join(recs, db.loadList(ITEM, Map.of("trip_route_wagon_change", ids(recs))));
        res.sort(JOURNAL_ORDER);
        return res;
    }

    /**
     * Прицепки и отцепки по равенству полей операции и полей строки wagon, change_type и train (значение или список),
     * в порядке журнала.
     */
    public List<DbRec> wagonChanges(Map<String, Object> params) throws Exception {
        Map<String, Object> change = new HashMap<>(params);
        Map<String, Object> item = new HashMap<>();
        Object type = change.remove("change_type");
        item.put("change_type", type == null ? ONE_WAGON : type);
        Object train = change.remove("train");
        if (train != null) {
            item.put("train", train);
        }
        Object wagon = change.remove("wagon");
        List<DbRec> items = null;
        if (wagon != null) {
            if (wagon instanceof Collection<?> wagons && wagons.isEmpty()) {
                return new ArrayList<>();
            }
            item.put("wagon", wagon);
            items = db.loadList(ITEM, item);
            if (items.isEmpty()) {
                return new ArrayList<>();
            }
            change.put("id", UtDb.<Long>uniqueValues(items, "trip_route_wagon_change"));
        }
        List<DbRec> recs = db.loadList(TABLE, change);
        if (recs.isEmpty()) {
            return new ArrayList<>();
        }
        if (items == null) {
            item.put("trip_route_wagon_change", ids(recs));
            items = db.loadList(ITEM, item);
        }
        List<DbRec> res = join(recs, items);
        res.sort(JOURNAL_ORDER);
        return res;
    }

    /** Запись; нет - null. */
    DbRec load(long id) throws Exception {
        List<DbRec> recs = list(Map.of("id", id));
        return recs.isEmpty() ? null : recs.get(0);
    }

    /** Изменить поля операции; values - с id. Смена статуса плана - в историю действий своим видом. */
    void update(Map<String, Object> values) throws Exception {
        db.updateRec(TABLE, values);
        Object status = values.get("plan_status");
        int changeType = status == null ? LogChangeType.CHANGED : switch ((Integer) status) {
            case TripRouteWagonPlanStatus.CANCELLED -> LogChangeType.CANCELLED;
            case TripRouteWagonPlanStatus.DONE -> LogChangeType.DONE;
            default -> LogChangeType.RESTORED;
        };
        actionLog.add(ActionLog.WAGON_CHANGE, ((Number) values.get("id")).longValue(), changeType);
    }

    /** Изменить позицию и номер вагона прицепки id. */
    void updateAttach(long id, int seq, int num) throws Exception {
        db.updateRec(ITEM, Map.of("seq", seq, "num", num), Map.of("trip_route_wagon_change", id));
    }

    /** Изменить поезд вагона прицепки или отцепки id. */
    void updateTrain(long id, long train) throws Exception {
        db.updateRec(ITEM, Map.of("train", train), Map.of("trip_route_wagon_change", id));
    }

    /** Удалить операцию; строки и изменения журналов вагона удаляются вместе с ней. */
    void delete(long id) throws Exception {
        db.deleteRec(TABLE, id);
    }

    /**
     * Добавить прицепку или отцепку.
     *
     * @param values поля trip_route_wagon_change без id
     * @param seq    прицепка: позиция; отцепка - null
     * @param num    прицепка: номер вагона в составе; отцепка - null
     * @param train  поезд, в который вагон входит прицепкой или из которого выходит отцепкой
     * @param effect изменения журналов вагона (поля trip_route_wagon_change_effect); пусто - факт их не менял
     */
    long insert(Map<String, Object> values, long wagon, int changeType, Integer seq, Integer num, long train,
                Map<String, Object> effect) throws Exception {
        long id = db.insertRec(TABLE, new HashMap<>(values));
        actionLog.add(ActionLog.WAGON_CHANGE, id, LogChangeType.CREATED);
        Map<String, Object> item = new HashMap<>();
        item.put("trip_route_wagon_change", id);
        item.put("wagon", wagon);
        item.put("change_type", changeType);
        item.put("seq", seq);
        item.put("num", num);
        item.put("train", train);
        long itemId = db.insertRec(ITEM, item);
        if (effect.values().stream().anyMatch(v -> v != null)) {
            Map<String, Object> rec = new HashMap<>(effect);
            rec.put("trip_route_wagon_change_item", itemId);
            db.insertRec(EFFECT, rec);
        }
        return id;
    }

    /**
     * Добавить порядок и нумерацию.
     *
     * @param values поля trip_route_wagon_change без id
     * @param items  все вагоны состава
     */
    void insertSeq(Map<String, Object> values, List<Item> items) throws Exception {
        long id = db.insertRec(TABLE, new HashMap<>(values));
        actionLog.add(ActionLog.WAGON_CHANGE, id, LogChangeType.CREATED);
        insertItems(id, items);
    }

    /** Заменить вагоны операции порядка и нумерации id. */
    void setItems(long id, List<Item> items) throws Exception {
        db.deleteRec(ITEM, Map.of("trip_route_wagon_change", id));
        insertItems(id, items);
    }

    private void insertItems(long id, List<Item> items) throws Exception {
        for (Item item : items) {
            db.insertRec(ITEM, Map.of("trip_route_wagon_change", id, "wagon", item.wagon(),
                    "change_type", TripRouteWagonChangeType.SEQ_NUM, "seq", item.seq(), "num", item.num()));
        }
    }

    private static List<Long> ids(List<DbRec> recs) throws Exception {
        return List.copyOf(UtDb.<Long>uniqueValues(recs, "id"));
    }

    /** Записи из операций и их строк; операция без строки из items пропускается. */
    private List<DbRec> join(List<DbRec> recs, List<DbRec> items) throws Exception {
        if (items.isEmpty()) {
            return new ArrayList<>();
        }
        Map<Long, List<DbRec>> byChange = UtDb.collectGroupBy_records(items, "trip_route_wagon_change");
        Map<Long, Long> stopStations = new HashMap<>();
        List<Long> stops = recs.stream().map(r -> r.getLong("route_station")).filter(v -> v != null).distinct()
                .toList();
        if (!stops.isEmpty()) {
            for (DbRec stop : db.loadList("route_station", Map.of("id", stops))) {
                stopStations.put(stop.getLong("id"), stop.getLong("station"));
            }
        }
        List<Long> oneWagon = items.stream()
                .filter(i -> i.getInt("change_type") != TripRouteWagonChangeType.SEQ_NUM)
                .map(i -> i.getLong("id")).toList();
        Map<Long, DbRec> effects = new HashMap<>();
        if (!oneWagon.isEmpty()) {
            for (DbRec e : db.loadList(EFFECT, Map.of("trip_route_wagon_change_item", oneWagon))) {
                effects.put(e.getLong("trip_route_wagon_change_item"), e);
            }
        }
        List<DbRec> res = new ArrayList<>();
        for (DbRec rec : recs) {
            List<DbRec> own = byChange.get(rec.getLong("id"));
            if (own == null) {
                continue;
            }
            DbRec first = own.get(0);
            int type = first.getInt("change_type");
            rec.put("change_type", type);
            Long stop = rec.getLong("route_station");
            rec.put("place_station", stop != null ? stopStations.get(stop) : rec.getLong("station"));
            if (type == TripRouteWagonChangeType.SEQ_NUM) {
                rec.put(ITEMS, own.stream()
                        .map(i -> new Item(i.getLong("wagon"), i.getInt("seq"), i.getInt("num")))
                        .sorted(Comparator.comparingInt(Item::seq))
                        .toList());
            } else {
                rec.put("wagon", first.get("wagon"));
                rec.put("seq", first.get("seq"));
                rec.put("num", first.get("num"));
                rec.put("train", first.get("train"));
                DbRec effect = effects.get(first.getLong("id"));
                for (String field : EFFECT_FIELDS) {
                    rec.put(field, effect == null ? null : effect.get(field));
                }
            }
            res.add(rec);
        }
        return res;
    }

}
