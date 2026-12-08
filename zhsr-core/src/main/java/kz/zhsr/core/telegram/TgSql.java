package kz.zhsr.core.telegram;

/**
 * SQL очереди сообщений в Telegram ({@link TgQueue}). Параметры - в описании каждого метода.
 */
final class TgSql {

    private TgSql() {
    }

    /**
     * Поставить сообщение в очередь; это событие уже в очереди чата (tg_chat и dedup_key) - ничего не делать.
     * Параметры: tgChat, kind, text, dedupKey, photos - массив JSON ключей файлов строкой; null - без фото.
     */
    static String insertMessage() {
        return """
                insert into tg_message (tg_chat, kind, text, dedup_key, photos)
                values (:tgChat, :kind, :text, :dedupKey, cast(:photos as jsonb))
                on conflict (tg_chat, dedup_key) do nothing
                """;
    }

    /**
     * Действующие чаты сотрудников: id чата и язык сотрудника (usr.lang, пусто - ru). Параметры: usrs, ru.
     */
    static String usrChats() {
        return """
                select tg_chat.id, tg_chat.usr, coalesce(usr.lang, :ru) as lang
                from tg_chat
                join usr on usr.id = tg_chat.usr
                where tg_chat.usr = any(:usrs) and not tg_chat.disabled and not usr.disabled
                """;
    }
}
