package kz.zhsr.app.service.check;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kiscore.utils.UtDb;
import kz.kis.kisdbtools.ref.RefResolver;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.auth.CurrentUser;
import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.constants.CheckObject;
import kz.zhsr.app.constants.CheckTemplateCode;
import kz.zhsr.app.constants.CheckValueKind;
import kz.zhsr.app.constants.EquipBasis;
import kz.zhsr.app.constants.EquipQuantityKind;
import kz.zhsr.app.dto.check.CheckDictValueRow;
import kz.zhsr.app.dto.check.CheckForm;
import kz.zhsr.app.dto.check.CheckFormItem;
import kz.zhsr.app.dto.check.CheckItemRow;
import kz.zhsr.app.dto.check.CheckListDetail;
import kz.zhsr.app.dto.check.CheckListDraft;
import kz.zhsr.app.dto.check.CheckListFilter;
import kz.zhsr.app.dto.check.CheckListRow;
import kz.zhsr.app.dto.check.CheckListShortage;
import kz.zhsr.app.dto.check.CheckListValueRow;
import kz.zhsr.app.dto.check.CheckNormRow;
import kz.zhsr.app.dto.check.CheckTemplateRow;
import kz.zhsr.app.dto.check.CheckValueDraft;
import kz.zhsr.app.dto.common.ListSort;
import kz.zhsr.app.dto.trip.TripOption;
import kz.zhsr.app.service.ListService;
import kz.zhsr.app.dto.ref.UserRef;
import kz.zhsr.app.service.ApiException;
import kz.zhsr.app.service.SqlQuery;
import kz.zhsr.app.service.request.RequestService;
import kz.zhsr.core.storage.FileStorage;
import kz.zhsr.core.storage.Photos;
import kz.zhsr.core.constants.LocationType;
import kz.zhsr.core.constants.RoleType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.MultiValueMap;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Чек-листы и описи: чек-лист для заполнения, проведение проверки (Ф-ЧЕК-03), список и карточка (Ф-ЧЕК-04).
 * <p>
 * Чек-лист приходит на сервер завершённым; автор исправляет чек-лист в течение {@link #EDIT_PERIOD} после последнего
 * сохранения. Для пункта Система подбирает текущий (незакрытый) норматив: для вагона - норматив типа вагона, иначе
 * общий (тип вагона пуст); для сотрудника и рейса - общий. Пункт показывается, если у пункта нет нормативов или для
 * объекта проверки нашёлся норматив; раздел - если в нём есть показанные пункты. Границы числа норматив задаёт сам или
 * считает по вагону: количество на единицу базы × база; число мест, купе и окон - у модели вагона (добавка для головного
 * и хвостового вагона не учитывается - техдолг). У значения сохраняются норматив, границы и признак нарушения.
 * Пункт с единицей измерения - количество: его указывают всегда, не меньше нуля. Если у шаблона включено сравнение с
 * прошлым чек-листом, форма показывает число из прошлого чек-листа вагона по этому шаблону.
 * <p>
 * Заявки (Ф-ЗАЯ-10) создаются только при проверке вагона: по каждому нарушению пункта (неисправность норматива) или,
 * если у шаблона задана неисправность, одна на весь чек-лист - по числам ниже нижней границы и прочим нарушениям. Фото
 * пункта становятся фото заявки ссылкой на тот же файл.
 */
@Service
public class CheckService {

    /**
     * Имя части запроса с фото пункта: photo_ и id пункта шаблона.
     */
    public static final String PHOTO_PART = "photo_";

    /**
     * Срок исправления чек-листа после последнего сохранения.
     */
    public static final Duration EDIT_PERIOD = Duration.ofMinutes(10);

    private final Db db;
    private final CurrentUserService currentUserService;
    private final CheckAdminService checkAdminService;
    private final RequestService requestService;
    private final FileStorage storage;
    private final RefResolver refResolver;
    private final ListService listService;

    public CheckService(Db db, CurrentUserService currentUserService, CheckAdminService checkAdminService,
                        RequestService requestService, FileStorage storage, RefResolver refResolver,
                        ListService listService) {
        this.db = db;
        this.currentUserService = currentUserService;
        this.checkAdminService = checkAdminService;
        this.requestService = requestService;
        this.storage = storage;
        this.refResolver = refResolver;
        this.listService = listService;
    }

    // --- чтение

    /**
     * Включённые шаблоны чек-листов - для выбора при новой проверке; какие из них доступны сотруднику, решает фронт по
     * объекту проверки.
     */
    public List<CheckTemplateRow> templates() throws Exception {
        currentUserService.get();
        return checkAdminService.withRules(CheckAdminService.sortedTemplates(
                db.loadList("check_list_template", Map.of("disabled", false), CheckTemplateRow.class)));
    }

    /**
     * Чек-лист для заполнения: пункты и нормативы для объекта проверки.
     *
     * @param wagon   вагон - при проверке вагона
     * @param exclude исправляемый чек-лист: прошлый чек-лист вагона - до него; null - новый чек-лист
     */
    public CheckForm form(long template, Long wagon, Long exclude) throws Exception {
        CurrentUser user = currentUserService.get();
        CheckTemplateRow tpl = template(template);
        CheckRights.checkCheck(user, tpl.getCode(), tpl.getCheckObject());
        DbRec wagonRec = wagonRec(tpl, wagon);
        CheckForm res = new CheckForm();
        res.setTemplate(tpl);
        res.setItems(formItems(tpl, wagonRec, exclude == null ? 0 : exclude));
        res.setDictValues(dictValues(res.getItems(), false));
        return res;
    }

    /**
     * Проверки по фильтру (Ф-ЧЕК-04): любой сотрудник видит все.
     */
    public List<CheckListRow> list(CheckListFilter filter, ListSort sort) throws Exception {
        currentUserService.get();
        SqlQuery q = CheckSql.list(filter, sort);
        List<CheckListRow> res = db.loadSql(q.sql(), q.params(), CheckListRow.class);
        refResolver.resolve(res);
        return res;
    }

    /**
     * Проверяемые сотрудники - варианты фильтра списка проверок: у кого есть чек-листы, по ФИО.
     */
    public List<UserRef> usrs() throws Exception {
        currentUserService.get();
        List<UserRef> res = new ArrayList<>();
        for (DbRec r : db.loadSql(CheckSql.usrs(), Map.of())) {
            res.add(new UserRef(r.getLong("id")));
        }
        refResolver.resolve(res);
        return res;
    }

    /**
     * Рейсы проверок - варианты фильтра списка проверок: у которых есть чек-листы, и выбранный в фильтре рейс, даже без
     * чек-листов; сначала поздние.
     *
     * @param trip выбранный рейс; null - нет
     */
    public List<TripOption> trips(Long trip) throws Exception {
        currentUserService.get();
        List<Long> ids = new ArrayList<>();
        for (DbRec r : db.loadSql(CheckSql.trips(), Map.of("trip", trip == null ? 0L : trip))) {
            ids.add(r.getLong("id"));
        }
        return listService.tripOptions(ids);
    }

    /**
     * Последние описи экипировки вагонов по шаблонам с числом чисел ниже нижней границы - готовность вагонов к рейсу.
     * Вагона без описей в ответе нет.
     *
     * @param at чек-листы, завершённые не позже этого момента; null - все
     */
    public List<CheckListShortage> shortages(List<Long> wagons, OffsetDateTime at) throws Exception {
        currentUserService.get();
        Map<String, Object> params = new HashMap<>();
        params.put("wagons", wagons);
        params.put("at", at);
        params.put("code", CheckTemplateCode.EQUIPMENT);
        List<CheckListShortage> res = db.loadSql(CheckSql.shortages(), params, CheckListShortage.class);
        refResolver.resolve(res);
        return res;
    }

    /**
     * Последний чек-лист вагона с шаблонами с пометкой code - например, список имущества вагона в карточке вагона.
     *
     * @return null - таких чек-листов у вагона нет
     */
    public CheckListDetail lastOfWagon(long wagon, String code) throws Exception {
        currentUserService.get();
        DbRec last = db.loadSqlRec(CheckSql.lastOfWagon(), Map.of("wagon", wagon, "code", code));
        return last == null ? null : detail(last.getLong("id"));
    }

    /**
     * Карточка проверки: значения, фото, все пункты шаблона (и отключённые) и варианты ответа. Открывает любой
     * сотрудник.
     *
     * @throws ApiException 404 - проверки нет
     */
    public CheckListDetail detail(long id) throws Exception {
        currentUserService.get();
        CheckListDetail res = db.loadSqlRec(CheckSql.one(), Map.of("id", id), CheckListDetail.class);
        if (res == null) {
            throw ApiException.notFound("Проверка не найдена");
        }
        DbRec own = db.loadRec("check_list", id, true);
        res.setItems(CheckAdminService.sortedItems(db.loadList("check_list_template_item",
                Map.of("check_list_template", own.getLong("check_list_template")), CheckItemRow.class)));
        List<CheckListValueRow> values = db.loadList("check_list_value", Map.of("check_list", id),
                CheckListValueRow.class);
        if (!values.isEmpty()) {
            Map<Long, List<DbRec>> photos = UtDb.collectGroupBy_records(db.loadList("check_list_value_photo",
                    Map.of("check_list_value", values.stream().map(CheckListValueRow::getId).toList())),
                    "check_list_value");
            for (CheckListValueRow v : values) {
                v.setPhotos(photos.getOrDefault(v.getId(), List.of()).stream()
                                  .sorted(Comparator.comparing((DbRec r) -> r.getDateTimeTZ("created_dt")))
                                  .map(r -> r.getLong("id")).toList());
            }
        }
        res.setValues(values);
        res.setDictValues(dictValues(res.getItems(), true));
        refResolver.resolve(res);
        refResolver.resolve(values);
        return res;
    }

    /**
     * Файл фото к значению пункта.
     *
     * @throws ApiException 404 - фото нет
     */
    public FileStorage.StoredFile photo(long id) throws Exception {
        DbRec photo = db.loadRec("check_list_value_photo", id);
        if (photo == null) {
            throw ApiException.notFound("Фото не найдено");
        }
        return storage.get(photo.getString("storage_key"));
    }

    // --- проведение проверки

    /**
     * Сохранить завершённый чек-лист (Ф-ЧЕК-03): проверить значения по нормативам, сохранить фото, создать заявки.
     *
     * @param files части запроса; фото пункта - части {@link #PHOTO_PART}id пункта шаблона
     * @throws ApiException 400 - объект проверки не выбран, пункт не из чек-листа, значение не того вида, обязательный
     *                      пункт или количество пусто, фото или комментарий там, где их нельзя, файл не изображение;
     *                      403 - сотрудник не проводит такую проверку
     */
    @Transactional
    public CheckListDetail create(CheckListDraft draft, MultiValueMap<String, MultipartFile> files) throws Exception {
        CurrentUser user = currentUserService.get();
        CheckTemplateRow tpl = template(draft.checkListTemplate());
        CheckRights.checkCheck(user, tpl.getCode(), tpl.getCheckObject());
        OffsetDateTime now = OffsetDateTime.now();
        OffsetDateTime started = draft.createdDt() == null || draft.createdDt().isAfter(now) ? now : draft.createdDt();

        Map<String, Object> list = new HashMap<>();
        list.put("check_list_template", tpl.getId());
        list.put("created_by_usr", user.id());
        list.put("created_dt", started);
        list.put("completed_dt", now);
        DbRec wagon = subject(tpl, draft, list);
        long checkList = db.insertRec("check_list", list);

        Saved saved = saveValues(checkList, tpl, wagon, 0, draft, files, user.id(), user.id(), started, now);
        if (tpl.getFaultType() != null && wagon != null && !saved.lines().isEmpty()) {
            long request = requestService.createSystem(wagon.getLong("id"), (Long) list.get("trip_route"), tpl.getFaultType(),
                    documentText(tpl, saved.lines()), user.id(), now, saved.photos());
            db.updateRec("check_list", Map.of("id", checkList, "repair_request", request));
        }
        return detail(checkList);
    }

    /**
     * Исправить чек-лист (Ф-ЧЕК-03): автор и администратор в течение {@link #EDIT_PERIOD} после последнего сохранения.
     * Значения, описания и фото заменяются; нарушения пересчитываются. Заявка по пункту (или на весь чек-лист): есть и
     * нарушение осталось - описание и фото заявки обновляются; нарушения больше нет - заявка отменяется от имени автора
     * чек-листа; заявки не было, а нарушение появилось - заявка создаётся (только при проверке вагона). Шаблон и объект
     * проверки - из сохранённого чек-листа.
     *
     * @throws ApiException 404 - чек-листа нет; 403 - исправляет не автор или срок вышел; 400 - как при сохранении
     */
    @Transactional
    public CheckListDetail update(long id, CheckListDraft draft, MultiValueMap<String, MultipartFile> files)
            throws Exception {
        CurrentUser user = currentUserService.get();
        DbRec own = db.loadRec("check_list", id);
        if (own == null) {
            throw ApiException.notFound("Проверка не найдена");
        }
        OffsetDateTime now = OffsetDateTime.now();
        long author = own.getLong("created_by_usr");
        if (author != user.id() && !user.hasRole(RoleType.ADMIN)) {
            throw ApiException.forbidden("Исправляет чек-лист только его автор");
        }
        if (!db.loadList("transfer_check_list", Map.of("check_list", id)).isEmpty()) {
            throw ApiException.forbidden("Опись обнулена передачей вагона без имущества и не исправляется");
        }
        if (own.getDateTimeTZ("completed_dt").plus(EDIT_PERIOD).isBefore(now)) {
            throw ApiException.forbidden("Исправить чек-лист можно в течение 10 минут после сохранения");
        }
        CheckTemplateRow tpl = checkAdminService.withRules(List.of(db.loadRec("check_list_template",
                own.getLong("check_list_template"), CheckTemplateRow.class))).get(0);
        Long wagonId = own.getLong("wagon");
        DbRec wagon = wagonId == null ? null : db.loadRec("wagon", wagonId, true);
        db.updateRec("check_list", Map.of("id", id, "completed_dt", now));

        Saved saved = saveValues(id, tpl, wagon, id, draft, files, user.id(), author, now, now);
        Long request = own.getLong("repair_request");
        if (request != null) {
            if (!saved.lines().isEmpty()) {
                requestService.updateSystem(request, documentText(tpl, saved.lines()), saved.photos(), author);
            } else if (requestService.cancelSystem(request, "Нарушение по чек-листу исправили", author)) {
                Map<String, Object> clear = new HashMap<>();
                clear.put("id", id);
                clear.put("repair_request", null);
                db.updateRec("check_list", clear);
            }
        } else if (tpl.getFaultType() != null && wagon != null && !saved.lines().isEmpty()) {
            long created = requestService.createSystem(wagonId, own.getLong("trip_route"), tpl.getFaultType(),
                    documentText(tpl, saved.lines()), author, now, saved.photos());
            db.updateRec("check_list", Map.of("id", id, "repair_request", created));
        }
        return detail(id);
    }

    /**
     * Обнулить имущество вагона (передача без имущества): по каждому включённому шаблону с пометкой {@link
     * CheckTemplateCode#TRANSFER_ZERO} и объектом проверки «вагон» - чек-лист вагона с нулевыми количествами числовых пунктов, начатый и завершённый в момент time. Нарушения отмечаются, как в
     * обычной описи, а заявки не создаются. Права на опись не проверяются: обнуляет Система.
     *
     * @param usr  автор чек-листов
     * @param time время смены расположения вагона
     * @return созданные чек-листы
     */
    public List<Long> zeroEquipment(long wagon, long usr, OffsetDateTime time) throws Exception {
        DbRec wagonRec = db.loadRec("wagon", wagon, true);
        List<Long> ids = db.loadSql(CheckSql.enabledTemplatesWithTag(), Map.of("code", CheckTemplateCode.TRANSFER_ZERO))
                .stream().map(r -> r.getLong("id")).toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        List<CheckTemplateRow> tpls = checkAdminService.withRules(db.loadList("check_list_template",
                Map.of("id", ids), CheckTemplateRow.class));
        List<Long> res = new ArrayList<>();
        for (CheckTemplateRow tpl : tpls) {
            if (tpl.getCheckObject() != CheckObject.WAGON) {
                continue;
            }
            Map<String, Object> list = new HashMap<>();
            list.put("check_list_template", tpl.getId());
            list.put("wagon", wagon);
            list.put("trip_route", wagonTrip(wagon));
            list.put("created_by_usr", usr);
            list.put("created_dt", time);
            list.put("completed_dt", time);
            long checkList = db.insertRec("check_list", list);
            for (CheckFormItem item : formItems(tpl, wagonRec, 0)) {
                if (item.getValueKind() == null || item.getValueKind() != CheckValueKind.NUMBER) {
                    continue;
                }
                CheckValueDraft zero = new CheckValueDraft(item.getId(), null, BigDecimal.ZERO, null, null, null);
                Map<String, Object> rec = valueColumns(item, zero, Map.of());
                rec.put("check_list", checkList);
                db.insertRec("check_list_value", rec);
            }
            res.add(checkList);
        }
        return res;
    }

    /**
     * Удалить чек-листы обнуления имущества (zeroEquipment) со значениями: у них нет фото и заявок.
     */
    public void deleteZeroEquipment(List<Long> checkLists) throws Exception {
        for (long checkList : checkLists) {
            db.deleteRec("check_list_value", Map.of("check_list", checkList));
            db.deleteRec("check_list", checkList);
        }
    }

    // --- внутреннее

    /**
     * Нарушения для заявки на весь чек-лист: строки описания и фото пунктов с нарушением.
     */
    private record Saved(List<String> lines, List<RequestService.StoredPhoto> photos) {
    }

    /**
     * Сохранить значения чек-листа: новые вставить, сохранённые (исправление) заменить; фото; заявки по нарушениям
     * пунктов, если у шаблона нет неисправности на весь чек-лист.
     *
     * @param wagon   вагон проверки; null - проверяют не вагон
     * @param exclude исправляемый чек-лист (для прошлого чек-листа); 0 - новый
     * @param author  автор чек-листа - автор заявок
     * @param photoAt время создания новых фото
     * @return нарушения для заявки на весь чек-лист
     * @throws ApiException 400 - пункт не из чек-листа или указан дважды, значение не того вида, пункт или количество
     *                      пусто, фото или комментарий там, где их нельзя
     */
    private Saved saveValues(long checkList, CheckTemplateRow tpl, DbRec wagon, long exclude, CheckListDraft draft,
                             MultiValueMap<String, MultipartFile> files, long usr, long author,
                             OffsetDateTime photoAt, OffsetDateTime now) throws Exception {
        Map<Long, CheckFormItem> items = new LinkedHashMap<>();
        for (CheckFormItem item : formItems(tpl, wagon, exclude)) {
            if (item.getValueKind() != null) {
                items.put(item.getId(), item);
            }
        }
        Map<Long, CheckValueDraft> values = new HashMap<>();
        for (CheckValueDraft v : draft.values() == null ? List.<CheckValueDraft>of() : draft.values()) {
            if (!items.containsKey(v.checkListTemplateItem()) || values.put(v.checkListTemplateItem(), v) != null) {
                throw ApiException.badRequest("Пункт не из этого чек-листа или указан дважды");
            }
        }
        Map<Long, List<MultipartFile>> photos = photos(files, items);
        Map<Long, Set<Long>> dictOf = dictMembership(items.values());
        Map<Long, DbRec> saved = new HashMap<>();
        for (DbRec v : db.loadList("check_list_value", Map.of("check_list", checkList))) {
            saved.put(v.getLong("check_list_template_item"), v);
        }
        boolean requestPerItem = tpl.getFaultType() == null && tpl.getCheckObject() == CheckObject.WAGON;

        List<String> lines = new ArrayList<>();
        List<RequestService.StoredPhoto> linePhotos = new ArrayList<>();
        for (CheckFormItem item : items.values()) {
            CheckValueDraft v = values.get(item.getId());
            Map<String, Object> rec = valueColumns(item, v, dictOf);
            DbRec old = saved.get(item.getId());
            long valueId;
            if (old == null) {
                rec.put("check_list", checkList);
                valueId = db.insertRec("check_list_value", rec);
            } else {
                valueId = old.getLong("id");
                rec.put("id", valueId);
                db.updateRec("check_list_value", rec);
            }
            List<RequestService.StoredPhoto> stored = keepPhotos(valueId, v == null ? null : v.photos());
            stored.addAll(savePhotos(checkList, valueId, photos.getOrDefault(item.getId(), List.of()), usr, photoAt,
                    now));
            boolean violation = Boolean.TRUE.equals(rec.get("violation"));
            if (violation && isShortage(item, rec)) {
                lines.add(shortageLine(item, rec));
                linePhotos.addAll(stored);
            }
            if (!requestPerItem) {
                continue;
            }
            Long request = old == null ? null : old.getLong("repair_request");
            if (request != null) {
                if (violation) {
                    requestService.updateSystem(request, requestText(tpl, item, v), stored, author);
                } else if (requestService.cancelSystem(request, "Нарушение по чек-листу исправили", author)) {
                    Map<String, Object> clear = new HashMap<>();
                    clear.put("id", valueId);
                    clear.put("repair_request", null);
                    db.updateRec("check_list_value", clear);
                }
            } else if (violation && item.getFaultType() != null) {
                long created = requestService.createSystem(wagon.getLong("id"), tripOf(checkList), item.getFaultType(),
                        requestText(tpl, item, v), author, now, stored);
                db.updateRec("check_list_value", Map.of("id", valueId, "repair_request", created));
            }
        }
        return new Saved(lines, linePhotos);
    }

    /**
     * Нарушение попадает в заявку на весь чек-лист: число ниже нижней границы (недостача) или нарушение значения не
     * числом. Лишнее количество при способе «ровно» в заявку не попадает.
     */
    private static boolean isShortage(CheckFormItem item, Map<String, Object> rec) {
        BigDecimal number = (BigDecimal) rec.get("value_number");
        return number == null ? item.getValueKind() != CheckValueKind.NUMBER
                              : item.getNumMin() != null && number.compareTo(item.getNumMin()) < 0;
    }

    private static String shortageLine(CheckFormItem item, Map<String, Object> rec) {
        BigDecimal number = (BigDecimal) rec.get("value_number");
        String comment = (String) rec.get("comment");
        StringBuilder res = new StringBuilder(item.getTextRu());
        if (number != null) {
            res.append(": требуется ").append(plain(item.getNumMin())).append(", фактически ").append(plain(number));
            if (item.getUnit() != null) {
                res.append(' ').append(item.getUnit());
            }
        }
        if (comment != null) {
            res.append(". ").append(comment);
        }
        return res.toString();
    }

    /**
     * Описание заявки на весь чек-лист: опись экипировки - «Опись «...», недостача:», остальные - «Чек-лист «...»,
     * нарушения:»; ниже - строки нарушений.
     */
    private static String documentText(CheckTemplateRow tpl, List<String> lines) {
        boolean equip = CheckTemplateCode.has(tpl.getCode(), CheckTemplateCode.EQUIPMENT);
        return (equip ? "Опись «" : "Чек-лист «") + tpl.getTextRu() + (equip ? "», недостача:\n- " : "», нарушения:\n- ")
               + String.join("\n- ", lines);
    }

    /**
     * Рейс чек-листа.
     */
    private Long tripOf(long checkList) throws Exception {
        return db.loadRec("check_list", checkList, true).getLong("trip_route");
    }

    /**
     * Оставить у значения сохранённые фото keep, остальные удалить вместе с файлами и фото заявок на этот файл.
     *
     * @return оставленные фото
     */
    private List<RequestService.StoredPhoto> keepPhotos(long value, List<Long> keep) throws Exception {
        Set<Long> ids = keep == null ? Set.of() : new HashSet<>(keep);
        List<RequestService.StoredPhoto> res = new ArrayList<>();
        for (DbRec photo : db.loadList("check_list_value_photo", Map.of("check_list_value", value))) {
            String key = photo.getString("storage_key");
            if (ids.contains(photo.getLong("id"))) {
                res.add(new RequestService.StoredPhoto(key, photo.getInt("size_bytes")));
            } else {
                db.deleteRec("check_list_value_photo", photo.getLong("id"));
                db.deleteRec("repair_request_photo", Map.of("storage_key", key));
                storage.remove(key);
            }
        }
        return res;
    }

    /**
     * Включённый шаблон чек-листа с правилами.
     *
     * @throws ApiException 400 - шаблона нет или он отключён
     */
    private CheckTemplateRow template(long id) throws Exception {
        CheckTemplateRow tpl = db.loadRec("check_list_template", id, CheckTemplateRow.class);
        if (tpl == null || tpl.isDisabled()) {
            throw ApiException.badRequest("Шаблон чек-листа не найден или отключён");
        }
        return checkAdminService.withRules(List.of(tpl)).get(0);
    }

    /**
     * Вагон проверки вагона.
     *
     * @return вагон; null - проверяют не вагон
     * @throws ApiException 400 - у проверки вагона не выбран вагон или его нет
     */
    private DbRec wagonRec(CheckTemplateRow tpl, Long wagon) throws Exception {
        if (tpl.getCheckObject() != CheckObject.WAGON) {
            return null;
        }
        DbRec rec = wagon == null ? null : db.loadRec("wagon", wagon);
        if (rec == null) {
            throw ApiException.badRequest("Выберите вагон");
        }
        return rec;
    }

    /**
     * Объект проверки в колонках чек-листа: вагон и его текущий маршрут рейса, маршрут рейса и член бригады рейса или
     * маршрут рейса.
     *
     * @return вагон для подбора нормативов; null - проверяют не вагон
     * @throws ApiException 400 - объект проверки не выбран или сотрудник не из бригады рейса
     */
    private DbRec subject(CheckTemplateRow tpl, CheckListDraft draft, Map<String, Object> list) throws Exception {
        switch (tpl.getCheckObject()) {
            case CheckObject.WAGON -> {
                DbRec wagon = wagonRec(tpl, draft.wagon());
                list.put("wagon", draft.wagon());
                list.put("trip_route", wagonTrip(draft.wagon()));
                return wagon;
            }
            case CheckObject.USR -> {
                long trip = requireTrip(draft.tripRoute());
                if (draft.usr() == null
                    || db.loadList("trip_crew", Map.of("trip", trip, "usr", draft.usr())).isEmpty()) {
                    throw ApiException.badRequest("Выберите сотрудника из бригады рейса");
                }
                list.put("trip_route", draft.tripRoute());
                list.put("usr", draft.usr());
                return null;
            }
            default -> {
                requireTrip(draft.tripRoute());
                list.put("trip_route", draft.tripRoute());
                return null;
            }
        }
    }

    /**
     * Маршрут рейса проверки.
     *
     * @return рейс маршрута рейса
     * @throws ApiException 400 - маршрут рейса не выбран или не найден
     */
    private long requireTrip(Long tripRoute) throws Exception {
        DbRec rec = tripRoute == null ? null : db.loadRec("trip_route", tripRoute);
        if (rec == null) {
            throw ApiException.badRequest("Выберите рейс");
        }
        return rec.getLong("trip");
    }

    /**
     * Маршрут рейса, в составе которого вагон сейчас; null - вагон не в рейсе.
     */
    private Long wagonTrip(long wagon) throws Exception {
        DbRec info = db.loadRec("wagon_info", Map.of("wagon", wagon));
        return info != null && info.getLong("location_type") == LocationType.TRIP ? info.getLong("trip_route") : null;
    }

    /**
     * Показанные пункты шаблона в порядке показа: включённые пункты, у которых нет нормативов или нашёлся норматив для
     * типа вагона; разделы, в которых есть показанные пункты. У пункта - подсказки подобранного норматива, границы
     * числа (заданные или посчитанные по вагону) и число из прошлого чек-листа.
     *
     * @param wagon   вагон проверки; null - только общие нормативы
     * @param exclude исправляемый чек-лист; 0 - новый
     */
    private List<CheckFormItem> formItems(CheckTemplateRow tpl, DbRec wagon, long exclude) throws Exception {
        List<CheckFormItem> all = CheckAdminService.sortedItems(db.loadList("check_list_template_item",
                Map.of("check_list_template", tpl.getId(), "disabled", false), CheckFormItem.class));
        if (all.isEmpty()) {
            return all;
        }
        Map<String, Object> key = new HashMap<>();
        key.put("check_list_template_item", all.stream().map(CheckItemRow::getId).toList());
        key.put("dend", null);
        Map<Long, List<CheckNormRow>> norms = new HashMap<>();
        for (CheckNormRow n : checkAdminService.withValues(db.loadList("check_list_item_norm", key,
                CheckNormRow.class))) {
            norms.computeIfAbsent(n.getCheckListTemplateItem(), k -> new ArrayList<>()).add(n);
        }
        Long wagonType = wagon == null ? null : wagon.getLong("wagon_type");
        Long modelType = wagon == null ? null : wagon.getLong("model_type");
        DbRec model = modelType == null ? null : db.loadRec("model_type", modelType);
        Map<Long, BigDecimal> previous = tpl.isComparePrevious() && wagon != null
                ? previous(wagon.getLong("id"), tpl.getId(), exclude) : Map.of();
        List<CheckFormItem> shown = new ArrayList<>();
        for (CheckFormItem item : all) {
            List<CheckNormRow> itemNorms = norms.getOrDefault(item.getId(), List.of());
            CheckNormRow norm = pick(itemNorms, wagonType);
            if (item.getValueKind() != null && !itemNorms.isEmpty() && norm == null) {
                continue;
            }
            if (norm != null) {
                item.setCheckListItemNorm(norm.getId());
                item.setRequired(norm.isRequired());
                item.setNumMin(norm.getNumMin());
                item.setNumMax(norm.getNumMax());
                item.setNormText(norm.getNormText());
                item.setCritical(norm.isCritical());
                item.setCheckDictValues(norm.getCheckDictValues());
                item.setFaultType(norm.getFaultType());
                if (norm.getBasis() != null) {
                    item.setQuantityKind(norm.getQuantityKind());
                    BigDecimal base = base(model, norm.getBasis());
                    if (base != null) {
                        BigDecimal required = norm.getQuantityPerBasis().multiply(base);
                        item.setNumMin(required);
                        item.setNumMax(norm.getQuantityKind() == EquipQuantityKind.EXACT ? required : null);
                    }
                }
            }
            item.setNumPrevious(previous.get(item.getId()));
            shown.add(item);
        }
        return withoutEmptySections(shown);
    }

    /**
     * Число единиц базы расчёта у вагона: вагон - 1; место, купе, окно - из модели вагона; null - не задано.
     */
    private static BigDecimal base(DbRec model, int basis) {
        if (basis == EquipBasis.WAGON) {
            return BigDecimal.ONE;
        }
        String column = switch (basis) {
            case EquipBasis.SEAT -> "seats";
            case EquipBasis.COMPARTMENT -> "compartments";
            default -> "windows";
        };
        Object value = model == null ? null : model.get(column);
        return value == null ? null : BigDecimal.valueOf(((Number) value).longValue());
    }

    /**
     * Числа в последнем чек-листе вагона по шаблону, кроме чек-листа exclude: пункт - число; чек-листов не было - пусто.
     */
    private Map<Long, BigDecimal> previous(long wagon, long template, long exclude) throws Exception {
        DbRec last = db.loadSqlRec(CheckSql.last(), Map.of("wagon", wagon, "template", template, "exclude", exclude));
        Map<Long, BigDecimal> res = new HashMap<>();
        if (last != null) {
            for (DbRec v : db.loadList("check_list_value", Map.of("check_list", last.getLong("id")))) {
                BigDecimal number = (BigDecimal) v.get("value_number");
                if (number != null) {
                    res.put(v.getLong("check_list_template_item"), number);
                }
            }
        }
        return res;
    }

    /**
     * Норматив для типа вагона: норматив этого типа вагона, иначе общий; null - не нашёлся.
     */
    private static CheckNormRow pick(List<CheckNormRow> norms, Long wagonType) {
        CheckNormRow general = null;
        for (CheckNormRow n : norms) {
            if (n.getWagonType() == null) {
                general = n;
            } else if (n.getWagonType().equals(wagonType)) {
                return n;
            }
        }
        return general;
    }

    /**
     * Пункты без разделов, в которых нет показанных пунктов.
     */
    private static List<CheckFormItem> withoutEmptySections(List<CheckFormItem> items) {
        Set<Long> used = new HashSet<>();
        Map<Long, Long> parent = new HashMap<>();
        for (CheckFormItem i : items) {
            parent.put(i.getId(), i.getParentItem());
        }
        for (CheckFormItem i : items) {
            if (i.getValueKind() != null) {
                for (Long p = i.getParentItem(); p != null && used.add(p); p = parent.get(p)) {
                    // разделы-предки пункта со значением показываются
                }
            }
        }
        return items.stream().filter(i -> i.getValueKind() != null || used.contains(i.getId())).toList();
    }

    /**
     * Варианты ответа шаблонов ответов, выбранных у пунктов.
     *
     * @param withDisabled true - и отключённые (карточка проведённой проверки)
     */
    private List<CheckDictValueRow> dictValues(List<? extends CheckItemRow> items, boolean withDisabled)
            throws Exception {
        List<Long> dicts = items.stream().map(CheckItemRow::getCheckDict).filter(Objects::nonNull).distinct().toList();
        if (dicts.isEmpty()) {
            return List.of();
        }
        Map<String, Object> key = new HashMap<>();
        key.put("check_dict", dicts);
        if (!withDisabled) {
            key.put("disabled", false);
        }
        return CheckAdminService.sortedValues(db.loadList("check_dict_value", key, CheckDictValueRow.class));
    }

    /**
     * Шаблон ответов пункта - варианты ответа, которые можно выбрать (включённые).
     */
    private Map<Long, Set<Long>> dictMembership(Iterable<CheckFormItem> items) throws Exception {
        List<CheckFormItem> list = new ArrayList<>();
        items.forEach(list::add);
        Map<Long, Set<Long>> res = new HashMap<>();
        for (CheckDictValueRow v : dictValues(list, false)) {
            res.computeIfAbsent(v.getCheckDict(), k -> new HashSet<>()).add(v.getId());
        }
        return res;
    }

    /**
     * Колонки значения пункта: значение по виду значения пункта, комментарий, норматив, границы и признак нарушения.
     *
     * @param v значение из чек-листа; null - пункт не заполнен
     * @throws ApiException 400 - значение не того вида, вариант ответа не из шаблона ответов, обязательный пункт или
     *                      количество пусто, комментарий у пункта без комментария
     */
    private static Map<String, Object> valueColumns(CheckFormItem item, CheckValueDraft v,
                                                    Map<Long, Set<Long>> dictOf) {
        String string = v == null ? null : trim(v.valueString());
        BigDecimal number = v == null ? null : v.valueNumber();
        Long dictValue = v == null ? null : v.valueCheckDictValue();
        String comment = v == null ? null : trim(v.comment());
        int kind = item.getValueKind();
        if ((kind != CheckValueKind.STRING && string != null) || (kind != CheckValueKind.NUMBER && number != null)
            || (kind != CheckValueKind.DICT_VALUE && dictValue != null)) {
            throw ApiException.badRequest("Значение не того вида: {item}", "item", item.getTextRu());
        }
        if (dictValue != null && !dictOf.getOrDefault(item.getCheckDict(), Set.of()).contains(dictValue)) {
            throw ApiException.badRequest("Вариант ответа не из шаблона ответов пункта: {item}", "item", item.getTextRu());
        }
        if (item.isRequired() && string == null && number == null && dictValue == null) {
            throw ApiException.badRequest("Заполните пункт: {item}", "item", item.getTextRu());
        }
        if (item.getUnit() != null && (number == null || number.signum() < 0)) {
            throw ApiException.badRequest("Указать количество: {item}", "item", item.getTextRu());
        }
        if (comment != null && !item.isAllowedComment()) {
            throw ApiException.badRequest("К пункту нельзя написать комментарий: {item}", "item", item.getTextRu());
        }
        boolean violation = item.getCheckListItemNorm() != null && switch (kind) {
            case CheckValueKind.NUMBER -> number != null
                                          && ((item.getNumMin() != null && number.compareTo(item.getNumMin()) < 0)
                                              || (item.getNumMax() != null && number.compareTo(item.getNumMax()) > 0));
            case CheckValueKind.DICT_VALUE -> dictValue != null && !item.getCheckDictValues().isEmpty()
                                              && !item.getCheckDictValues().contains(dictValue);
            default -> false;
        };
        boolean bounds = item.getCheckListItemNorm() != null && kind == CheckValueKind.NUMBER;
        Map<String, Object> rec = new HashMap<>();
        rec.put("check_list_template_item", item.getId());
        rec.put("value_string", string);
        rec.put("value_number", number);
        rec.put("value_check_dict_value", dictValue);
        rec.put("num_min", bounds ? item.getNumMin() : null);
        rec.put("num_max", bounds ? item.getNumMax() : null);
        rec.put("comment", comment);
        rec.put("check_list_item_norm", item.getCheckListItemNorm());
        rec.put("violation", violation);
        return rec;
    }

    /**
     * Фото пунктов из частей запроса.
     *
     * @throws ApiException 400 - часть с фото не того пункта, у пункта нельзя приложить фото или файл не изображение
     */
    private static Map<Long, List<MultipartFile>> photos(MultiValueMap<String, MultipartFile> files,
                                                         Map<Long, CheckFormItem> items) {
        Map<Long, List<MultipartFile>> res = new HashMap<>();
        if (files == null) {
            return res;
        }
        for (Map.Entry<String, List<MultipartFile>> e : files.entrySet()) {
            if (!e.getKey().startsWith(PHOTO_PART)) {
                continue;
            }
            long item;
            try {
                item = Long.parseLong(e.getKey().substring(PHOTO_PART.length()));
            } catch (NumberFormatException ex) {
                throw ApiException.badRequest("Неверная часть запроса с фото");
            }
            CheckFormItem formItem = items.get(item);
            if (formItem == null) {
                throw ApiException.badRequest("Фото к пункту не из этого чек-листа");
            }
            if (!formItem.isAllowedPhoto() && !e.getValue().isEmpty()) {
                throw ApiException.badRequest("К пункту нельзя приложить фото: {item}", "item", formItem.getTextRu());
            }
            for (MultipartFile f : e.getValue()) {
                if (f.getContentType() == null || !f.getContentType().startsWith("image/")) {
                    throw ApiException.badRequest("Приложить можно только фото");
                }
            }
            res.put(item, e.getValue());
        }
        return res;
    }

    /**
     * Фото пункта - в хранилище файлов, ключи - в check_list_value_photo. Большое фото уменьшается
     * ({@link Photos#shrink}).
     *
     * @param at       когда фото приложено
     * @param received когда фото поступило на сервер
     * @return сохранённые фото: заявка ссылается на те же файлы
     */
    private List<RequestService.StoredPhoto> savePhotos(long checkList, long value, List<MultipartFile> files,
                                                        long usr, OffsetDateTime at, OffsetDateTime received)
            throws Exception {
        List<RequestService.StoredPhoto> res = new ArrayList<>();
        for (MultipartFile file : files) {
            String key = "checklists/" + checkList + "/" + UUID.randomUUID();
            Photos.Photo photo = Photos.shrink(file.getBytes(), file.getContentType());
            int size = photo.data().length;
            storage.put(key, new ByteArrayInputStream(photo.data()), size, photo.contentType());
            Map<String, Object> rec = new HashMap<>();
            rec.put("check_list_value", value);
            rec.put("storage_key", key);
            rec.put("size_bytes", size);
            rec.put("created_by_usr", usr);
            rec.put("created_dt", at);
            rec.put("received_dt", received);
            db.insertRec("check_list_value_photo", rec);
            res.add(new RequestService.StoredPhoto(key, size));
        }
        return res;
    }

    /**
     * Описание заявки по нарушению пункта: шаблон, текст пункта, значение и комментарий.
     */
    private static String requestText(CheckTemplateRow tpl, CheckFormItem item, CheckValueDraft v) {
        StringBuilder res = new StringBuilder("Чек-лист «").append(tpl.getTextRu()).append("»: ")
                .append(item.getTextRu());
        if (v != null && v.valueNumber() != null) {
            res.append(" - ").append(plain(v.valueNumber()));
        }
        String comment = v == null ? null : trim(v.comment());
        if (comment != null) {
            res.append(". ").append(comment);
        }
        return res.toString();
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private static String trim(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

}
