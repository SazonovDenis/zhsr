package kz.zhsr.app.service;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.repository.Db;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Участок (узел): станции, между которыми вагоны и сотрудники передаются без рейса. Станция без участка - узел из
 * одной станции. Между узлами - только рейсом.
 */
@Service
public class SectionService {

    /**
     * Узел станции.
     *
     * @param section  участок; null - станция сама по себе
     * @param stations станции узла, включая саму станцию
     */
    public record Node(Long section, List<Long> stations) {
    }

    private final Db db;

    public SectionService(Db db) {
        this.db = db;
    }

    /** Узел станции: все станции её участка, а без участка - она одна. */
    public Node node(long station) throws Exception {
        DbRec rec = db.loadRec("station", station);
        Long section = rec == null ? null : rec.getLong("section");
        if (section == null) {
            return new Node(null, List.of(station));
        }
        return new Node(section, db.loadList("station", Map.of("section", section)).stream()
                .map(r -> r.getLong("id")).toList());
    }

    /** Узел участка: все станции участка. */
    public Node nodeOfSection(long section) throws Exception {
        return new Node(section, db.loadList("station", Map.of("section", section)).stream()
                .map(r -> r.getLong("id")).toList());
    }

    /** Сотрудники узла участка ({@link SectionSql#nodeStaff}): id по ФИО. */
    public List<Long> staffOfSection(long section) throws Exception {
        Node node = nodeOfSection(section);
        Map<String, Object> params = new HashMap<>();
        params.put("stations", node.stations());
        params.put("section", node.section());
        return db.loadSql(SectionSql.nodeStaff(), params).stream().map(r -> r.getLong("id")).toList();
    }

    /** Участок расположения: станции, депо или парка отстоя table; null - участка нет. */
    public Long sectionOf(String table, long id) throws Exception {
        DbRec rec = db.loadRec(table, id);
        return rec == null ? null : rec.getLong("section");
    }

    /** Сотрудники узла станции ({@link SectionSql#nodeStaff}): id по ФИО; станции нет - никого. */
    public List<Long> staff(Long station) throws Exception {
        if (station == null) {
            return List.of();
        }
        Node node = node(station);
        Map<String, Object> params = new HashMap<>();
        params.put("stations", node.stations());
        params.put("section", node.section());
        return db.loadSql(SectionSql.nodeStaff(), params).stream().map(r -> r.getLong("id")).toList();
    }

    /** Участки станций: станция - участок; станций без участка в карте нет. */
    public Map<Long, Long> sections() throws Exception {
        Map<Long, Long> res = new HashMap<>();
        for (DbRec r : db.loadSql(SectionSql.stationSections(), Map.of())) {
            res.put(r.getLong("id"), r.getLong("section"));
        }
        return res;
    }

    /** Станции в одном узле по карте участков {@link #sections()}: та же станция или тот же участок. */
    public static boolean sameNode(Map<Long, Long> sections, Long a, Long b) {
        if (a == null || b == null) {
            return false;
        }
        return a.equals(b) || (sections.get(a) != null && Objects.equals(sections.get(a), sections.get(b)));
    }

}
