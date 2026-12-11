package kz.zhsr.app.service.admin;

import kz.zhsr.app.constants.CategoryKind;
import kz.zhsr.app.dto.admin.AdminColumn;
import kz.zhsr.app.dto.admin.AdminTable;
import kz.zhsr.core.constants.RoleType;
import kz.zhsr.core.constants.ServiceType;
import kz.zhsr.core.constants.Severity;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Перечень таблиц общего редактора администрирования и их поля. Другие таблицы через него не редактируются:
 * системные справочники (kz.zhsr.app.constants) меняются только вместе с кодом, у сотрудников, вагонов и маршрутов -
 * свои редакторы.
 * <p>
 * Имена таблиц и колонок отсюда попадают в SQL как есть: значения - только константы этого класса.
 */
public final class AdminTables {

    public static final String TEXT = "TEXT";
    public static final String INT = "INT";
    public static final String DECIMAL = "DECIMAL";
    public static final String BOOL = "BOOL";
    public static final String DATE = "DATE";
    public static final String REF = "REF";

    /**
     * Поле записи «отключена» у таблиц, записи которых не удаляются.
     */
    public static final String DISABLED = "disabled";

    /**
     * Порядок показа: таблица с этим полем по умолчанию сортируется по нему, строки переставляются кнопками
     * ({@link SortOrderService}).
     */
    public static final String SORT_ORDER = "sort_order";

    /**
     * «В избранном» у неисправности: поле формы, а не колонка fault_type, - запись в fault_type_favorite.
     */
    public static final String FAVORITE = "favorite";

    /**
     * Координаты станции: поля формы, а не колонки station, - запись в station_point.
     */
    public static final String X = "x";
    public static final String Y = "y";

    private static final Map<String, AdminTable> TABLES = new LinkedHashMap<>();

    /**
     * Текстовое поле записи таблицы, на которую ссылаются: им ссылка показывается в строке и в вариантах выбора.
     */
    private static final Map<String, String> TEXT_COLUMN = Map.ofEntries(
            Map.entry(RoleType.TABLE, "text"),
            Map.entry("category_type", "text"),
            Map.entry("station", "name"),
            Map.entry("section", "name"),
            Map.entry("depot", "name"),
            Map.entry("organization", "name"),
            Map.entry("branch", "name"),
            Map.entry("fault_group_type", "name"),
            Map.entry("fault_type", "name"),
            Map.entry("wagon_type", "text"),
            Map.entry("model_type", "text"),
            Map.entry(Severity.TABLE, "text"),
            Map.entry(ServiceType.TABLE, "text")
    );

    /**
     * Справочник фронта (DictManager) по таблице: его версия в dict_version растёт при каждом изменении таблицы.
     */
    private static final Map<String, String> DICT_NAME = Map.ofEntries(
            Map.entry("depot", "Depot"),
            Map.entry("organization", "Organization"),
            Map.entry("branch", "Branch"),
            Map.entry("category_type", "Category"),
            Map.entry("yard", "Yard"),
            Map.entry("station", "Station"),
            Map.entry("section", "Section"),
            Map.entry("wagon_type", "WagonType"),
            Map.entry("model_type", "WagonModel"),
            Map.entry("fault_group_type", "FaultGroup"),
            Map.entry("fault_type", "FaultType"),
            // избранное - часть справочника неисправностей фронта (FaultType.favoriteOrder)
            Map.entry("fault_type_favorite", "FaultType")
    );

    static {
        // наша организация - единственная строка db_info; db_guid в редакторе не виден
        add(new AdminTable("db_info", "Наша организация", List.of(
                ref("organization", "Организация", true, "organization"))));
        add(new AdminTable("organization", "Организации", List.of(
                text("code", "Код", true, 20),
                text("name", "Название", true, 255))));
        add(new AdminTable("branch", "Филиалы", List.of(
                text("code", "Код", true, 20),
                text("name", "Название", true, 255),
                ref("organization", "Организация", true, "organization"))));
        // слои справочника: kind - CategoryKind (1 - проводник, 2 - ЛНП); code - пометки через запятую (CategoryCode)
        add(new AdminTable("category_type", "Категории", List.of(
                choice("kind", "Для кого", true, "CategoryKind", List.of(CategoryKind.CONDUCTOR, CategoryKind.LNP)),
                text("text", "Название", true, 255),
                text("code", "Код", false, 255),
                col(SORT_ORDER, "Порядок показа", INT, true),
                formOnly(DISABLED, "Отключена", BOOL, true))));
        add(new AdminTable("depot", "Депо", List.of(
                text("code", "Код", false, 20),
                text("name", "Название", true, 255),
                ref("section", "Участок", false, "section"),
                // точка на карте: необязательна, а нет - берётся точка участка
                col("x", "Долгота", DECIMAL, false),
                col("y", "Широта", DECIMAL, false))));
        add(new AdminTable("yard", "Парки отстоя", List.of(
                text("code", "Код", true, 20),
                text("name", "Название", true, 255),
                ref("section", "Участок", false, "section"),
                // точка на карте: необязательна, а нет - берётся точка участка
                col("x", "Долгота", DECIMAL, false),
                col("y", "Широта", DECIMAL, false))));
        add(new AdminTable("section", "Участки", List.of(
                text("code", "Код", true, 20),
                text("name", "Название", true, 255),
                ref("branch", "Филиал", false, "branch"),
                // координаты участка на карте: необязательны, оба или ни одного
                col("x", "Долгота", DECIMAL, false),
                col("y", "Широта", DECIMAL, false))));
        add(new AdminTable("station", "Станции", List.of(
                text("code", "Код", true, 20),
                text("name", "Название", true, 255),
                ref("section", "Участок", false, "section"),
                formOnly(X, "Долгота", DECIMAL, false),
                formOnly(Y, "Широта", DECIMAL, false))));
        add(new AdminTable("stage", "Перегоны", List.of(
                // станции перегона - в любом порядке: AdminService ставит станцию с меньшим id в from_station
                ref("from_station", "Станция 1", true, "station"),
                ref("to_station", "Станция 2", true, "station"),
                col("km", "Расстояние, км", INT, true))));
        add(new AdminTable("wagon_type", "Типы вагонов", List.of(
                text("code", "Код", true, 20),
                text("text", "Название", true, 255),
                text("short_text", "Кратко", true, 20))));
        add(new AdminTable("model_type", "Модели вагонов", List.of(
                text("code", "Код", true, 20),
                text("text", "Название", true, 255),
                // базы расчёта норм экипировки
                col("seats", "Мест", INT, false),
                col("compartments", "Купе", INT, false),
                col("windows", "Окон", INT, false))));
        add(new AdminTable("fault_group_type", "Группы неисправностей", List.of(
                text("code", "Код", true, 20),
                text("name", "Название", true, 200),
                col("sort_order", "Порядок показа", INT, true))));
        add(new AdminTable("fault_type", "Неисправности", List.of(
                text("code", "Код", true, 30),
                text("name", "Название", true, 300),
                ref("fault_group_type", "Группа", false, "fault_group_type"),
                ref("severity_type", "Критичность по умолчанию", true, Severity.TABLE),
                ref("service", "Служба-исполнитель", true, ServiceType.TABLE),
                // в избранном - запись в fault_type_favorite (порядок - в таблице «Избранные неисправности»)
                formOnly(FAVORITE, "В избранном", BOOL, true),
                // отключённая запись в таблице показывается зачёркнутой: своей колонки нет, поле - только в форме
                formOnly(DISABLED, "Отключена", BOOL, true))));
        add(new AdminTable("fault_type_favorite", "Избранные неисправности", List.of(
                ref("fault_type", "Неисправность", true, "fault_type"),
                col(SORT_ORDER, "Порядок показа", INT, true))));
    }

    private AdminTables() {
    }

    /**
     * Все таблицы общего редактора по порядку меню.
     */
    public static List<AdminTable> all() {
        return List.copyOf(TABLES.values());
    }

    /**
     * @return таблица; null - таблицы нет в перечне
     */
    public static AdminTable find(String name) {
        return TABLES.get(name);
    }

    /**
     * @return текстовое поле таблицы, на которую можно ссылаться; null - на таблицу ссылаться нельзя
     */
    public static String textColumn(String table) {
        return TEXT_COLUMN.get(table);
    }

    /**
     * @return имя справочника фронта; null - таблица не справочник фронта
     */
    public static String dictName(String table) {
        return DICT_NAME.get(table);
    }

    /**
     * Поле формы, которого нет в таблице: его пишет и читает AdminService отдельно.
     */
    public static boolean isVirtual(String table, String column) {
        return table.equals("fault_type") && column.equals(FAVORITE)
               || table.equals("station") && (column.equals(X) || column.equals(Y));
    }

    private static void add(AdminTable table) {
        for (AdminColumn c : table.columns()) {
            if (REF.equals(c.type()) && textColumn(c.ref()) == null) {
                throw new IllegalStateException(table.name() + "." + c.name() + ": нет текстового поля у " + c.ref());
            }
        }
        TABLES.put(table.name(), table);
    }

    private static AdminColumn text(String name, String title, boolean required, int maxLength) {
        return new AdminColumn(name, title, TEXT, required, maxLength, null, true, null, null);
    }

    private static AdminColumn ref(String name, String title, boolean required, String ref) {
        return new AdminColumn(name, title, REF, required, null, ref, true, null, null);
    }

    private static AdminColumn col(String name, String title, String type, boolean required) {
        return new AdminColumn(name, title, type, required, null, null, true, null, null);
    }

    private static AdminColumn formOnly(String name, String title, String type, boolean required) {
        return new AdminColumn(name, title, type, required, null, null, false, null, null);
    }

    /**
     * Целое поле с фиксированным набором значений: словарь в памяти фронта dict (DictManager), форма предлагает выбор из
     * него, сервер принимает только значения allowed.
     */
    private static AdminColumn choice(String name, String title, boolean required, String dict,
                                      List<Integer> allowed) {
        return new AdminColumn(name, title, INT, required, null, null, true, dict, allowed);
    }

}
