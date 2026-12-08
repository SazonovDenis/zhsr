package kz.zhsr.app.service.telegram;

import kz.zhsr.app.service.TripLayerSql;

/**
 * SQL {@link TgNotify}. Параметры - в описании каждого метода.
 */
final class TgNotifySql {

    private TgNotifySql() {
    }

    /**
     * Рейс для текста сообщения: planned_dt, train_number и name маршрута, station - станция отправления (первая
     * станция маршрута с остановкой; нет такой - пусто). Параметр trip.
     */
    static String trip() {
        return """
                select trip.planned_dt, route.train_number, route.name,
                       (select route_station.station
                        from route_station
                        where route_station.route = trip.route and route_station.have_stop
                        order by route_station.seq
                        limit 1) as station
                from trip
                join route on route.id = trip.route
                where trip.id = :trip
                """;
    }

    /**
     * Проводники, отвечающие за вагон в рейсе: журнал ответственных на рейс ({@link TripLayerSql#WHERE}) и
     * действующая должность проводника в бригаде рейса. Поле usr. Параметры: trip, wagon, conductor - должность
     * проводника, и {@link TripLayerSql#params}.
     */
    static String wagonConductors() {
        return """
                select distinct wagon_responsible_usr.usr
                from wagon_responsible
                join wagon_responsible_usr on wagon_responsible_usr.wagon_responsible = wagon_responsible.id
                join trip on trip.id = :trip
                where wagon_responsible.wagon = :wagon and %s
                  and exists (select 1 from trip_crew
                              where trip_crew.trip = trip.id and trip_crew.usr = wagon_responsible_usr.usr
                                and trip_crew.crew_duty_type = :conductor and trip_crew.dend is null)
                """.formatted(TripLayerSql.WHERE);
    }

    /** Фото заявки по времени съёмки: storage_key, не больше limit. Параметры: request, limit. */
    static String requestPhotos() {
        return """
                select repair_request_photo.storage_key
                from repair_request_photo
                where repair_request_photo.repair_request = :request
                order by repair_request_photo.created_dt, repair_request_photo.storage_key
                limit :limit
                """;
    }

    /** Номера вагонов акта (number) по порядку в акте. Параметр act. */
    static String actWagons() {
        return """
                select wagon.number
                from transfer_act_wagon
                join wagon on wagon.id = transfer_act_wagon.wagon
                where transfer_act_wagon.transfer_act = :act
                order by transfer_act_wagon.seq
                """;
    }
}
