package kz.zhsr.app.service.telegram;

import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.repository.Db;
import kz.zhsr.app.dto.request.RequestRow;
import kz.zhsr.app.service.SectionService;
import kz.zhsr.app.service.TripLayerSql;
import kz.zhsr.core.constants.CrewDuty;
import kz.zhsr.core.constants.RoleType;
import kz.zhsr.core.telegram.TgKind;
import kz.zhsr.core.telegram.TgQueue;
import kz.zhsr.core.telegram.TgText;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Map;
import java.util.Set;

/**
 * Рабочие события - в очередь сообщений Telegram ({@link TgQueue}): получатели - по {@link TgRules}, текст - на языке
 * получателя ({@link TgText}) со ссылкой на приложение (zhsr.app-url; пусто - без ссылки). Вызывается в транзакции
 * события: откат события откатывает и сообщения.
 */
@Service
public class TgNotify {

    private final Db db;
    private final TgQueue queue;
    private final SectionService sectionService;
    private final String appUrl;

    public TgNotify(Db db, TgQueue queue, SectionService sectionService, @Value("${zhsr.app-url:}") String appUrl) {
        this.db = db;
        this.queue = queue;
        this.sectionService = sectionService;
        this.appUrl = appUrl.trim().replaceAll("/+$", "");
    }

    /**
     * Новая заявка без исполнителя: вагон в маршруте рейса - ЛНП рейса, иначе - мастеру депо в узле станции
     * вагона.
     *
     * @param by кто подал заявку
     * @param at время подачи
     */
    public Set<Long> requestNew(RequestRow r, long by, OffsetDateTime at) throws Exception {
        TgRules.Rule rule = TgRules.RULES.get(TgKind.REQUEST_NEW);
        Set<Long> to = new HashSet<>();
        if (rule != null) {
            if (r.getWagonTripRoute() == null) {
                to.addAll(nodeRolesInSection(rule, r.getWagonSection(), Set.of(RoleType.MASTER)));
            } else if (rule.roles().contains(RoleType.LNP)) {
                to.addAll(chiefs(r.getWagonTripRoute().getId()));
            }
            to.remove(by);
        }
        return sendRequest(TgKind.REQUEST_NEW, to, r.getId(), "request-new:" + r.getId() + ":" + millis(at),
                TgText::requestNew, true);
    }

    /**
     * Заявка назначена исполнителю.
     *
     * @param by кто назначил
     * @param at время назначения (записи журнала исполнителей)
     */
    public Set<Long> requestAssigned(long request, long executor, long by, OffsetDateTime at) throws Exception {
        Set<Long> to = recipients(TgKind.REQUEST_ASSIGNED, List.of(executor), null, Set.of(), by);
        return sendRequest(TgKind.REQUEST_ASSIGNED, to, request,
                "request-assigned:" + request + ":" + executor + ":" + millis(at), TgText::requestAssigned, true);
    }

    /**
     * Заявка выполнена: тем, кто принимает работу ({@link TgRules.Scope#REQUEST_ACCEPT}), и автору.
     *
     * @param r  заявка до отметки выполнения: где вагон
     * @param by кто отметил выполнение
     * @param at время отметки (записи журнала статусов)
     */
    public Set<Long> requestDone(RequestRow r, long by, OffsetDateTime at) throws Exception {
        TgRules.Rule rule = TgRules.RULES.get(TgKind.REQUEST_DONE);
        Set<Long> to = new HashSet<>();
        if (rule != null) {
            if (r.getCreatedByUsr() != null) {
                to.add(r.getCreatedByUsr().getId());
            }
            if (r.getWagonTripRoute() != null) {
                long tripRoute = r.getWagonTripRoute().getId();
                if (rule.roles().contains(RoleType.LNP)) {
                    to.addAll(chiefs(tripRoute));
                }
                if (rule.roles().contains(RoleType.CONDUCTOR)) {
                    to.addAll(wagonConductors(tripRoute, r.getWagon().getId()));
                }
            } else {
                to.addAll(nodeRolesInSection(rule, r.getWagonSection(), Set.of(RoleType.INSTRUCTOR, RoleType.OPERATOR)));
            }
            to.remove(by);
        }
        return sendRequest(TgKind.REQUEST_DONE, to, r.getId(), "request-done:" + r.getId() + ":" + millis(at),
                TgText::requestDone, true);
    }

    /**
     * Исполнителя сняли с заявки - сняли или назначили другого: прежнему исполнителю, без фото. Снял себя сам - не
     * получает.
     *
     * @param by кто снял
     * @param at время снятия (записи журнала исполнителей)
     */
    public Set<Long> requestUnassigned(long request, long executor, long by, OffsetDateTime at) throws Exception {
        Set<Long> to = recipients(TgKind.REQUEST_UNASSIGNED, List.of(executor), null, Set.of(), by);
        return sendRequest(TgKind.REQUEST_UNASSIGNED, to, request,
                "request-unassigned:" + request + ":" + executor + ":" + millis(at), TgText::requestUnassigned, false);
    }

    /**
     * Работу по заявке вернули на доработку: исполнителю.
     *
     * @param by кто вернул
     * @param at время возврата (записи журнала статусов)
     */
    public Set<Long> requestReturned(long request, long executor, long by, OffsetDateTime at) throws Exception {
        Set<Long> to = recipients(TgKind.REQUEST_RETURNED, List.of(executor), null, Set.of(), by);
        return sendRequest(TgKind.REQUEST_RETURNED, to, request, "request-returned:" + request + ":" + millis(at),
                TgText::requestReturned, true);
    }

    /**
     * Заявку отклонили: автору, с причиной - комментарием отклонившего; без фото.
     *
     * @param by кто отклонил
     * @param at время отклонения (записи журнала статусов)
     * @return получатели по правилу
     */
    public Set<Long> requestRejected(RequestRow r, String reason, long by, OffsetDateTime at) throws Exception {
        List<Long> author = r.getCreatedByUsr() == null ? List.of() : List.of(r.getCreatedByUsr().getId());
        Set<Long> to = recipients(TgKind.REQUEST_REJECTED, author, null, Set.of(), by);
        return sendRequest(TgKind.REQUEST_REJECTED, to, r.getId(), "request-rejected:" + r.getId() + ":" + millis(at),
                (lang, req) -> TgText.requestRejected(lang, req, reason), false);
    }

    /**
     * Событие по заявке вагона рейса - ЛНП (начальнику поезда) рейса, в составе которого вагон: подана, сменились
     * статус или исполнитель. Без фото. ЛНП, которому о том же событии уже ушло своё сообщение (он исполнитель, автор,
     * принимает работу), второе не получает.
     *
     * @param r        заявка до события: где вагон
     * @param created  заявка подана
     * @param status   новый статус; null - не менялся
     * @param executor сменился исполнитель
     * @param newExec  новый исполнитель; null - снят или не менялся
     * @param notified кто уже получает сообщение о событии
     */
    public void requestTrip(RequestRow r, boolean created, Long status, boolean executor, Long newExec,
                            Set<Long> notified, long by, OffsetDateTime at) throws Exception {
        TgRules.Rule rule = TgRules.RULES.get(TgKind.REQUEST_TRIP);
        if (rule == null || r.getWagonTripRoute() == null || (!created && status == null && !executor)) {
            return;
        }
        Set<Long> to = new HashSet<>(chiefs(r.getWagonTripRoute().getId()));
        to.removeAll(notified);
        to.remove(by);
        String executorName = newExec == null ? null : db.loadRec("usr", newExec).getString("full_name");
        sendRequest(TgKind.REQUEST_TRIP, to, r.getId(), "request-trip:" + r.getId() + ":" + millis(at),
                (lang, req) -> TgText.requestTrip(lang, req, created, status, executor, executorName), false);
    }

    /** Текст сообщения о заявке на языке. */
    private interface RequestText {
        String apply(String lang, TgText.Request request);
    }

    /**
     * Сообщение о заявке: номер - ссылка на заявку, вид неисправности, описание; фото заявки - альбомом.
     *
     * @param withPhotos приложить фото заявки
     * @return получатели по правилу (сообщение получат из них подписанные)
     */
    private Set<Long> sendRequest(int kind, Set<Long> to, long request, String dedupKey, RequestText text,
                                  boolean withPhotos) throws Exception {
        if (to.isEmpty()) {
            return to;
        }
        DbRec req = db.loadRec("repair_request", request);
        String number = req.getString("number");
        // ссылка на список заявок с выбранной заявкой; на телефоне приложение откроет карточку заявки
        String url = url("/requests?request=" + request + "&number="
                         + URLEncoder.encode(number, StandardCharsets.UTF_8));
        TgText.Request r = new TgText.Request(number,
                db.loadRec("wagon", req.getLong("wagon")).getString("number"), url,
                db.loadRec("fault_type", req.getLong("fault_type")).getString("name"), req.getString("description"));
        List<String> photos = !withPhotos ? List.of() : db.loadSql(TgNotifySql.requestPhotos(),
                Map.of("request", request, "limit", TgQueue.MAX_PHOTOS)).stream()
                .map(p -> p.getString("storage_key")).toList();
        queue.toUsrs(to, kind, dedupKey, lang -> text.apply(lang, r), photos);
        return to;
    }

    /**
     * Вагоны ждут приёма по акту.
     *
     * @param section   участок акта
     * @param takerRole роль принимающей стороны: приёмщик или мастер депо
     * @param by        кто оформил акт
     * @param at        время акта
     */
    public void actPending(long act, long section, long takerRole, long by, OffsetDateTime at) throws Exception {
        TgRules.Rule rule = TgRules.RULES.get(TgKind.ACT_PENDING);
        Set<Long> to = rule == null ? new HashSet<>() : nodeRolesInSection(rule, section, Set.of(takerRole));
        to.remove(by);
        if (to.isEmpty()) {
            return;
        }
        String number = db.loadRec("transfer_act", act).getString("number");
        List<String> wagons = db.loadSql(TgNotifySql.actWagons(), Map.of("act", act)).stream()
                .map(r -> r.getString("number")).toList();
        String url = url("/acts/" + act);
        queue.toUsrs(to, TgKind.ACT_PENDING, "act-pending:" + act + ":" + millis(at),
                lang -> TgText.actPending(lang, number, wagons, url));
    }

    /**
     * Маршрут рейса стал ждать отметки готовности ролей: сообщение каждой роли - своё (у планировщика вагонов - «ждёт
     * формирования»).
     *
     * @param roles роли, отметки которых маршрут рейса начал ждать
     * @param by    кто вызвал событие: создал маршрут рейса или отметил готовность
     * @param at    время события
     */
    public void tripReadyWait(long tripRoute, Collection<Long> roles, long by, OffsetDateTime at) throws Exception {
        if (roles.isEmpty()) {
            return;
        }
        DbRec rec = db.loadSqlRec(TgNotifySql.tripRoute(), Map.of("tripRoute", tripRoute));
        if (rec == null) {
            return;
        }
        String train = rec.getString("route_number");
        String route = rec.getString("name");
        OffsetDateTime departure = rec.getDateTimeTZ("planned_dt");
        String url = url("/trips?trip=" + rec.getLong("trip"));
        TgRules.Rule rule = TgRules.RULES.get(TgKind.TRIP_READY_WAIT);
        for (long role : roles) {
            Set<Long> to;
            if (role == RoleType.LNP) {
                // ЛНП - не узел, а ЛНП рейса
                to = new HashSet<>();
                if (rule != null && rule.roles().contains(RoleType.LNP)) {
                    to.addAll(chiefs(tripRoute));
                    to.remove(by);
                }
            } else {
                to = recipients(TgKind.TRIP_READY_WAIT, List.of(), rec.getLong("station"), Set.of(role), by);
            }
            boolean forming = role == RoleType.WAGON_PLANNER;
            queue.toUsrs(to, TgKind.TRIP_READY_WAIT, "trip-ready:" + tripRoute + ":" + role + ":" + millis(at),
                    lang -> TgText.tripReadyWait(lang, train, route, departure, forming, url));
        }
    }

    /**
     * Получатели по правилу вида ({@link TgRules}) без того, кто вызвал событие.
     *
     * @param persons    сотрудники события - для {@link TgRules.Scope#PERSON}
     * @param station    станция события - для {@link TgRules.Scope#NODE}; null - получателей нет
     * @param eventRoles роли события - для {@link TgRules.Scope#NODE}
     */
    private Set<Long> recipients(int kind, Collection<Long> persons, Long station, Set<Long> eventRoles, long by)
            throws Exception {
        TgRules.Rule rule = TgRules.RULES.get(kind);
        Set<Long> res = new HashSet<>();
        if (rule == null) {
            return res;
        }
        switch (rule.scope()) {
            case PERSON -> res.addAll(persons);
            case NODE -> res.addAll(nodeRoles(rule, station, eventRoles));
            case REQUEST_ACCEPT, REQUEST_NEW, TRIP_CHIEF -> throw new IllegalStateException(rule.scope() + " - в своём методе");
        }
        res.remove(by);
        return res;
    }

    /**
     * Сотрудники ролей события, которые есть в правиле, в узле станции.
     *
     * @param station станция; null - никого
     */
    private Set<Long> nodeRoles(TgRules.Rule rule, Long station, Set<Long> eventRoles) throws Exception {
        return rolesOf(rule, station == null ? List.of() : sectionService.staff(station), eventRoles);
    }

    /**
     * Сотрудники ролей события, которые есть в правиле, в узле участка.
     *
     * @param section участок; null - никого
     */
    private Set<Long> nodeRolesInSection(TgRules.Rule rule, Long section, Set<Long> eventRoles) throws Exception {
        return rolesOf(rule, section == null ? List.of() : sectionService.staffOfSection(section), eventRoles);
    }

    private Set<Long> rolesOf(TgRules.Rule rule, List<Long> staff, Set<Long> eventRoles) throws Exception {
        Set<Long> res = new HashSet<>();
        Set<Long> roles = new HashSet<>(eventRoles);
        roles.retainAll(rule.roles());
        if (!roles.isEmpty() && !staff.isEmpty()) {
            for (DbRec r : db.loadList("usr_role", Map.of("usr", staff, "role_type", List.copyOf(roles)))) {
                res.add(r.getLong("usr"));
            }
        }
        return res;
    }

    /** Проводники, отвечающие за вагон в маршруте рейса ({@link TgNotifySql#wagonConductors}). */
    private List<Long> wagonConductors(long tripRoute, long wagon) throws Exception {
        Map<String, Object> params = TripLayerSql.params();
        params.put("tripRoute", tripRoute);
        params.put("wagon", wagon);
        params.put("conductor", CrewDuty.CONDUCTOR);
        return db.loadSql(TgNotifySql.wagonConductors(), params).stream().map(r -> r.getLong("usr")).toList();
    }

    /** Действующий ЛНП рейса маршрута рейса tripRoute: строка бригады с должностью ЛНП, не закрытая. */
    private List<Long> chiefs(long tripRoute) throws Exception {
        return db.loadSql(TgNotifySql.chiefs(), Map.of("tripRoute", tripRoute, "lnp", CrewDuty.LNP)).stream()
                .map(r -> r.getLong("usr")).toList();
    }

    private String url(String path) {
        return appUrl.isEmpty() ? null : appUrl + path;
    }

    private static long millis(OffsetDateTime at) {
        return at.toInstant().toEpochMilli();
    }
}
