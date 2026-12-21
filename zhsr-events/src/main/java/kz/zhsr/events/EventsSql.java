package kz.zhsr.events;

/**
 * SQL рассыльщика: бот ({@link TgBotService}), отправка очереди ({@link TgDispatcher}), уведомления пассажирам
 * ({@link TripDepartedJob}). Параметры - в описании каждого метода.
 */
final class EventsSql {

    private EventsSql() {
    }

    /**
     * Маршрут рейса для подписки пассажира: trip_status_type, departed_dt, route_number и name маршрута, departure -
     * фактическое или плановое отправление. Параметр tripRoute.
     */
    static String tripRoute() {
        return """
                select trip_route.trip_status_type, trip_route.departed_dt, route.route_number, route.name,
                       coalesce(trip_route.departed_dt, trip_route.planned_dt) as departure
                from trip_route
                join route on route.id = trip_route.route
                where trip_route.id = :tripRoute
                """;
    }

    /** Подписать чат на маршрут рейса; подписан уже - ничего не делать. Параметры: tgChat, tripRoute, wagon. */
    static String subscribe() {
        return """
                insert into tg_trip_route_subscription (tg_chat, trip_route, wagon)
                values (:tgChat, :tripRoute, :wagon)
                on conflict (tg_chat, trip_route) do nothing
                """;
    }

    /**
     * Сообщения, которые пора отправить: без итога, наступило next_try_dt; по времени попытки. Поля: id, text,
     * photos (массив JSON строкой; пусто - без фото), created_dt, attempt_count, tg_chat, chat_id. Параметр limit.
     */
    static String due() {
        return """
                select tg_message.id, tg_message.text, cast(tg_message.photos as text) as photos,
                       tg_message.created_dt, tg_message.attempt_count,
                       tg_message.tg_chat, tg_chat.chat_id
                from tg_message
                join tg_chat on tg_chat.id = tg_message.tg_chat
                where tg_message.sent_dt is null and tg_message.failed_dt is null and tg_message.next_try_dt <= now()
                order by tg_message.next_try_dt, tg_message.id
                limit :limit
                """;
    }

    /**
     * Пассажиры, которым пора сообщить об отправлении маршрута рейса: подписка на маршрут рейса, отправленный не
     * раньше since, в действующем чате, сообщения об отправлении в чате ещё нет. Поля: tg_chat, lang (в чате
     * сотрудника - язык приложения сотрудника, иначе - язык Telegram), trip_route, departed_dt, route_number, name
     * (маршрута), number (вагона; подписка с табло - пусто). Параметры: since, keyPrefix - начало ключа события.
     */
    static String departedSubscriptions() {
        return """
                select tg_trip_route_subscription.tg_chat, coalesce(usr.lang, tg_chat.lang) as lang,
                       tg_trip_route_subscription.trip_route, trip_route.departed_dt,
                       route.route_number, route.name, wagon.number
                from tg_trip_route_subscription
                join tg_chat on tg_chat.id = tg_trip_route_subscription.tg_chat
                left join usr on usr.id = tg_chat.usr
                join trip_route on trip_route.id = tg_trip_route_subscription.trip_route
                join route on route.id = trip_route.route
                left join wagon on wagon.id = tg_trip_route_subscription.wagon
                where trip_route.departed_dt is not null and trip_route.departed_dt >= :since and not tg_chat.disabled
                  and not exists (select 1 from tg_message
                                  where tg_message.tg_chat = tg_trip_route_subscription.tg_chat
                                    and tg_message.dedup_key = :keyPrefix || tg_trip_route_subscription.trip_route)
                order by trip_route.departed_dt
                """;
    }
}
