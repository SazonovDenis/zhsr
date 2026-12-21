package kz.zhsr.app.service.ref;

/**
 * SQL вагонов поезда.
 */
public final class TrainRefSql {

    private TrainRefSql() {
    }

    /**
     * Вагоны поездов :trains сейчас по факту (train_wagon слоя :fact), по порядку последнего маршрута рейса: позиция
     * вагона в его последней записи участия в маршруте рейса по факту; вагон без такой записи - в конце, по номеру.
     * Поля: train, wagon, number.
     */
    public static String wagons() {
        return """
                select train_wagon.train, train_wagon.wagon, wagon.number
                from train_wagon
                join wagon on wagon.id = train_wagon.wagon
                where train_wagon.train = any(:trains) and train_wagon.kind = :fact and train_wagon.dend is null
                order by train_wagon.train,
                         (select trip_route_wagon.seq
                          from trip_route_wagon
                          where trip_route_wagon.wagon = train_wagon.wagon and trip_route_wagon.kind = :fact
                          order by trip_route_wagon.dbeg desc
                          limit 1) nulls last,
                         wagon.number
                """;
    }

}
