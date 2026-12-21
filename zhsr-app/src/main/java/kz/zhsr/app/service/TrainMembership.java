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
import java.util.List;
import java.util.Map;

/**
 * Участие вагона в поезде (train_wagon) по журналу состава (trip_route_wagon_change) - второе состояние журнала
 * (doc/db-doc/journal-state-plan-fact.md). Строится по вагону: прицепка вводит вагон в поезд строки операции (вагон
 * из другого поезда переходит в него - поезда сливаются), отцепка - от маршрута рейса или от поезда на станции -
 * выводит вагон из поезда строки. Прибытие маршрута рейса поезд не меняет. Поезд без вагонов закрыт сам собой: у поезда
 * нет своих полей, кроме id.
 * <p>
 * Слой Факт строится заново по всем фактам вагона; слой План - от открытой записи Факта по ожидающим планам вагона в
 * порядке времени, просроченный план - временем последнего факта вагона. Все методы вызываются внутри транзакции.
 */
@Service
public class TrainMembership {

    /** Пребывание вагона в поезде. */
    private static final class Stay {
        final long train;
        final OffsetDateTime dbeg;
        OffsetDateTime dend;

        Stay(long train, OffsetDateTime dbeg) {
            this.train = train;
            this.dbeg = dbeg;
        }
    }

    private final Db db;
    private final TripRouteJournalStore store;

    public TrainMembership(Db db, TripRouteJournalStore store) {
        this.db = db;
        this.store = store;
    }

    /** Перестроить оба слоя участия вагонов в поездах. */
    public void rebuild(List<Long> wagons) throws Exception {
        for (long wagon : wagons) {
            rebuildFact(wagon);
            rebuildPlan(wagon);
        }
    }

    /**
     * Поезд вагона в слое kind на момент time; вагон не в поезде - null.
     *
     * @param kind TripRouteWagonKind
     */
    public Long trainAt(long wagon, int kind, OffsetDateTime time) throws Exception {
        DbRec rec = db.loadSqlRec(CompositionSql.trainAt(), Map.of("wagon", wagon, "kind", kind, "time", time));
        return rec == null ? null : rec.getLong("train");
    }

    /** Поезд вагона сейчас по факту; вагон не в поезде - null. */
    public Long currentTrain(long wagon) throws Exception {
        Map<String, Object> params = new HashMap<>();
        params.put("wagon", wagon);
        params.put("kind", TripRouteWagonKind.FACT);
        params.put("dend", null);
        DbRec rec = db.loadRec("train_wagon", params);
        return rec == null ? null : rec.getLong("train");
    }

    /** Вагоны поезда сейчас по факту. */
    public List<Long> currentWagons(long train) throws Exception {
        Map<String, Object> params = new HashMap<>();
        params.put("train", train);
        params.put("kind", TripRouteWagonKind.FACT);
        params.put("dend", null);
        return db.loadList("train_wagon", params).stream().map(r -> r.getLong("wagon")).toList();
    }

    /** Новый поезд: у поезда нет полей, кроме id. */
    public long create() throws Exception {
        return db.loadSqlRec(CompositionSql.trainCreate(), Map.of()).getLong("id");
    }

    private void rebuildFact(long wagon) throws Exception {
        db.deleteRec("train_wagon", Map.of("wagon", wagon, "kind", TripRouteWagonKind.FACT));
        List<DbRec> events = store.wagonChanges(Map.of("wagon", wagon, "kind", TripRouteWagonKind.FACT));
        write(wagon, TripRouteWagonKind.FACT, play(new ArrayList<>(), events, null));
    }

    private void rebuildPlan(long wagon) throws Exception {
        db.deleteRec("train_wagon", Map.of("wagon", wagon, "kind", TripRouteWagonKind.PLAN));
        List<Stay> stays = new ArrayList<>();
        Map<String, Object> open = new HashMap<>();
        open.put("wagon", wagon);
        open.put("kind", TripRouteWagonKind.FACT);
        open.put("dend", null);
        DbRec fact = db.loadRec("train_wagon", open);
        if (fact != null) {
            stays.add(new Stay(fact.getLong("train"), fact.getDateTimeTZ("dbeg")));
        }
        OffsetDateTime last = null;
        for (DbRec r : store.wagonChanges(Map.of("wagon", wagon, "kind", TripRouteWagonKind.FACT))) {
            last = r.getDateTimeTZ("dt");
        }
        OffsetDateTime floor = last;
        List<DbRec> plans = new ArrayList<>(store.wagonChanges(Map.of("wagon", wagon,
                "kind", TripRouteWagonKind.PLAN, "plan_status", TripRouteWagonPlanStatus.WAITING)));
        plans.sort(Comparator.<DbRec, OffsetDateTime>comparing(e -> timeOf(e, floor))
                .thenComparing(TripRouteJournalStore.JOURNAL_ORDER));
        write(wagon, TripRouteWagonKind.PLAN, play(stays, plans, floor));
    }

    /**
     * Применить прицепки и отцепки вагона по порядку: прицепка открывает пребывание в поезде строки (прежнее
     * пребывание в другом поезде закрывается), отцепка закрывает пребывание в поезде строки.
     *
     * @param floor время, раньше которого событие не применяется; null - время события
     */
    private static List<Stay> play(List<Stay> stays, List<DbRec> events, OffsetDateTime floor) {
        for (DbRec e : events) {
            OffsetDateTime time = timeOf(e, floor);
            long train = e.getLong("train");
            Stay open = stays.isEmpty() || stays.get(stays.size() - 1).dend != null ? null : stays.get(stays.size() - 1);
            if (e.getInt("change_type") == TripRouteWagonChangeType.ATTACH) {
                if (open != null && open.train == train) {
                    continue;
                }
                if (open != null) {
                    open.dend = time;
                }
                stays.add(new Stay(train, time));
            } else if (open != null && open.train == train) {
                open.dend = time;
            }
        }
        return stays;
    }

    /** Записать пребывания; пустое (конец не позже начала) пропускается. */
    private void write(long wagon, int kind, List<Stay> stays) throws Exception {
        for (Stay s : stays) {
            if (s.dend != null && !s.dend.isAfter(s.dbeg)) {
                continue;
            }
            Map<String, Object> values = new HashMap<>();
            values.put("train", s.train);
            values.put("wagon", wagon);
            values.put("kind", kind);
            values.put("dbeg", s.dbeg);
            values.put("dend", s.dend);
            db.insertRec("train_wagon", values);
        }
    }

    /** Время применения события: его время, но не раньше floor. */
    private static OffsetDateTime timeOf(DbRec event, OffsetDateTime floor) {
        OffsetDateTime dt = event.getDateTimeTZ("dt");
        return floor != null && dt.isBefore(floor) ? floor : dt;
    }

}
