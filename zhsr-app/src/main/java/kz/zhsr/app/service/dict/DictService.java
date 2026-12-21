package kz.zhsr.app.service.dict;

import kz.kis.kiscore.model.*;
import kz.kis.kiscore.utils.UtCnv;
import kz.kis.kiscore.utils.UtDb;
import kz.kis.kisdbtools.repository.*;
import kz.zhsr.app.auth.*;
import kz.zhsr.app.dto.dict.DictData;
import kz.zhsr.app.dto.dict.DictValue;
import kz.zhsr.app.service.*;
import org.springframework.messaging.simp.*;
import org.springframework.stereotype.*;
import org.springframework.transaction.support.*;

import java.util.*;
import java.util.function.*;

/**
 * Справочники для DictManager фронта (shared/dict/DictManager.ts): только пополняемые справочники - их ведёт администрирование.
 * <p>
 * Системные справочники фронт не загружает: их записи и константы зашиты в код (zhsr-database/gen-constants.py).
 * <p>
 * Версия справочника - dict_version.version; справочник, который ни разу не менялся, - версия "0". После изменения
 * справочника ({@link #changed}) версия растёт, а после фиксации транзакции фронту уходит команда refreshDict в канал
 * WebSocket dict-manager.
 */
@Service
public class DictService {

    /**
     * Канал команд DictManager: destination /topic/dict-manager.
     */
    public static final String CHANNEL = "/topic/dict-manager";

    /**
     * Справочник: запрос и запись для фронта из строки запроса.
     */
    private record Def(String table, Function<DbRec, Map<String, Object>> record) {
    }

    private static final Map<String, Def> BASE_DICTS = Map.of(
            // shortText - кратко, рядом с номером вагона: «54956 куп.»
            "WagonType", new Def("wagon_type", r -> {
                Map<String, Object> res = rec(r, "text", r.getString("text"));
                res.put("shortText", r.getString("short_text"));
                return res;
            }),
            "WagonModel", new Def("model_type", r -> rec(r, "text", r.getString("text"))),
            "Depot", new Def("depot", r -> {
                Map<String, Object> res = rec(r, "text", multiText(r.getString("name"), null, null));
                res.put("section", r.getLong("section"));
                return res;
            }),
            "Organization", new Def("organization", r -> rec(r, "text", r.getString("name"))),
            // organization - организация филиала
            "Branch", new Def("branch", r -> {
                Map<String, Object> res = rec(r, "text", r.getString("name"));
                res.put("organization", r.getLong("organization"));
                return res;
            }),
            // hub - узловая станция: станция в составе участка (RouteNetwork.hubs), его добавляет records
            "Station", new Def("station", r -> {
                Map<String, Object> res = rec(r, "text", r.getString("name"));
                res.put("section", r.getLong("section"));
                return res;
            }),
            // branch - филиал участка
            "Section", new Def("section", r -> {
                Map<String, Object> res = rec(r, "text", r.getString("name"));
                res.put("branch", r.getLong("branch"));
                return res;
            }),
            "Yard", new Def("yard", r -> {
                Map<String, Object> res = rec(r, "text", r.getString("name"));
                res.put("section", r.getLong("section"));
                return res;
            }),
            "FaultGroup", new Def("fault_group_type", r -> {
                Map<String, Object> res = rec(r, "text", multiText(r.getString("name"), null, null));
                res.put("sortOrder", r.getInt("sort_order"));
                return res;
            }),
            "FaultType", new Def("fault_type", r -> {
                Map<String, Object> res = rec(r, "text", multiText(r.getString("name"), null, null));
                res.put("faultGroupType", r.getLong("fault_group_type"));
                res.put("severityType", r.getLong("severity_type"));
                res.put("service", r.getLong("service"));
                res.put("disabled", r.getBoolean("disabled"));
                return res;
            })
    );

    // kind - слой категорий (CategoryKind), code - пометки (CategoryCode), sortOrder - порядок показа, disabled - отключена
    private static final Map<String, Def> DICTS = withCategory();

    private static Map<String, Def> withCategory() {
        Map<String, Def> res = new HashMap<>(BASE_DICTS);
        res.put("Category", new Def("category_type", r -> {
            Map<String, Object> rec = rec(r, "text", r.getString("text"));
            rec.put("kind", r.getInt("kind"));
            rec.put("sortOrder", r.getInt("sort_order"));
            rec.put("disabled", r.getBoolean("disabled"));
            return rec;
        }));
        return Map.copyOf(res);
    }

    private final Db db;
    private final CurrentUserService currentUserService;
    private final SimpMessagingTemplate messaging;
    private final RouteNetwork network;

    public DictService(Db db, CurrentUserService currentUserService, SimpMessagingTemplate messaging,
                       RouteNetwork network) {
        this.db = db;
        this.currentUserService = currentUserService;
        this.messaging = messaging;
        this.network = network;
    }

    /**
     * Справочник целиком (GET /dict/{name}).
     */
    public DictData dict(String name) throws Exception {
        currentUserService.get();
        Def def = def(name);
        List<Map<String, Object>> records = records(name, def, db.loadList(def.table(), null));
        return new DictData(version(name), records);
    }

    /**
     * Одна запись справочника (GET /dict/{name}/{id}); записи нет - record = null.
     */
    public DictValue value(String name, long id) throws Exception {
        currentUserService.get();
        Def def = def(name);
        DbRec rec = db.loadRec(def.table(), id);
        return new DictValue(version(name), rec == null ? null : records(name, def, List.of(rec)).get(0));
    }

    /**
     * Версии всех справочников: уходят фронту вместе с текущим пользователем. Справочник, который ни разу не менялся, -
     * версия "0".
     */
    public Map<String, String> versions() throws Exception {
        Map<String, String> res = new LinkedHashMap<>();
        for (String name : DICTS.keySet()) {
            res.put(name, "0");
        }
        for (DbRec rec : db.loadList("dict_version", null)) {
            res.computeIfPresent(rec.getString("name"), (name, version) -> String.valueOf(rec.getLong("version")));
        }
        return res;
    }

    /**
     * Справочник изменился: новая версия, а после фиксации транзакции - команда refreshDict фронту. Вызывается в
     * транзакции изменения.
     *
     * @param name имя справочника фронта
     */
    public void changed(String name) throws Exception {
        db.execSql(DictSql.bumpVersion(), Map.of("name", name));
        Map<String, Object> command = Map.of("cmd", "refreshDict", "dict", name);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    messaging.convertAndSend(CHANNEL, command);
                }
            });
        } else {
            messaging.convertAndSend(CHANNEL, command);
        }
    }

    // --- внутреннее

    private static Def def(String name) {
        Def def = DICTS.get(name);
        if (def == null) {
            throw ApiException.notFound("Справочника {name} нет", "name", name);
        }
        return def;
    }

    /**
     * Записи справочника для фронта. У станции - признак hub: узловая ({@link RouteNetwork#hubs}).
     */
    private List<Map<String, Object>> records(String name, Def def, List<DbRec> rows) throws Exception {
        Set<Long> hubs = name.equals("Station") ? network.hubs() : Set.of();
        // неисправность в избранном: порядок показа среди частых (fault_type_favorite.sort_order)
        Map<Long, Object> favorites = name.equals("FaultType")
                ? UtDb.flatLong(db.loadList("fault_type_favorite", null), "fault_type", "sort_order")
                : Map.of();
        List<Map<String, Object>> res = new ArrayList<>(rows.size());
        for (DbRec row : rows) {
            Map<String, Object> rec = def.record().apply(row);
            if (name.equals("Station")) {
                rec.put("hub", hubs.contains(row.getLong("id")));
            }
            if (name.equals("FaultType")) {
                rec.put("favoriteOrder", favorites.get(row.getLong("id")));
            }
            res.add(rec);
        }
        return res;
    }

    private String version(String name) throws Exception {
        DbRec rec = db.loadRec("dict_version", Map.of("name", name));
        return rec == null ? "0" : String.valueOf(rec.getLong("version"));
    }

    /**
     * Запись: id, code и text.
     */
    private static Map<String, Object> rec(DbRec r, String textField, Object text) {
        Map<String, Object> res = new HashMap<>();
        res.put("id", r.getLong("id"));
        res.put("code", UtCnv.toString(r.get("code")));
        res.put(textField, text);
        return res;
    }

    /**
     * Текст на языках: { ru, kk, en }; языки без перевода не пишутся.
     */
    private static Map<String, String> multiText(String ru, String kk, String en) {
        Map<String, String> res = new LinkedHashMap<>();
        res.put("ru", ru);
        if (kk != null && !kk.isBlank()) {
            res.put("kk", kk);
        }
        if (en != null && !en.isBlank()) {
            res.put("en", en);
        }
        return res;
    }

}
