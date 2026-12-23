package kz.zhsr.app.service;

import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.constants.LogActionType;
import kz.zhsr.app.constants.LogChangeType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * История действий: кто, когда и что сделал с маршрутами рейса, записями журнала состава и журнала ответственных.
 * Действие (log_action) - одна транзакция: все записи, которые она изменила, относятся к одному действию. Поэтому по
 * истории видно, какие планы отменены вместе с маршрутом рейса, а какие - отдельно.
 * <p>
 * Вид действия задаёт метод, с которого началась транзакция ({@link #start}): первый вызов решает, вложенные не меняют.
 * Действие записывается с первой изменённой записью; ничего не изменилось - действия нет. Запись в действии одна:
 * несколько изменений складываются ({@link #merge}). С таблицами log_* работает {@link ActionLogDao}.
 */
@Service
public class ActionLog {

    static final String TRIP_ROUTE = "trip_route";
    static final String WAGON_CHANGE = "trip_route_wagon_change";
    static final String RESPONSIBLE = "wagon_responsible";

    /**
     * Кто и когда изменил запись.
     *
     * @param action действие (log_action.id)
     */
    record Author(long action, long usr, OffsetDateTime dt) {
    }

    /** Строка log_<таблица>: id и вид изменения. */
    private record Item(long id, int changeType) {
    }

    /** Действие текущей транзакции. */
    private static final class Action {
        Integer type;
        Long id;
        String comment;
        final Map<String, Item> items = new HashMap<>();
    }

    private final ActionLogDao dao;
    private final CurrentUserService currentUserService;

    public ActionLog(ActionLogDao dao, CurrentUserService currentUserService) {
        this.dao = dao;
        this.currentUserService = currentUserService;
    }

    // --- запись

    /** Вид действия транзакции - LogActionType; уже задан - не меняется. */
    void start(int actionType) {
        Action action = current();
        if (action.type == null) {
            action.type = actionType;
        }
    }

    /**
     * Запись id таблицы table изменена.
     *
     * @param table      TRIP_ROUTE, WAGON_CHANGE или RESPONSIBLE
     * @param changeType LogChangeType
     */
    void add(String table, long id, int changeType) throws Exception {
        Action action = current();
        String key = table + ":" + id;
        Item item = action.items.get(key);
        if (item == null) {
            action.items.put(key, new Item(dao.insertItem(table, save(action), id, changeType), changeType));
            return;
        }
        int merged = merge(item.changeType(), changeType);
        if (merged != item.changeType()) {
            dao.updateItem(table, item.id(), merged);
            action.items.put(key, new Item(item.id(), merged));
        }
    }

    /** Запись удалена: её строки истории удаляются вместе с ней, в действии остаётся описание what. */
    void deleted(String what) throws Exception {
        Action action = current();
        action.comment = action.comment == null ? what : action.comment + "; " + what;
        if (action.id == null) {
            save(action);
        } else {
            dao.updateComment(action.id, action.comment);
        }
    }

    /**
     * Итог двух изменений записи в одном действии: созданная остаётся созданной; отменённая и возвращённая (правка плана
     * отменяет его на время проверок) - изменена; иначе - последнее, а «изменена» прежнее не заменяет.
     */
    private static int merge(int was, int now) {
        if (was == LogChangeType.CREATED || now == LogChangeType.CHANGED) {
            return was;
        }
        return was == LogChangeType.CANCELLED && now == LogChangeType.RESTORED ? LogChangeType.CHANGED : now;
    }

    private long save(Action action) throws Exception {
        if (action.id == null) {
            action.id = dao.insertAction(currentUserService.get().id(), OffsetDateTime.now(),
                    action.type == null ? LogActionType.OTHER : action.type, action.comment);
        }
        return action.id;
    }

    /** Действие текущей транзакции; вне транзакции - каждый раз новое. */
    private Action current() {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return new Action();
        }
        Action action = (Action) TransactionSynchronizationManager.getResource(this);
        if (action != null) {
            return action;
        }
        Action created = new Action();
        TransactionSynchronizationManager.bindResource(this, created);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void suspend() {
                TransactionSynchronizationManager.unbindResourceIfPossible(ActionLog.this);
            }

            @Override
            public void resume() {
                TransactionSynchronizationManager.bindResource(ActionLog.this, created);
            }

            @Override
            public void afterCompletion(int status) {
                TransactionSynchronizationManager.unbindResourceIfPossible(ActionLog.this);
            }
        });
        return created;
    }

    // --- чтение

    /**
     * Кто и когда последним сделал с записями изменение вида changeType.
     *
     * @return запись - автор; в истории нет - записи нет
     */
    Map<Long, Author> authors(String table, Collection<Long> ids, int changeType) throws Exception {
        return dao.authors(table, ids, changeType);
    }

    /** Кто, когда и каким действием отменил маршрут рейса; в истории нет - null. */
    Author tripRouteCancellation(long tripRoute) throws Exception {
        return authors(TRIP_ROUTE, List.of(tripRoute), LogChangeType.CANCELLED).get(tripRoute);
    }

    /** Записи таблицы table, с которыми действие action сделало изменение вида changeType. */
    List<Long> records(String table, long action, int changeType) throws Exception {
        return dao.records(table, action, changeType);
    }
}
