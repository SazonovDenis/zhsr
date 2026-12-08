package kz.zhsr.app.service;

import kz.zhsr.app.auth.CurrentUser;
import kz.zhsr.core.constants.RoleType;
import kz.zhsr.core.constants.TripStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Видимость данных по ролям сотрудника: что сотрудник видит в списках вагонов, рейсов, маршрутов и неисправностей.
 * <p>
 * Настройка - карта {@link #BY_ROLE} «роль - область видимости». Сотрудник с несколькими ролями видит
 * объединение того, что открывает каждая роль. Роль, которой нет в карте, ничего не открывает.
 * <p>
 * Фильтр по депо приходит от фронта всегда как id депо или пусто. Роль с {@link Scope#OWN_DEPOT} подменяет его депо
 * сотрудника; роль с {@link Scope#ANY_DEPOT} оставляет как пришло (пусто - все депо).
 */
@Service
public class Visibility {

    /**
     * Область видимости роли.
     */
    public enum Scope {
        /**
         * Любое депо: фильтр по депо - как выбрал сотрудник, пусто - все депо.
         */
        ANY_DEPOT,
        /**
         * Только депо сотрудника, принудительно; депо нет - роль ничего не открывает.
         */
        OWN_DEPOT,
        /**
         * Только текущий рейс сотрудника: рейс, его маршрут и все вагоны его состава; рейса нет - ничего.
         */
        OWN_TRIP,
        /**
         * Список рейсов - все рейсы, в бригаде которых сотрудник записан начальником поезда. Маршрут и вагоны - как у
         * {@link #OWN_TRIP}: по текущему рейсу сотрудника.
         */
        OWN_LNP_TRIPS,
        /**
         * Текущий рейс сотрудника, если за ним закреплён вагон в этом рейсе: рейс, его маршрут и все вагоны его
         * состава; рейса нет или вагон не закреплён - ничего. Свои вагоны выбирает фронт по данным сотрудника.
         */
        OWN_WAGON
    }

    /**
     * Роль (role_type.id, константы RoleType) - область видимости. Правится здесь.
     */
    public static final Map<Long, Scope> BY_ROLE = Map.ofEntries(
            Map.entry(RoleType.ADMIN, Scope.ANY_DEPOT),
            Map.entry(RoleType.MANAGER, Scope.ANY_DEPOT),
            Map.entry(RoleType.WAGON_PLANNER, Scope.ANY_DEPOT),
            Map.entry(RoleType.CREW_PLANNER, Scope.ANY_DEPOT),
            Map.entry(RoleType.INSTRUCTOR, Scope.ANY_DEPOT),
            Map.entry(RoleType.SCHEDULER, Scope.ANY_DEPOT),
            Map.entry(RoleType.MEDIC, Scope.ANY_DEPOT),
            Map.entry(RoleType.OPERATOR, Scope.ANY_DEPOT),
            Map.entry(RoleType.MASTER, Scope.OWN_DEPOT),
            Map.entry(RoleType.RECEIVER, Scope.OWN_DEPOT),
            Map.entry(RoleType.EQUIPPER, Scope.OWN_DEPOT),
            Map.entry(RoleType.CLEANING, Scope.OWN_DEPOT),
            Map.entry(RoleType.LNP, Scope.OWN_LNP_TRIPS),
            Map.entry(RoleType.PEM, Scope.OWN_TRIP),
            Map.entry(RoleType.CONDUCTOR, Scope.OWN_WAGON)
    );

    /**
     * Что открыто сотруднику. Пустые части ничего не открывают; всё пусто - сотрудник не видит ничего.
     *
     * @param byDepot      открыты данные по депо
     * @param depot        депо для фильтра, если byDepot; null - все депо
     * @param trip         открыт текущий рейс сотрудника и его маршрут; null - нет
     * @param wagonTrips   рейсы, чей состав открыт целиком: текущий рейс trip и плановый рейс сотрудника, по которому
     *                     он выбирает вагон в заявке; пусто - нет
     * @param wagons       открыты эти вагоны; пусто - нет
     * @param trips        открытые рейсы сотрудника для списка рейсов: текущий и соседний (предыдущий или следующий),
     *                     если открыт текущий; пусто - нет
     * @param lnp          в списке рейсов открыты все рейсы, где этот сотрудник (usr.id) - начальник поезда; null - нет
     */
    public record Access(boolean byDepot, Long depot, Long trip, List<Long> wagonTrips, List<Long> wagons,
                         List<Long> trips, Long lnp) {
        public Access {
            wagonTrips = wagonTrips == null ? List.of() : List.copyOf(wagonTrips);
            wagons = wagons == null ? List.of() : List.copyOf(wagons);
            trips = trips == null ? List.of() : List.copyOf(trips);
        }
    }

    /**
     * Виден ли сотруднику поезд. Сейчас поезда видны всем: ограничений нет ни в списке поездов, ни на экране поезда.
     * Рейсы поезда видны тому, кому виден поезд, - для просмотра (TripService.requireReadable).
     */
    public boolean trainVisible(CurrentUser user, long train) {
        return true;
    }

    /**
     * @param user           сотрудник
     * @param requestedDepot депо из фильтра фронта; null - не указано
     */
    public Access access(CurrentUser user, Long requestedDepot) {
        boolean anyDepot = false;
        boolean ownDepot = false;
        boolean ownTrip = false;
        boolean ownWagon = false;
        boolean ownLnpTrips = false;
        for (CurrentUser.Role role : user.roles()) {
            Scope scope = BY_ROLE.get(role.id());
            if (scope == null) {
                continue;
            }
            switch (scope) {
                case ANY_DEPOT -> anyDepot = true;
                case OWN_DEPOT -> ownDepot = true;
                case OWN_TRIP -> ownTrip = true;
                case OWN_WAGON -> ownWagon = true;
                case OWN_LNP_TRIPS -> ownLnpTrips = true;
            }
        }

        boolean byDepot = anyDepot || (ownDepot && user.depot() != null);
        Long depot = anyDepot ? requestedDepot : user.depot();

        CurrentUser.Trip trip = user.trip();
        List<Long> wagons = ownWagon && trip != null ? trip.wagons() : List.of();
        // проводник без закреплённого вагона не видит и рейса
        boolean currentInList = trip != null && (ownTrip || !wagons.isEmpty());
        Long tripId = currentInList || (ownLnpTrips && trip != null) ? trip.id() : null;

        // соседний рейс (предыдущий или следующий) виден так же, как текущий: его можно открыть на телефоне
        List<Long> trips = new ArrayList<>();
        if (currentInList) {
            trips.add(trip.id());
            if (user.otherTrip() != null) {
                trips.add(user.otherTrip().id());
            }
        }
        // проводник видит весь состав своего рейса, как ЛНП
        List<Long> wagonTrips = new ArrayList<>();
        if (tripId != null) {
            wagonTrips.add(tripId);
        }
        // плановый рейс (текущий или соседний), пока текущий не выполняется: его состав виден так же, как текущего
        // рейса, - по нему сотрудник выбирает вагон в заявке до отметки отправления
        if (trip == null || trip.state() != TripStatus.IN_PROGRESS) {
            for (CurrentUser.Trip t : new CurrentUser.Trip[]{trip, user.otherTrip()}) {
                if (t != null && t.state() == TripStatus.PLANNED && !wagonTrips.contains(t.id())
                        && (ownTrip || ownLnpTrips || (ownWagon && !t.wagons().isEmpty()))) {
                    wagonTrips.add(t.id());
                    if (ownWagon) {
                        wagons = new ArrayList<>(wagons);
                        wagons.addAll(t.wagons());
                    }
                }
            }
        }
        return new Access(byDepot, byDepot ? depot : null, tripId, wagonTrips, wagons, trips,
                ownLnpTrips ? user.id() : null);
    }

}
