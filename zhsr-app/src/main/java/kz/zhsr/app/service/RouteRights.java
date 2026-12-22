package kz.zhsr.app.service;

/**
 * Права сотрудника на состав маршрута рейса (doc/tz.checks.md).
 *
 * @param plan менять состав планом: планировщик вагонов, в пути - ещё ЛНП рейса
 * @param fact менять состав фактом: планировщик вагонов, в пути - ещё ЛНП рейса и мастер депо станции маршрута
 * @param mark отметить выполнение плана: планировщик вагонов и ЛНП рейса, в пути - ещё мастер депо станции маршрута
 */
record RouteRights(boolean plan, boolean fact, boolean mark) {

    /**
     * @param planner    планировщик вагонов или администратор
     * @param chief      ЛНП рейса
     * @param master     мастер депо участка, через станцию которого идёт маршрут рейса
     * @param inProgress маршрут рейса в пути
     */
    static RouteRights of(boolean planner, boolean chief, boolean master, boolean inProgress) {
        return new RouteRights(planner || inProgress && chief, planner || inProgress && (chief || master),
                planner || chief || inProgress && master);
    }
}
