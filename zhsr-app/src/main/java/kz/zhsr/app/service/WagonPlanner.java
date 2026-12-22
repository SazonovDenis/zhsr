package kz.zhsr.app.service;

import kz.zhsr.app.constants.WagonLocationCause;
import kz.zhsr.app.dto.wagon.TransferPlace;
import kz.zhsr.core.constants.LocationType;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;

/**
 * Применяет операции к {@link WagonModel} в памяти: добавляет событие в цепочку вагона или убирает его. Пребывания в
 * маршрутах рейса и расположение по планам модель выводит из цепочки сама.
 */
final class WagonPlanner {

    private WagonPlanner() {
    }

    /**
     * Прицепка, отцепка или передача вагона.
     *
     * @param cause        WagonLocationCause.ATTACH, DETACH или TRANSFER
     * @param dt           время; null - не задано
     * @param tripRoute    прицепка и отцепка: маршрут рейса
     * @param routeStation прицепка и отцепка: станция маршрута (route_station)
     * @param from         передача: откуда
     * @param to           передача: куда
     * @param plan         исправляемый или отмечаемый план; null - новая запись
     * @param num          прицепка: номер в составе; null - по порядку
     * @param withProperty передача: с имуществом; null - не указано
     */
    record Operation(long wagon, int cause, boolean fact, OffsetDateTime dt, Long tripRoute, Long routeStation,
                     TransferPlace from, TransferPlace to, Long plan, Integer num, Boolean withProperty) {

        /** Прицепка или отцепка. */
        static Operation change(int cause, long wagon, boolean fact, OffsetDateTime dt, Long tripRoute,
                                Long routeStation, Long plan, Integer num) {
            return new Operation(wagon, cause, fact, dt, tripRoute, routeStation, null, null, plan, num, null);
        }

        static Operation transfer(long wagon, boolean fact, OffsetDateTime dt, TransferPlace from, TransferPlace to,
                                  Long plan, Boolean withProperty) {
            return new Operation(wagon, WagonLocationCause.TRANSFER, fact, dt, null, null, from, to, plan, null,
                    withProperty);
        }

        /** Отметка выполнения плана. */
        boolean mark() {
            return fact && plan != null;
        }
    }

    /**
     * План, который отрабатывает или заменяет операция: указанный в ней, а у факта без плана - первый по времени
     * ожидающий план вагона того же вида, того же маршрута рейса (у передачи - с теми же «откуда» и «куда») не позже
     * факта; нет - null.
     */
    static WagonModel.Event planOf(WagonModel m, Operation op) {
        for (WagonModel.Event e : m.wagon(op.wagon()).plans(op.cause())) {
            boolean same = op.plan() != null || !op.fact() ? Objects.equals(op.plan(), e.id()) && op.plan() != null
                    : !e.dt().isAfter(op.dt()) && Objects.equals(e.tripRoute(), op.tripRoute())
                    && Objects.equals(e.from(), op.from()) && Objects.equals(e.to(), op.to());
            if (same) {
                return e;
            }
        }
        return null;
    }

    /** Применить операцию с заданным временем. */
    static void apply(WagonModel m, Operation op) {
        WagonModel.Wagon w = m.wagon(op.wagon());
        WagonModel.Event plan = planOf(m, op);
        if (plan != null) {
            w.plans.remove(plan);
        }
        boolean transfer = op.cause() == WagonLocationCause.TRANSFER;
        WagonModel.Route route = transfer ? null : m.routes.get(op.tripRoute());
        WagonModel.Stop stop = route == null ? null : route.stop(op.routeStation());
        Long station = stop == null ? null : stop.station();
        // до отправления прицепка и отцепка расположение вагона не меняют
        boolean moved = op.fact() && (transfer || route != null && route.inProgress());
        WagonModel.Event event = new WagonModel.Event(op.fact() ? null : op.plan(), m.nextOrder(), op.cause(),
                op.fact(), op.dt(), op.tripRoute(), op.routeStation(), station, op.from(), op.to(),
                plan == null ? null : plan.id(), moved);
        (op.fact() ? w.facts : w.plans).add(event);
        if (moved) {
            if (transfer) {
                move(w, op.dt(), op.to().locationType(), WagonModel.placeId(op.to()));
            } else if (op.cause() == WagonLocationCause.ATTACH) {
                move(w, op.dt(), LocationType.TRIP, op.tripRoute());
            } else {
                move(w, op.dt(), LocationType.STATION, station);
            }
        }
        w.changed();
    }

    /** Вагон с момента dt в новом расположении. */
    private static void move(WagonModel.Wagon w, OffsetDateTime dt, long type, Long place) {
        WagonModel.Location last = w.location();
        if (last != null) {
            w.locations.set(w.locations.size() - 1, new WagonModel.Location(last.dbeg(), dt, last.type(),
                    last.place()));
        }
        w.locations.add(new WagonModel.Location(dt, null, type, place));
    }

    /** Убрать ожидающий план вида cause. */
    static void removePlan(WagonModel.Wagon w, int cause, long id) {
        w.plans.removeIf(e -> e.is(cause) && Objects.equals(e.id(), id));
        w.changed();
    }

    /** Добавить ожидающий план: возврат отменённого или отработанного. */
    static void addPlan(WagonModel.Wagon w, WagonModel.Event plan) {
        w.plans.add(new WagonModel.Event(plan.id(), plan.order(), plan.cause(), false, plan.dt(), plan.tripRoute(),
                plan.routeStation(), plan.station(), plan.from(), plan.to(), null, false));
        w.changed();
    }

    /**
     * Удалить факт вида cause: вагон возвращается в прежнее расположение.
     *
     * @param plan отработанный фактом план, который снова ожидает; null - факт без плана
     */
    static void removeFact(WagonModel.Wagon w, int cause, long id, WagonModel.Event plan) {
        List<WagonModel.Event> found = w.facts.stream()
                .filter(e -> e.is(cause) && Objects.equals(e.id(), id)).toList();
        for (WagonModel.Event fact : found) {
            w.facts.remove(fact);
            if (fact.moved() && w.locations.size() > 1) {
                w.locations.remove(w.locations.size() - 1);
                WagonModel.Location last = w.location();
                w.locations.set(w.locations.size() - 1, new WagonModel.Location(last.dbeg(), null, last.type(),
                        last.place()));
            }
        }
        w.changed();
        if (plan != null) {
            addPlan(w, plan);
        }
    }
}
