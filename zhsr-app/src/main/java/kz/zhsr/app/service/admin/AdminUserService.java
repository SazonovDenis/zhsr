package kz.zhsr.app.service.admin;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.dto.admin.AdminUserDraft;
import kz.zhsr.app.dto.admin.AdminUserRow;
import kz.zhsr.app.service.ApiException;
import kz.zhsr.app.service.DbErrors;
import kz.zhsr.app.service.PasswordPolicy;
import kz.zhsr.core.constants.RoleType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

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
        values.put("password_hash", passwordEncoder.encode(password(draft.password(), true)));
        values.put("change_password", true);
        long id;
        try {
            id = db.insertRec("usr", values);
            setRoles(id, draft.roles());
            setRelation(id, draft.depot(), draft.section());
            setPeriod(id, "usr_category", "category_type", draft.categoryType());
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
        String password = password(draft.password(), false);
        if (password != null) {
            values.put("password_hash", passwordEncoder.encode(password));
            values.put("change_password", true);
        }
        try {
            db.updateRec("usr", values);
            setRoles(id, draft.roles());
            setRelation(id, draft.depot(), draft.section());
            setPeriod(id, "usr_category", "category_type", draft.categoryType());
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
        for (AdminUserRow row : rows) {
            List<Long> userRoles = roles.getOrDefault(row.getId(), new ArrayList<>());
            row.setRoles(userRoles);
        }
        return rows;
    }

    /**
     * Поля usr из формы: логин, ФИО, телефон, отключён. Пустой логин или ФИО, неверный телефон - ошибка 400.
     */
    private static Map<String, Object> usrValues(AdminUserDraft draft) {
        String login = draft.login() == null ? "" : draft.login().trim();
        String fullName = draft.fullName() == null ? "" : draft.fullName().trim().replaceAll("\\s+", " ");
        String phone = draft.phone() == null || draft.phone().isBlank() ? null : draft.phone().trim();
        if (login.isEmpty() || login.length() > 50) {
            throw ApiException.badRequest("Логин - от 1 до 50 символов");
        }
        if (fullName.isEmpty() || fullName.length() > 200) {
            throw ApiException.badRequest("ФИО - от 1 до 200 символов");
        }
        if (phone != null && !PHONE.matcher(phone).matches()) {
            throw ApiException.badRequest("Телефон - в виде +7XXXXXXXXXX");
        }
        Map<String, Object> values = new HashMap<>();
        values.put("login", login);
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
    private void setRoles(long usr, List<Long> roles) throws Exception {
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
     * Принадлежность сотрудника (usr_relation) с текущего момента: ровно одно из депо и участка; прежняя запись с
     * другим значением закрывается; оба пусты - принадлежности больше нет.
     */
    private void setRelation(long usr, Long depot, Long section) throws Exception {
        if (depot != null && section != null) {
            throw ApiException.badRequest("Принадлежность - депо или участок, не оба");
        }
        Map<String, Object> open = new HashMap<>();
        open.put("usr", usr);
        open.put("dend", null);
        DbRec current = db.loadRec("usr_relation", open);
        if (current != null && Objects.equals(current.getLong("depot"), depot)
                && Objects.equals(current.getLong("section"), section)) {
            return;
        }
        OffsetDateTime now = OffsetDateTime.now();
        if (current != null) {
            db.updateRec("usr_relation", Map.of("id", current.getLong("id"), "dend", now));
        }
        if (depot != null || section != null) {
            Map<String, Object> rec = new HashMap<>();
            rec.put("usr", usr);
            rec.put("dbeg", now);
            rec.put("depot", depot);
            rec.put("section", section);
            db.insertRec("usr_relation", rec);
        }
    }

    /**
     * Период сотрудника (usr_category) со значением value с текущего момента: прежний период с другим
     * значением закрывается; value = null - периода больше нет.
     */
    private void setPeriod(long usr, String table, String column, Long value) throws Exception {
        Map<String, Object> open = new HashMap<>();
        open.put("usr", usr);
        open.put("dend", null);
        DbRec current = db.loadRec(table, open);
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
