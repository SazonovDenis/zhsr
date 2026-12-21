package kz.zhsr.app.service;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Пробное выполнение операции: в своей транзакции, которая всегда откатывается. Отказ операции - то, что пользователь
 * увидел бы при сохранении: так окно показывает блокеры теми же проверками, что у сохранения, без их повтора.
 */
@Component
public class DryRun {

    /** Операция, которая может отказать. */
    @FunctionalInterface
    public interface Action {
        void run() throws Exception;
    }

    private final TransactionTemplate template;

    public DryRun(PlatformTransactionManager transactionManager) {
        template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Выполнить action и откатить; отказ - сообщение для пользователя, выполнилось - null. */
    public Msg refusal(Action action) {
        return template.execute(status -> {
            status.setRollbackOnly();
            try {
                action.run();
                return null;
            } catch (ApiException e) {
                return e.getMsg();
            } catch (Exception e) {
                Exception translated = DbErrors.translate(e);
                if (translated instanceof ApiException api) {
                    return api.getMsg();
                }
                throw new IllegalStateException(e);
            }
        });
    }
}
