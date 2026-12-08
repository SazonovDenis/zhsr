package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.constants.TrainWagonChangeType;
import kz.zhsr.app.constants.TrainWagonPlanStatus;
import kz.zhsr.core.constants.TrainWagonKind;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToLongFunction;

/**
 * Участие вагонов в поезде (train_wagon) по журналу поезда (train_wagon_change): прицепки, отцепки и операции порядка
 * и нумерации - техника «журнал и состояние» (doc/db-doc/journal-state-plan-fact.md). Группа - вагоны поезда:
 * прицепка на позицию сдвигает вагоны с неё на 1 назад, отцепка - вагоны за отцепленным на 1 вперёд, операция порядка
 * и нумерации переставляет вагоны ({@link #reorder}) и задаёт номера; каждое изменение позиции или номера закрывает
 * запись участия вагона и создаёт новую.
 * <p>
 * Номер остаётся у вагона, пока его не изменит операция порядка и нумерации. Номера в составе не повторяются: если
 * применение записей одного времени даёт повтор (противоречивые планы), номер сохраняют сначала вагоны операции порядка
 * и нумерации, затем остальные вагоны состава, затем прицепляемые; прочие получают свободный ({@link #freeNum}).
 * <p>
 * Слой Факт - история: записи Факта журнала применяются при создании, временем не раньше последнего Факта поезда.
 * Слой План - ожидаемый состав: перестраивается целиком при каждом изменении журнала поезда - открытые записи Факта
 * копируются, затем применяются ожидающие записи Плана журнала; просроченный план - временем последнего Факта поезда.
 * Проверки и права - у вызывающего ({@link TrainService}); все методы вызываются внутри транзакции.
 */
@Service
public class TrainJournal {

    /** Вагон в составе: позиция, номер и открытая запись участия. */
    private static final class Slot {
        final long wagon;
        /** train_wagon.id открытой записи; 0 - записи ещё нет */
        long record;
        int seq;
        /** номер по открытой записи */
        int num;
        /** номер после применяемых событий */
        int newNum;
        OffsetDateTime dbeg;

        Slot(long wagon) {
            this.wagon = wagon;
        }
    }

    private final Db db;
    private final TrainJournalStore store;

    public TrainJournal(Db db, TrainJournalStore store) {
        this.db = db;
        this.store = store;
    }

    // --- чтение

    /** Время последней записи Факта журнала поезда; фактов нет - null. */
    public OffsetDateTime lastFact(long train) throws Exception {
        DbRec rec = db.loadSqlRec(TrainSql.lastTrainFact(), Map.of("train", train, "fact", TrainWagonKind.FACT));
        return rec == null || rec.get("dt") == null ? null : rec.getDateTimeTZ("dt");
    }

    /** Время последней записи Факта журнала вагона во всех поездах; фактов нет - null. */
    public OffsetDateTime lastWagonFact(long wagon) throws Exception {
        DbRec rec = db.loadSqlRec(TrainSql.lastWagonFact(), Map.of("wagon", wagon, "fact", TrainWagonKind.FACT,
                "attach", TrainWagonChangeType.ATTACH, "detach", TrainWagonChangeType.DETACH));
        return rec == null || rec.get("dt") == null ? null : rec.getDateTimeTZ("dt");
    }

    /**
     * Записи участия поезда слоя kind на момент time, по позиции.
     *
     * @param kind TrainWagonKind
     */
    public List<DbRec> at(long train, int kind, OffsetDateTime time) throws Exception {
        return db.loadSql(TrainSql.statesAt(), Map.of("train", train, "kind", kind, "time", time));
    }

    /**
     * Факт прицепки, с которого началось участие вагона в поезде, действующее в момент time: последняя запись Факта
     * прицепки вагона к поезду не позже time; нет - null.
     */
    public Long attachOf(long train, long wagon, OffsetDateTime time) throws Exception {
        DbRec rec = db.loadSqlRec(TrainSql.attachOf(), Map.of("train", train, "wagon", wagon, "time", time,
                "fact", TrainWagonKind.FACT, "attach", TrainWagonChangeType.ATTACH));
        return rec == null ? null : rec.getLong("id");
    }

    // --- изменение

    /**
     * Применить к слою Факт записи Факта журнала поезда со временем time (п. 5 и 7 техники): записи Факта участия
     * поезда, созданные с этого времени, удаляются, закрытые с этого времени - снова открыты, затем записи Факта
     * журнала поезда с этого времени применяются по порядку. time - время новой записи Факта (не раньше последнего
     * Факта поезда) или удалённой (любое: оставшиеся Факты с этого времени применяются заново).
     */
    public void applyFact(long train, OffsetDateTime time) throws Exception {
        Map<String, Object> params = Map.of("train", train, "kind", TrainWagonKind.FACT, "time", time);
        db.execSql(TrainSql.deleteStatesFrom(), params);
        db.execSql(TrainSql.reopenStatesFrom(), params);
        List<Slot> order = new ArrayList<>();
        for (DbRec r : db.loadSql(TrainSql.openStates(), Map.of("train", train, "kind", TrainWagonKind.FACT))) {
            order.add(slot(r));
        }
        List<DbRec> events = store.list(Map.of("train", train, "kind", TrainWagonKind.FACT)).stream()
                .filter(r -> !r.getDateTimeTZ("dt").isBefore(time))
                .toList();
        play(train, TrainWagonKind.FACT, order, events, null);
    }

    /**
     * Перестроить слой План поезда - ожидаемый состав (п. 5 техники): записи Плана участия удаляются; открытые записи
     * Факта копируются с тем же началом; ожидающие записи Плана журнала применяются по порядку времени, просроченные -
     * временем последнего Факта поезда.
     */
    public void rebuildPlan(long train) throws Exception {
        db.deleteRec("train_wagon", Map.of("train", train, "kind", TrainWagonKind.PLAN));
        List<Slot> order = new ArrayList<>();
        for (DbRec r : db.loadSql(TrainSql.openStates(), Map.of("train", train, "kind", TrainWagonKind.FACT))) {
            Slot s = slot(r);
            s.record = insert(train, s.wagon, TrainWagonKind.PLAN, s.seq, s.num, s.dbeg);
            order.add(s);
        }
        OffsetDateTime last = lastFact(train);
        List<DbRec> plans = new ArrayList<>(store.list(Map.of("train", train, "kind", TrainWagonKind.PLAN,
                "plan_status", TrainWagonPlanStatus.WAITING)));
        plans.sort(Comparator.<DbRec, OffsetDateTime>comparing(e -> timeOf(e, last))
                .thenComparing(TrainJournalStore.JOURNAL_ORDER));
        play(train, TrainWagonKind.PLAN, order, plans, last);
    }

    // --- внутреннее

    /**
     * Применить события по порядку: события одного времени - вместе, у каждого вагона, позиция которого изменилась,
     * закрывается одна запись и создаётся одна.
     *
     * @param floor время, раньше которого событие не применяется (последний Факт поезда); null - время события
     */
    private void play(long train, int kind, List<Slot> order, List<DbRec> events, OffsetDateTime floor)
            throws Exception {
        int i = 0;
        while (i < events.size()) {
            OffsetDateTime time = timeOf(events.get(i), floor);
            List<Slot> was = new ArrayList<>(order);
            Set<Long> listed = new HashSet<>();
            Set<Long> attached = new HashSet<>();
            while (i < events.size() && timeOf(events.get(i), floor).isEqual(time)) {
                step(order, events.get(i), listed, attached);
                i++;
            }
            resolveNums(order, listed, attached);
            commit(train, kind, was, order, time);
        }
    }

    /**
     * Переставить элементы списка в порядке wanted (id вагонов): вагоны из wanted меняются местами между собой - на
     * позициях, которые они занимают; вагоны, которых нет в wanted, остаются на местах; вагоны wanted, которых нет в
     * списке, пропускаются.
     */
    static <T> void reorder(List<T> list, ToLongFunction<T> wagon, List<Long> wanted) {
        List<Integer> places = new ArrayList<>();
        List<T> moved = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            if (wanted.contains(wagon.applyAsLong(list.get(i)))) {
                places.add(i);
                moved.add(list.get(i));
            }
        }
        moved.sort(Comparator.comparingInt(item -> wanted.indexOf(wagon.applyAsLong(item))));
        for (int i = 0; i < places.size(); i++) {
            list.set(places.get(i), moved.get(i));
        }
    }

    /**
     * Номер для вагона на позиции pos, если номер не задан или занят: позиция, а занята и она - наименьший свободный.
     */
    static int freeNum(Set<Integer> used, int pos) {
        if (!used.contains(pos)) {
            return pos;
        }
        int num = 1;
        while (used.contains(num)) {
            num++;
        }
        return num;
    }

    /**
     * Состав после операции порядка и нумерации: вагоны операции переставляются ({@link #reorder}) и получают её номера;
     * остальные вагоны остаются на местах со своими номерами, занятый операцией номер заменяется свободным.
     *
     * @param composition состав до операции, по позиции
     * @param items       вагоны операции
     * @return все вагоны состава с новыми позициями и номерами
     */
    static List<TrainJournalStore.Item> applied(List<TrainJournalStore.Item> composition,
                                                List<TrainJournalStore.Item> items) {
        List<Slot> order = new ArrayList<>();
        for (TrainJournalStore.Item item : composition) {
            Slot s = new Slot(item.wagon());
            s.newNum = item.num();
            order.add(s);
        }
        Set<Long> listed = new HashSet<>();
        reorderNums(order, items, listed);
        resolveNums(order, listed, Set.of());
        List<TrainJournalStore.Item> res = new ArrayList<>();
        for (int i = 0; i < order.size(); i++) {
            res.add(new TrainJournalStore.Item(order.get(i).wagon, i + 1, order.get(i).newNum));
        }
        return res;
    }

    private static void reorderNums(List<Slot> order, List<TrainJournalStore.Item> items, Set<Long> listed) {
        reorder(order, s -> s.wagon, items.stream().map(TrainJournalStore.Item::wagon).toList());
        for (TrainJournalStore.Item item : items) {
            for (Slot s : order) {
                if (s.wagon == item.wagon()) {
                    s.newNum = item.num();
                    listed.add(s.wagon);
                }
            }
        }
    }

    /** Убрать повторы номеров: порядок, в котором вагоны сохраняют номер, - в описании класса. */
    private static void resolveNums(List<Slot> order, Set<Long> listed, Set<Long> attached) {
        List<Slot> byPriority = new ArrayList<>(order);
        byPriority.sort(Comparator.comparingInt(s -> listed.contains(s.wagon) ? 0
                : attached.contains(s.wagon) ? 2 : 1));
        Set<Integer> used = new HashSet<>();
        List<Slot> repeated = new ArrayList<>();
        for (Slot s : byPriority) {
            if (!used.add(s.newNum)) {
                repeated.add(s);
            }
        }
        for (Slot s : repeated) {
            s.newNum = freeNum(used, order.indexOf(s) + 1);
            used.add(s.newNum);
        }
    }

    /**
     * Прицепка ставит вагон на позицию (больше числа вагонов - последним), отцепка убирает, повтор не меняет; порядок и
     * нумерация переставляет вагоны и задаёт номера.
     *
     * @param listed   вагоны, номер которых задала операция порядка и нумерации
     * @param attached прицепленные вагоны
     */
    private static void step(List<Slot> order, DbRec event, Set<Long> listed, Set<Long> attached) {
        if (TrainJournalStore.isSeq(event)) {
            reorderNums(order, TrainJournalStore.items(event), listed);
            return;
        }
        long wagon = event.getLong("wagon");
        int index = -1;
        for (int j = 0; j < order.size(); j++) {
            if (order.get(j).wagon == wagon) {
                index = j;
            }
        }
        if (event.getInt("change_type") == TrainWagonChangeType.ATTACH) {
            if (index >= 0) {
                return;
            }
            int pos = Math.min(Math.max(event.getInt("seq"), 1), order.size() + 1);
            Slot slot = new Slot(wagon);
            slot.newNum = event.getInt("num");
            order.add(pos - 1, slot);
            attached.add(wagon);
        } else if (index >= 0) {
            order.remove(index);
        }
    }

    /**
     * Записать изменения состава временем time: у вагона, который ушёл или сменил позицию или номер, запись закрывается (запись
     * этого же времени - удаляется); у вагона без открытой записи - создаётся. Сначала закрытие, затем создание.
     */
    private void commit(long train, int kind, List<Slot> was, List<Slot> order, OffsetDateTime time)
            throws Exception {
        for (Slot s : was) {
            int index = order.indexOf(s);
            if (s.record != 0 && (index < 0 || index + 1 != s.seq || s.newNum != s.num)) {
                if (s.dbeg.isEqual(time)) {
                    db.deleteRec("train_wagon", s.record);
                } else {
                    db.updateRec("train_wagon", Map.of("id", s.record, "dend", time));
                }
                s.record = 0;
            }
        }
        for (int j = 0; j < order.size(); j++) {
            Slot s = order.get(j);
            if (s.record == 0) {
                s.seq = j + 1;
                s.num = s.newNum;
                s.dbeg = time;
                s.record = insert(train, s.wagon, kind, s.seq, s.num, time);
            }
        }
    }

    private long insert(long train, long wagon, int kind, int seq, int num, OffsetDateTime dbeg) throws Exception {
        Map<String, Object> values = new HashMap<>();
        values.put("train", train);
        values.put("wagon", wagon);
        values.put("kind", kind);
        values.put("seq", seq);
        values.put("num", num);
        values.put("dbeg", dbeg);
        return db.insertRec("train_wagon", values);
    }

    private static Slot slot(DbRec r) {
        Slot s = new Slot(r.getLong("wagon"));
        s.record = r.getLong("id");
        s.seq = r.getInt("seq");
        s.num = r.getInt("num");
        s.newNum = s.num;
        s.dbeg = r.getDateTimeTZ("dbeg");
        return s;
    }

    /** Время применения события: его время, но не раньше floor. */
    private static OffsetDateTime timeOf(DbRec event, OffsetDateTime floor) {
        OffsetDateTime dt = event.getDateTimeTZ("dt");
        return floor != null && dt.isBefore(floor) ? floor : dt;
    }

}
