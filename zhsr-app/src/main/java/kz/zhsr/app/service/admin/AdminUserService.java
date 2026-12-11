package kz.zhsr.app.service.admin;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.constants.CategoryKind;
import kz.zhsr.app.dto.admin.AdminUserDraft;
import kz.zhsr.app.dto.admin.AdminUserRow;
import kz.zhsr.app.service.ApiException;
import kz.zhsr.app.service.DbErrors;
import kz.zhsr.app.service.PasswordPolicy;
import kz.zhsr.app.service.UsrCategories;
import kz.zhsr.core.constants.RoleType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Редактор сотрудников в администрировании: сотрудник, его роли, принадлежность и категория проводника. Только для роли ADMIN.
 * <p>
 * Сотрудник не удаляется, а отключается (usr.disabled). Принадлежность и категория - периоды (usr_relation, usr_category): другое
 * значение закрывает текущий (незакрытый) период и открывает новый с текущего момента. Пароль, заданный администратором,
 * сотрудник меняет при входе (usr.change_password).
 */
@Service
public class AdminUserService {

    private static final Pattern PHONE = Pattern.compile("^\\+7[0-9]{10}$");

    private final Db db;
    private final AdminService adminService;
    private final CurrentUserService currentUserService;
    private final PasswordEncoder passwordEncoder;

    public AdminUserService(Db db, AdminService adminService, CurrentUserService currentUserService,
                            PasswordEncoder passwordEncoder) {
        this.db = db;
        this.adminService = adminService;
        this.currentUserService = currentUserService;
        this.passwordEncoder = passwordEncoder;
    }

    public AdminUserRow get(long id) throws Exception {
        adminService.requireAdmin();
        return row(id);
    }

    @Transactional
    public AdminUserRow create(AdminUserDraft draft) throws Exception {
        adminService.requireAdmin();
        Map<String, Object> values = usrValues(draft);
        // логин и пароль задаются вместе: без логина войти в Систему нельзя
        if (values.get("login") != null) {
            values.put("password_hash", passwordEncoder.encode(password(draft.password(), true)));
            values.put("change_password", true);
        }
        long id;
        try {
            id = db.insertRec("usr", values);
            setRoles(id, draft.roles());
            setRelation(id, draft.depot(), draft.branch(), draft.section(), draft.station(), draft.yard());
            setCategory(id, CategoryKind.CONDUCTOR, draft.conductorCategory());
            setCategory(id, CategoryKind.LNP, draft.lnpCategory());
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        return row(id);
    }

    @Transactional
    public AdminUserRow update(long id, AdminUserDraft draft) throws Exception {
        adminService.requireAdmin();
        row(id);
        if (id == currentUserService.get().id() && (draft.disabled() || !draft.roles().contains(RoleType.ADMIN))) {
            throw ApiException.badRequest("Нельзя отключить себя или снять с себя роль «Администратор компании»");
        }
        Map<String, Object> values = usrValues(draft);
        values.put("id", id);
        if (values.get("login") == null) {
            // логина нет - пароля тоже: сотрудник больше не входит в Систему
            values.put("password_hash", null);
        } else {
            boolean hasPassword = db.loadRec("usr", id).getString("password_hash") != null;
            String password = password(draft.password(), !hasPassword);
            if (password != null) {
                values.put("password_hash", passwordEncoder.encode(password));
                values.put("change_password", true);
            }
        }
        try {
            db.updateRec("usr", values);
            setRoles(id, draft.roles());
            setRelation(id, draft.depot(), draft.branch(), draft.section(), draft.station(), draft.yard());
            setCategory(id, CategoryKind.CONDUCTOR, draft.conductorCategory());
            setCategory(id, CategoryKind.LNP, draft.lnpCategory());
        } catch (Exception e) {
            throw DbErrors.translate(e);
        }
        currentUserService.evict(id);
        return row(id);
    }

    // --- внутреннее

    private AdminUserRow row(long id) throws Exception {
        AdminUserRow row = db.loadSqlRec(AdminUserSql.row(), Map.of("id", id), AdminUserRow.class);
        if (row == null) {
            throw ApiException.notFound("Сотрудник не найден");
        }
        return withRoles(List.of(row)).get(0);
    }

    private List<AdminUserRow> withRoles(List<AdminUserRow> rows) throws Exception {
        if (rows.isEmpty()) {
            return rows;
        }
        List<Long> ids = rows.stream().map(AdminUserRow::getId).toList();
        Map<Long, List<Long>> roles = new HashMap<>();
        for (DbRec r : db.loadList("usr_role", Map.of("usr", ids))) {
            roles.computeIfAbsent(r.getLong("usr"), k -> new ArrayList<>()).add(r.getLong("role_type"));
        }
        Map<Integer, Map<Long, Long>> categories = UsrCategories.current(db, ids);
        Map<Long, Long> conductor = categories.getOrDefault(CategoryKind.CONDUCTOR, Map.of());
        Map<Long, Long> lnp = categories.getOrDefault(CategoryKind.LNP, Map.of());
        for (AdminUserRow row : rows) {
            List<Long> userRoles = roles.getOrDefault(row.getId(), new ArrayList<>());
            row.setRoles(userRoles);
            row.setConductorCategory(conductor.get(row.getId()));
            row.setLnpCategory(lnp.get(row.getId()));
        }
        return rows;
    }

    /**
     * Поля usr из формы: логин (необязателен: без него сотрудник не входит в Систему), ФИО, телефон, организация
     * (обязательна), отключён. Неверный логин, ФИО, телефон или неизвестная организация - ошибка 400.
     */
    private Map<String, Object> usrValues(AdminUserDraft draft) throws Exception {
        if (draft.organization() == null || db.loadRec("organization", draft.organization()) == null) {
            throw ApiException.badRequest("Укажите организацию");
        }
        String login = draft.login() == null ? "" : draft.login().trim();
        String fullName = draft.fullName() == null ? "" : draft.fullName().trim().replaceAll("\\s+", " ");
        String phone = draft.phone() == null || draft.phone().isBlank() ? null : draft.phone().trim();
        if (login.length() > 50) {
            throw ApiException.badRequest("Логин - не больше 50 символов");
        }
        if (fullName.isEmpty() || fullName.length() > 200) {
            throw ApiException.badRequest("ФИО - от 1 до 200 символов");
        }
        if (phone != null && !PHONE.matcher(phone).matches()) {
            throw ApiException.badRequest("Телефон - в виде +7XXXXXXXXXX");
        }
        Map<String, Object> values = new HashMap<>();
        values.put("login", login.isEmpty() ? null : login);
        values.put("organization", draft.organization());
        values.put("full_name", fullName);
        values.put("phone", phone);
        values.put("disabled", draft.disabled());
        return values;
    }

    /**
     * @return пароль из формы, проверенный {@link PasswordPolicy#check}; null - пароль не задан и не обязателен
     */
    private static String password(String password, boolean required) {
        if (!required && (password == null || password.isEmpty())) {
            return null;
        }
        PasswordPolicy.check(password);
        return password;
    }

    /**
     * Роли сотрудника - ровно roles: лишние удаляются, недостающие добавляются.
     */
    public void setRoles(long usr, List<Long> roles) throws Exception {
        Set<Long> wanted = new LinkedHashSet<>(roles);
        for (DbRec r : db.loadList("usr_role", Map.of("usr", usr))) {
            if (!wanted.remove(r.getLong("role_type"))) {
                db.deleteRec("usr_role", r.getLong("id"));
            }
        }
        for (Long role : wanted) {
            db.insertRec("usr_role", Map.of("usr", usr, "role_type", role));
        }
    }

    /**
     * Принадлежность сотрудника (usr_relation) с текущего момента: ровно одно из депо, филиала, участка, станции и
     * парка отстоя; прежняя запись с другим значением закрывается; всё пусто - принадлежности больше нет.
     */
    public void setRelation(long usr, Long depot, Long branch, Long section, Long station, Long yard)
            throws Exception {
        Map<String, Long> values = new LinkedHashMap<>();
        values.put("depot", depot);
        values.put("branch", branch);
        values.put("section", section);
        values.put("station", station);
        values.put("yard", yard);
        if (values.values().stream().filter(Objects::nonNull).count() > 1) {
            throw ApiException.badRequest("Принадлежность - одно из: филиал, участок, станция, депо, парк отстоя");
        }
        Map<String, Object> open = new HashMap<>();
        open.put("usr", usr);
        open.put("dend", null);
        DbRec current = db.loadRec("usr_relation", open);
        if (current != null && values.entrySet().stream()
                .allMatch(e -> Objects.equals(current.getLong(e.getKey()), e.getValue()))) {
            return;
        }
        OffsetDateTime now = OffsetDateTime.now();
        if (current != null) {
            db.updateRec("usr_relation", Map.of("id", current.getLong("id"), "dend", now));
        }
        if (values.values().stream().anyMatch(Objects::nonNull)) {
            Map<String, Object> rec = new HashMap<>(values);
            rec.put("usr", usr);
            rec.put("dbeg", now);
            db.insertRec("usr_relation", rec);
        }
    }

    /**
     * Категория сотрудника слоя type (usr_category) со значением value с текущего момента: прежний период с другой
     * категорией закрывается; value = null - категории слоя больше нет. Категория должна быть слоя type.
     */
    private void setCategory(long usr, int type, Long value) throws Exception {
        if (value != null) {
            DbRec category = db.loadRec("category_type", value);
            if (category == null || category.getInt("kind") != type) {
                throw ApiException.badRequest("Категория не найдена");
            }
        }
        String table = "usr_category";
        String column = "category_type";
        DbRec current = UsrCategories.currentRec(db, usr, type);
        Long currentValue = current == null ? null : current.getLong(column);
        if (Objects.equals(currentValue, value)) {
            return;
        }
        OffsetDateTime now = OffsetDateTime.now();
        if (current != null) {
            db.updateRec(table, Map.of("id", current.getLong("id"), "dend", now));
        }
        if (value != null) {
            db.insertRec(table, Map.of("usr", usr, column, value, "dbeg", now));
        }
    }

}
