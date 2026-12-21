package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.constants.TripRouteWagonChangeType;
import kz.zhsr.app.constants.TripRouteWagonPlanStatus;
import kz.zhsr.core.constants.TripRouteWagonKind;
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
 * Участие вагонов в маршруте рейса (trip_route_wagon) по журналу состава (trip_route_wagon_change): прицепки, отцепки и
 * операции порядка и нумерации маршрута рейса - техника «журнал и состояние» (doc/db-doc/journal-state-plan-fact.md).
 * Группа - вагоны маршрута рейса:
 * прицепка на позицию сдвигает вагоны с неё на 1 назад, отцепка - вагоны за отцепленным на 1 вперёд, операция порядка
 * и нумерации переставляет вагоны ({@link #reorder}) и задаёт номера; каждое изменение позиции или номера закрывает
 * запись участия вагона и создаёт новую.
 * <p>
 * Номер остаётся у вагона, пока его не изменит операция порядка и нумерации. Номера в составе не повторяются: если
 * применение записей одного времени даёт повтор (противоречивые планы), номер сохраняют сначала вагоны операции порядка
 * и нумерации, затем остальные вагоны состава, затем прицепляемые; прочие получают свободный ({@link #freeNum}).
 * <p>
 * Слой Факт - история: записи Факта журнала применяются при создании, временем не раньше последнего Факта маршрута
 * рейса. Слой План - ожидаемый состав: перестраивается целиком при каждом изменении журнала маршрута рейса - открытые
 * записи Факта копируются, затем применяются ожидающие записи Плана журнала; просроченный план - временем последнего
 * Факта маршрута рейса.
 * <p>
 * Прибытие выводит вагоны из маршрута рейса: после применения событий открытые записи закрываются временем прибытия -
 * у Факта фактическим, у Плана фактическим, а до прибытия - плановым; запись, начатая не раньше прибытия, удаляется.
 * Поезд вагонов ({@link TrainMembership}) прибытие не меняет.
 * <p>
 * Проверки и права - у вызывающего ({@link CompositionService}); все методы вызываются внутри транзакции.
 */
@Service
public class TripRouteJournal {

    /** Вагон в составе: позиция, номер и открытая запись участия. */
    private static final class Slot {
        final long wagon;
        /** trip_route_wagon.id открытой записи; 0 - записи ещё нет */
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
    private final TripRouteJournalStore store;

    public TripRouteJournal(Db db, TripRouteJournalStore store) {
        this.db = db;
        this.store = store;
    }

    // --- чтение

    /** Время последней записи Факта журнала маршрута рейса; фактов нет - null. */
    public OffsetDateTime lastFact(long tripRoute) throws Exception {
        DbRec rec = db.loadSqlRec(CompositionSql.lastFact(), Map.of("tripRoute", tripRoute,
                "fact", TripRouteWagonKind.FACT));
        return rec == null || rec.get("dt") == null ? null : rec.getDateTimeTZ("dt");
    }

    /** Время последней записи Факта прицепки или отцепки вагона во всех маршрутах рейса и вне рейса; нет - null. */
    public OffsetDateTime lastWagonFact(long wagon) throws Exception {
        DbRec rec = db.loadSqlRec(CompositionSql.lastWagonFact(), Map.of("wagon", wagon, "fact", TripRouteWagonKind.FACT,
                "attach", TripRouteWagonChangeType.ATTACH, "detach", TripRouteWagonChangeType.DETACH));
        return rec == null || rec.get("dt") == null ? null : rec.getDateTimeTZ("dt");
    }

    /**
     * Записи участия маршрута рейса слоя kind на момент time, по позиции. План раньше последнего Факта маршрута рейса
     * действует с последнего Факта: слой План на такое время - на время последнего Факта.
     *
     * @param kind TripRouteWagonKind
     */
    public List<DbRec> at(long tripRoute, int kind, OffsetDateTime time) throws Exception {
        if (kind == TripRouteWagonKind.PLAN) {
            OffsetDateTime last = lastFact(tripRoute);
            if (last != null && time.isBefore(last)) {
                time = last;
            }
        }
        return db.loadSql(CompositionSql.statesAt(), Map.of("tripRoute", tripRoute, "kind", kind, "time", time));
    }

    /**
     * Факт прицепки, с которого началось участие вагона в маршруте рейса, действующее в момент time: последняя запись
     * Факта прицепки вагона к маршруту рейса не позже time; нет - null.
     */
    public Long attachOf(long tripRoute, long wagon, OffsetDateTime time) throws Exception {
        DbRec rec = db.loadSqlRec(CompositionSql.attachOf(), Map.of("tripRoute", tripRoute, "wagon", wagon, "time", time,
                "fact", TripRouteWagonKind.FACT, "attach", TripRouteWagonChangeType.ATTACH));
        return rec == null ? null : rec.getLong("id");
    }

    // --- изменение

    /**
     * Применить к слою Факт записи Факта журнала маршрута рейса со временем time (п. 5 и 7 техники): записи Факта
     * участия, созданные с этого времени, удаляются, закрытые с этого времени - снова открыты, затем записи Факта
     * журнала с этого времени применяются по порядку и открытые записи закрываются прибытием. time - время новой записи
     * Факта (не раньше последнего Факта маршрута рейса) или удалённой (любое: оставшиеся Факты с этого времени
     * применяются заново), или отметки прибытия.
     */
    public void applyFact(long tripRoute, OffsetDateTime time) throws Exception {
        Map<String, Object> params = Map.of("tripRoute", tripRoute, "kind", TripRouteWagonKind.FACT, "time", time);
        db.execSql(CompositionSql.deleteStatesFrom(), params);
        db.execSql(CompositionSql.reopenStatesFrom(), params);
        List<Slot> order = new ArrayList<>();
        for (DbRec r : db.loadSql(CompositionSql.openStates(), Map.of("tripRoute", tripRoute,
                "kind", TripRouteWagonKind.FACT))) {
            order.add(slot(r));
        }
        List<DbRec> events = store.list(Map.of("trip_route", tripRoute, "kind", TripRouteWagonKind.FACT)).stream()
                .filter(r -> !r.getDateTimeTZ("dt").isBefore(time))
                .toList();
        play(tripRoute, TripRouteWagonKind.FACT, order, events, null);
        closeAtArrival(tripRoute, TripRouteWagonKind.FACT, arrival(tripRoute, true));
    }

    /**
     * Перестроить слой План маршрута рейса - ожидаемый состав (п. 5 техники): записи Плана участия удаляются;
     * записи Факта копируются с тем же началом и концом (закрытые прибытием - тоже: после прибытия ожидаемый состав
     * совпадает с фактом); ожидающие записи Плана журнала применяются по порядку времени, просроченные - временем
     * последнего Факта маршрута рейса; открытые записи закрываются прибытием - фактическим, а до прибытия плановым.
     */
    public void rebuildPlan(long tripRoute) throws Exception {
        db.deleteRec("trip_route_wagon", Map.of("trip_route", tripRoute, "kind", TripRouteWagonKind.PLAN));
        OffsetDateTime arrived = arrival(tripRoute, true);
        List<Slot> order = new ArrayList<>();
        List<DbRec> facts = arrived == null
                ? db.loadSql(CompositionSql.openStates(), Map.of("tripRoute", tripRoute, "kind", TripRouteWagonKind.FACT))
                : db.loadSql(CompositionSql.arrivedStates(), Map.of("tripRoute", tripRoute,
                "kind", TripRouteWagonKind.FACT, "arrived", arrived));
        for (DbRec r : facts) {
            Slot s = slot(r);
            s.record = insert(tripRoute, s.wagon, TripRouteWagonKind.PLAN, s.seq, s.num, s.dbeg);
            order.add(s);
        }
        if (arrived != null) {
            closeAtArrival(tripRoute, TripRouteWagonKind.PLAN, arrived);
            return;
        }
        OffsetDateTime last = lastFact(tripRoute);
        List<DbRec> plans = new ArrayList<>(store.list(Map.of("trip_route", tripRoute,
                "kind", TripRouteWagonKind.PLAN, "plan_status", TripRouteWagonPlanStatus.WAITING)));
        plans.sort(Comparator.<DbRec, OffsetDateTime>comparing(e -> timeOf(e, last))
                .thenComparing(TripRouteJournalStore.JOURNAL_ORDER));
        play(tripRoute, TripRouteWagonKind.PLAN, order, plans, last);
        closeAtArrival(tripRoute, TripRouteWagonKind.PLAN, arrival(tripRoute, false));
    }

    /**
     * Время прибытия маршрута рейса: фактическое; не прибыл - плановое (плановое отправление плюс время в пути), а при
     * onlyFact - null.
     */
    OffsetDateTime arrival(long tripRoute, boolean onlyFact) throws Exception {
        DbRec rec = db.loadSqlRec(CompositionSql.arrival(), Map.of("tripRoute", tripRoute));
        if (rec.get("arrived_dt") != null) {
            return rec.getDateTimeTZ("arrived_dt");
        }
        return onlyFact ? null : rec.getDateTimeTZ("arrival");
    }

    /**
     * Закрыть открытые записи слоя kind временем прибытия arrival: запись с началом не раньше прибытия удаляется.
     * arrival null - ничего.
     */
    private void closeAtArrival(long tripRoute, int kind, OffsetDateTime arrival) throws Exception {
        if (arrival == null) {
            return;
        }
        Map<String, Object> params = Map.of("tripRoute", tripRoute, "kind", kind, "time", arrival);
        db.execSql(CompositionSql.deleteOpenFrom(), params);
        db.execSql(CompositionSql.closeOpen(), params);
    }

    // --- внутреннее

    /**
     * Применить события по порядку: события одного времени - вместе, у каждого вагона, позиция которого изменилась,
     * закрывается одна запись и создаётся одна.
     *
     * @param floor время, раньше которого событие не применяется (последний Факт маршрута рейса); null - время
     *              события
     */
    private void play(long tripRoute, int kind, List<Slot> order, List<DbRec> events, OffsetDateTime floor)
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
            commit(tripRoute, kind, was, order, time);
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
    static List<TripRouteJournalStore.Item> applied(List<TripRouteJournalStore.Item> composition,
                                                    List<TripRouteJournalStore.Item> items) {
        List<Slot> order = new ArrayList<>();
        for (TripRouteJournalStore.Item item : composition) {
            Slot s = new Slot(item.wagon());
            s.newNum = item.num();
            order.add(s);
        }
        Set<Long> listed = new HashSet<>();
        reorderNums(order, items, listed);
        resolveNums(order, listed, Set.of());
        List<TripRouteJournalStore.Item> res = new ArrayList<>();
        for (int i = 0; i < order.size(); i++) {
            res.add(new TripRouteJournalStore.Item(order.get(i).wagon, i + 1, order.get(i).newNum));
        }
        return res;
    }

    private static void reorderNums(List<Slot> order, List<TripRouteJournalStore.Item> items, Set<Long> listed) {
        reorder(order, s -> s.wagon, items.stream().map(TripRouteJournalStore.Item::wagon).toList());
        for (TripRouteJournalStore.Item item : items) {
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
        if (TripRouteJournalStore.isSeq(event)) {
            reorderNums(order, TripRouteJournalStore.items(event), listed);
            return;
        }
        long wagon = event.getLong("wagon");
        int index = -1;
        for (int j = 0; j < order.size(); j++) {
            if (order.get(j).wagon == wagon) {
                index = j;
            }
        }
        if (event.getInt("change_type") == TripRouteWagonChangeType.ATTACH) {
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
    private void commit(long tripRoute, int kind, List<Slot> was, List<Slot> order, OffsetDateTime time)
            throws Exception {
        for (Slot s : was) {
            int index = order.indexOf(s);
            if (s.record != 0 && (index < 0 || index + 1 != s.seq || s.newNum != s.num)) {
                if (s.dbeg.isEqual(time)) {
                    db.deleteRec("trip_route_wagon", s.record);
                } else {
                    db.updateRec("trip_route_wagon", Map.of("id", s.record, "dend", time));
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
                s.record = insert(tripRoute, s.wagon, kind, s.seq, s.num, time);
            }
        }
    }

    private long insert(long tripRoute, long wagon, int kind, int seq, int num, OffsetDateTime dbeg)
            throws Exception {
        Map<String, Object> values = new HashMap<>();
        values.put("trip_route", tripRoute);
        values.put("wagon", wagon);
        values.put("kind", kind);
        values.put("seq", seq);
        values.put("num", num);
        values.put("dbeg", dbeg);
        return db.insertRec("trip_route_wagon", values);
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
