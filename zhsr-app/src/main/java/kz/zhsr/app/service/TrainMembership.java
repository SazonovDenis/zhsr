package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kiscore.utils.UtDb;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.constants.TripRouteWagonChangeType;
import kz.zhsr.app.constants.TripRouteWagonPlanStatus;
import kz.zhsr.core.constants.TripRouteWagonKind;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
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

    private static final List<String> ROW_KEYS = List.of("wagon", "kind", "train");

    private final Db db;
    private final TripRouteJournalStore store;

    public TrainMembership(Db db, TripRouteJournalStore store) {
        this.db = db;
        this.store = store;
    }

    /** Перестроить оба слоя участия вагонов в поездах: расчёт в памяти, в БД записывается только разница. */
    public void rebuild(List<Long> wagons) throws Exception {
        if (wagons.isEmpty()) {
            return;
        }
        Map<Long, List<DbRec>> facts = UtDb.collectGroupBy_records(store.wagonChanges(Map.of("wagon", wagons,
                "kind", TripRouteWagonKind.FACT)), "wagon");
        Map<Long, List<DbRec>> plans = UtDb.collectGroupBy_records(store.wagonChanges(Map.of("wagon", wagons,
                "kind", TripRouteWagonKind.PLAN, "plan_status", TripRouteWagonPlanStatus.WAITING)), "wagon");
        List<Map<String, Object>> rows = new ArrayList<>();
        for (long wagon : new LinkedHashSet<>(wagons)) {
            List<DbRec> events = facts.getOrDefault(wagon, List.of());
            List<Stay> fact = play(new ArrayList<>(), events, null);
            addRows(rows, wagon, TripRouteWagonKind.FACT, fact);
            // ожидаемый поезд: открытое пребывание по факту и планы, просроченные - временем последнего факта
            List<Stay> plan = new ArrayList<>();
            fact.stream().filter(s -> s.dend == null).forEach(s -> plan.add(new Stay(s.train, s.dbeg)));
            OffsetDateTime floor = events.isEmpty() ? null : events.get(events.size() - 1).getDateTimeTZ("dt");
            List<DbRec> waiting = new ArrayList<>(plans.getOrDefault(wagon, List.of()));
            waiting.sort(Comparator.<DbRec, OffsetDateTime>comparing(e -> timeOf(e, floor))
                    .thenComparing(TripRouteJournalStore.JOURNAL_ORDER));
            addRows(rows, wagon, TripRouteWagonKind.PLAN, play(plan, waiting, floor));
        }
        StateRows.write(db, "train_wagon", db.loadList("train_wagon", Map.of("wagon", wagons)), rows, ROW_KEYS);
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

    /** Записи пребываний; пустое (конец не позже начала) пропускается. */
    private static void addRows(List<Map<String, Object>> rows, long wagon, int kind, List<Stay> stays) {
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
            rows.add(values);
        }
    }

    /** Время применения события: его время, но не раньше floor. */
    private static OffsetDateTime timeOf(DbRec event, OffsetDateTime floor) {
        OffsetDateTime dt = event.getDateTimeTZ("dt");
        return floor != null && dt.isBefore(floor) ? floor : dt;
    }

}
