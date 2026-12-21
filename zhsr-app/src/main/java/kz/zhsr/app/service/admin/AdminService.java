package kz.zhsr.app.service.admin;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kiscore.utils.UtDb;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.constants.SystemDicts;
import kz.zhsr.app.dto.admin.AdminColumn;
import kz.zhsr.app.dto.admin.AdminOption;
import kz.zhsr.app.dto.admin.AdminPage;
import kz.zhsr.app.dto.admin.AdminQuery;
import kz.zhsr.app.dto.admin.AdminTable;
import kz.zhsr.app.dto.route.MapPoint;
import kz.zhsr.app.service.ApiException;
import kz.zhsr.app.service.Msg;
import kz.zhsr.app.service.DbErrors;
import kz.zhsr.app.service.SqlQuery;
import kz.zhsr.app.service.OurOrganization;
import kz.zhsr.app.service.dict.DictService;
import kz.zhsr.core.constants.RoleType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Общий редактор администрирования: список со страницами и поиском, чтение, создание, изменение и удаление записей
 * таблиц из {@link AdminTables}. Читают все сотрудники, меняет только роль ADMIN.
 * <p>
 * Запись, на которую ссылаются другие данные, не удаляется (409); её можно отключить, если у таблицы есть поле disabled.
 * После любого изменения таблицы, которая является
 * справочником фронта, растёт её версия, а фронт получает команду перезагрузить справочник ({@link DictService#changed}).
 */
@Service
public class AdminService {

    private final Db db;
    private final CurrentUserService currentUserService;
    private final DictService dictService;
    private final OurOrganization ourOrganization;

    public AdminService(Db db, CurrentUserService currentUserService, DictService dictService,
                        OurOrganization ourOrganization) {
        this.db = db;
        this.currentUserService = currentUserService;
        this.dictService = dictService;
        this.ourOrganization = ourOrganization;
    }

    /**
     * Таблицы общего редактора с полями.
     */
    public List<AdminTable> tables() {
        requireReader();
        return AdminTables.all();
    }

    public AdminPage<Map<String, Object>> page(String tableName, AdminQuery query) throws Exception {
        requireReader();
        AdminTable table = table(tableName);
        int size = query.sizeOrDefault();
        if (size > AdminQuery.MAX_SIZE) {
            throw ApiException.badRequest("На странице - не больше {n} строк", "n", AdminQuery.MAX_SIZE);
        }
        String orderBy = sortColumn(table, query.sort());

        SqlQuery count = AdminSql.count(table, query.search());
        long total = db.loadSqlRec(count.sql(), count.params()).getLong("total");
        SqlQuery page = AdminSql.page(table, query.search(), orderBy, query.desc(), size, query.pageOrZero() * size);
        return new AdminPage<>(total, withRefTexts(table, db.loadSql(page.sql(), page.params())));
    }

    /**
     * Все строки, найденные поиском, - тем же, что у страницы ({@link #page}), в порядке страницы по умолчанию.
     */
    public List<Map<String, Object>> all(String tableName, String search) throws Exception {
        requireReader();
        AdminTable table = table(tableName);
        SqlQuery query = AdminSql.all(table, search, sortColumn(table, null));
        return withRefTexts(table, db.loadSql(query.sql(), query.params()));
    }

    public Map<String, Object> get(String tableName, long id) throws Exception {
        requireReader();
        return row(table(tableName), id);
    }

    @Transactional
    public Map<String, Object> create(String tableName, Map<String, Object> body) throws Exception {
        requireAdmin();
        AdminTable table = table(tableName);
        requireNotDbInfo(table);
        Map<String, Object> values = values(table, body);
        normalize(table, values);
        // порядок показа в форме не вводится: новая запись - последней
        if (hasSortOrder(table) && values.get(AdminTables.SORT_ORDER) == null) {
            values.put(AdminTables.SORT_ORDER, nextSortOrder(table.name()));
        }
        Boolean favorite = favorite(table, values);
        Optional<MapPoint> point = stationPoint(table, values);
        long id;
        try {
            id = db.insertRec(table.name(), values);
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        setFavorite(id, favorite);
        setStationPoint(table, id, point.orElse(null));
        changed(table);
        return row(table, id);
    }

    @Transactional
    public Map<String, Object> update(String tableName, long id, Map<String, Object> body) throws Exception {
        requireAdmin();
        AdminTable table = table(tableName);
        row(table, id);
        Map<String, Object> values = values(table, body);
        normalize(table, values);
        // порядок показа в форме не вводится, его меняют кнопки перестановки: не пришёл - прежний
        if (values.get(AdminTables.SORT_ORDER) == null) {
            values.remove(AdminTables.SORT_ORDER);
        }
        Boolean favorite = favorite(table, values);
        Optional<MapPoint> point = stationPoint(table, values);
        values.put("id", id);
        try {
            db.updateRec(table.name(), values);
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        setFavorite(id, favorite);
        setStationPoint(table, id, point.orElse(null));
        if (table.name().equals("db_info")) {
            ourOrganization.reload();
        }
        changed(table);
        return row(table, id);
    }

    /**
     * @throws ApiException 409 - запись используется
     */
    @Transactional
    public void delete(String tableName, long id) throws Exception {
        requireAdmin();
        AdminTable table = table(tableName);
        requireNotDbInfo(table);
        row(table, id);
        try {
            db.deleteRec(table.name(), id);
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        changed(table);
    }

    /** Строка db_info одна: её меняют, но не добавляют и не удаляют. */
    private static void requireNotDbInfo(AdminTable table) {
        if (table.name().equals("db_info")) {
            throw ApiException.conflict("Наша организация одна: её меняют, а не добавляют и не удаляют");
        }
    }

    /**
     * Варианты для поля-ссылки: записи таблицы, на которую ссылается поле таблицы общего редактора.
     */
    public List<AdminOption> options(String refTable) throws Exception {
        requireReader();
        String textColumn = AdminTables.textColumn(refTable);
        if (textColumn == null) {
            throw ApiException.notFound("Нет вариантов для таблицы {table}", "table", refTable);
        }
        AdminTable table = AdminTables.find(refTable);
        boolean hasDisabled = table != null
                && table.columns().stream().anyMatch(c -> AdminTables.DISABLED.equals(c.name()));
        Map<String, Object> params = new HashMap<>();
        if (hasDisabled) {
            params.put(AdminTables.DISABLED, false);
        }
        return db.loadList(refTable, params).stream()
                .map(r -> new AdminOption(r.getLong("id"), r.getString(textColumn)))
                .sorted(Comparator.comparing(AdminOption::getText, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    /**
     * Проверить, что текущий сотрудник - администратор.
     *
     * @throws ApiException 403 - нет роли ADMIN
     */
    public void requireAdmin() {
        if (!currentUserService.get().hasRole(RoleType.ADMIN)) {
            throw ApiException.forbidden("Нужна роль «Администратор компании»");
        }
    }

    /**
     * Проверить, что чтение разрешено: справочники администрирования (таблицы {@link AdminTables}, шаблоны ответов,
     * чек-листы, описи) читает любой вошедший сотрудник. Сотрудников это не касается: их читает только ADMIN.
     */
    public void requireReader() {
        currentUserService.get();
    }

    // --- внутреннее

    private static AdminTable table(String name) {
        AdminTable table = AdminTables.find(name);
        if (table == null) {
            throw ApiException.notFound("Таблица {table} не редактируется в администрировании", "table", name);
        }
        return table;
    }

    private Map<String, Object> row(AdminTable table, long id) throws Exception {
        DbRec rec = db.loadRec(table.name(), id);
        if (rec == null) {
            throw ApiException.notFound("Запись не найдена");
        }
        return withRefTexts(table, List.of(rec)).get(0);
    }

    /**
     * Строки для фронта: поля таблицы и для каждого поля-ссылки {@code <поле>_text} - текст записи, на которую оно
     * ссылается (тексты - одним запросом на таблицу ссылки).
     */
    private List<Map<String, Object>> withRefTexts(AdminTable table, List<DbRec> recs) throws Exception {
        List<Map<String, Object>> rows = recs.stream().map(AdminService::toMap).toList();
        if (AdminTables.isVirtual(table.name(), AdminTables.FAVORITE) && !rows.isEmpty()) {
            Set<Long> favorites = UtDb.uniqueValues(db.loadList("fault_type_favorite",
                    Map.of("fault_type", rows.stream().map(r -> ((Number) r.get("id")).longValue()).toList())),
                    "fault_type");
            for (Map<String, Object> row : rows) {
                row.put(AdminTables.FAVORITE, favorites.contains(((Number) row.get("id")).longValue()));
            }
        }
        if (AdminTables.isVirtual(table.name(), AdminTables.X) && !rows.isEmpty()) {
            Map<Long, DbRec> points = new HashMap<>();
            for (DbRec point : db.loadList("station_point",
                    Map.of("station", rows.stream().map(r -> ((Number) r.get("id")).longValue()).toList()))) {
                points.put(point.getLong("station"), point);
            }
            for (Map<String, Object> row : rows) {
                DbRec point = points.get(((Number) row.get("id")).longValue());
                row.put(AdminTables.X, point == null ? null : point.get(AdminTables.X));
                row.put(AdminTables.Y, point == null ? null : point.get(AdminTables.Y));
            }
        }
        for (AdminColumn c : table.columns()) {
            if (!AdminTables.REF.equals(c.type())) {
                continue;
            }
            Set<Long> ids = new HashSet<>();
            for (Map<String, Object> row : rows) {
                if (row.get(c.name()) instanceof Number n) {
                    ids.add(n.longValue());
                }
            }
            Map<Long, Object> texts = ids.isEmpty() ? Map.of()
                    : UtDb.flatLong(db.loadList(c.ref(), Map.of("id", ids)), "id", AdminTables.textColumn(c.ref()));
            for (Map<String, Object> row : rows) {
                Object value = row.get(c.name());
                row.put(c.name() + "_text", value instanceof Number n ? texts.get(n.longValue()) : null);
            }
        }
        return rows;
    }

    /**
     * Убрать из значений поле «в избранном» неисправности: его нет в таблице fault_type.
     *
     * @return значение поля; null - у таблицы такого поля нет
     */
    private static Boolean favorite(AdminTable table, Map<String, Object> values) {
        if (!AdminTables.isVirtual(table.name(), AdminTables.FAVORITE)) {
            return null;
        }
        return Boolean.TRUE.equals(values.remove(AdminTables.FAVORITE));
    }

    /**
     * Неисправность в избранном: новая запись fault_type_favorite - последней по порядку показа; снята - запись
     * удаляется.
     *
     * @param favorite null - поля нет, ничего не делать
     */
    private void setFavorite(long faultType, Boolean favorite) throws Exception {
        if (favorite == null) {
            return;
        }
        boolean exists = db.loadRec("fault_type_favorite", Map.of("fault_type", faultType)) != null;
        if (favorite && !exists) {
            db.insertRec("fault_type_favorite",
                    Map.of("fault_type", faultType, AdminTables.SORT_ORDER, nextSortOrder("fault_type_favorite")));
        } else if (!favorite && exists) {
            db.deleteRec("fault_type_favorite", Map.of("fault_type", faultType));
        }
    }

    /**
     * Убрать из значений координаты станции: их нет в таблице station.
     *
     * @return координаты; пусто - не заданы или у таблицы таких полей нет
     */
    private static Optional<MapPoint> stationPoint(AdminTable table, Map<String, Object> values) {
        if (!AdminTables.isVirtual(table.name(), AdminTables.X)) {
            return Optional.empty();
        }
        BigDecimal x = (BigDecimal) values.remove(AdminTables.X);
        BigDecimal y = (BigDecimal) values.remove(AdminTables.Y);
        if (x == null && y == null) {
            return Optional.empty();
        }
        if (x == null || y == null) {
            throw ApiException.badRequest("Заполните и долготу, и широту");
        }
        if (x.abs().compareTo(BigDecimal.valueOf(180)) > 0) {
            throw ApiException.badRequest("Долгота - от -180 до 180");
        }
        if (y.abs().compareTo(BigDecimal.valueOf(90)) > 0) {
            throw ApiException.badRequest("Широта - от -90 до 90");
        }
        return Optional.of(new MapPoint(x.doubleValue(), y.doubleValue()));
    }

    /**
     * Точка станции на карте (station_point): записать или удалить.
     *
     * @param point null - точки у станции нет
     */
    private void setStationPoint(AdminTable table, long station, MapPoint point) throws Exception {
        if (!AdminTables.isVirtual(table.name(), AdminTables.X)) {
            return;
        }
        DbRec rec = db.loadRec("station_point", Map.of("station", station));
        if (point == null) {
            if (rec != null) {
                db.deleteRec("station_point", rec.getLong("id"));
            }
            return;
        }
        Map<String, Object> values = new HashMap<>(Map.of("station", station,
                AdminTables.X, BigDecimal.valueOf(point.getX()), AdminTables.Y, BigDecimal.valueOf(point.getY())));
        if (rec == null) {
            db.insertRec("station_point", values);
        } else {
            values.put("id", rec.getLong("id"));
            db.updateRec("station_point", values);
        }
    }

    /** Порядок показа новой записи - последней: на 10 больше наибольшего в таблице. */
    private int nextSortOrder(String tableName) throws Exception {
        int last = db.loadList(tableName, Map.of()).stream()
                     .mapToInt(r -> r.getInt(AdminTables.SORT_ORDER)).max().orElse(0);
        return last + 10;
    }

    private static boolean hasSortOrder(AdminTable table) {
        return table.columns().stream().anyMatch(c -> c.name().equals(AdminTables.SORT_ORDER));
    }

    private void changed(AdminTable table) throws Exception {
        String dict = AdminTables.dictName(table.name());
        if (dict != null) {
            dictService.changed(dict);
        }
    }

    /**
     * Правила таблицы, которых нет в описании полей. Перегон хранится один раз на пару станций, станция с меньшим id -
     * from_station (ck_stage_station_order): станции из формы, выбранные в любом порядке, ставятся по возрастанию id.
     */
    private static void normalize(AdminTable table, Map<String, Object> values) {
        if (table.name().equals("stage")) {
            long a = (Long) values.get("from_station");
            long b = (Long) values.get("to_station");
            if (a == b) {
                throw ApiException.badRequest("Станции перегона должны быть разными");
            }
            values.put("from_station", Math.min(a, b));
            values.put("to_station", Math.max(a, b));
        }
    }

    private static String sortColumn(AdminTable table, String sort) {
        if (sort == null || sort.isBlank()) {
            // по умолчанию - порядок показа, если он есть у таблицы
            if (hasSortOrder(table)) {
                return AdminTables.SORT_ORDER;
            }
            // иначе - название; его нет (перегоны) - первое поле
            AdminColumn first = table.columns().stream()
                    .filter(c -> c.name().equals("name") || c.name().equals("text"))
                    .findFirst().orElse(table.columns().get(0));
            return AdminTables.REF.equals(first.type()) ? AdminSql.refSort(table, first) : first.name();
        }
        for (AdminColumn c : table.columns()) {
            if (c.name().equals(sort) && c.listed()) {
                // поле-ссылка - по тексту записи, на которую оно ссылается, а не по её id
                return AdminTables.REF.equals(c.type()) ? AdminSql.refSort(table, c) : c.name();
            }
        }
        throw ApiException.badRequest("Сортировка по полю '{field}' не поддерживается", "field", sort);
    }

    /**
     * Значения полей записи из тела запроса: все поля таблицы, приведённые к типу колонки. Поле, которого нет в теле, -
     * пусто. Обязательное пустое поле или длинная строка - ошибка 400; порядок показа может быть пустым - его ставит
     * сервер (create, update).
     */
    static Map<String, Object> values(AdminTable table, Map<String, Object> body) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (AdminColumn c : table.columns()) {
            Object value = convert(c, body == null ? null : body.get(c.name()));
            if (value == null && c.required() && !c.name().equals(AdminTables.SORT_ORDER)) {
                throw ApiException.badRequest("Заполните поле «{field}»", "field", Msg.of(c.title()));
            }
            values.put(c.name(), value);
        }
        return values;
    }

    private static Object convert(AdminColumn c, Object raw) {
        if (raw == null || (raw instanceof String s && s.isBlank())) {
            return null;
        }
        try {
            return switch (c.type()) {
                case AdminTables.TEXT -> {
                    String s = raw.toString().trim();
                    if (c.maxLength() != null && s.length() > c.maxLength()) {
                        throw ApiException.badRequest("Поле «{field}» - не длиннее {n} символов",
                                "field", Msg.of(c.title()), "n", c.maxLength());
                    }
                    yield s;
                }
                case AdminTables.INT -> {
                    int n = raw instanceof Number num ? num.intValue() : Integer.parseInt(raw.toString().trim());
                    if (c.allowed() != null && !c.allowed().contains(n)) {
                        throw ApiException.badRequest("Неверное значение поля «{field}»", "field", Msg.of(c.title()));
                    }
                    yield n;
                }
                case AdminTables.REF -> raw instanceof Number n ? n.longValue() : Long.parseLong(raw.toString().trim());
                case AdminTables.DECIMAL -> new BigDecimal(raw.toString().trim());
                case AdminTables.BOOL -> raw instanceof Boolean b ? b : Boolean.parseBoolean(raw.toString().trim());
                case AdminTables.DATE -> LocalDate.parse(raw.toString().trim());
                default -> throw new IllegalStateException("Неизвестный вид поля " + c.type());
            };
        } catch (NumberFormatException | DateTimeParseException e) {
            throw ApiException.badRequest("Неверное значение поля «{field}»", "field", Msg.of(c.title()));
        }
    }

    private static Map<String, Object> toMap(DbRec rec) {
        return new HashMap<>(rec);
    }

    static {
        // общий редактор не должен открывать системные справочники
        for (Class<?> cls : SystemDicts.CLASSES) {
            try {
                if (AdminTables.find(SystemDicts.table(cls)) != null) {
                    throw new IllegalStateException("Системный справочник в общем редакторе: " + SystemDicts.table(cls));
                }
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
    }

}
