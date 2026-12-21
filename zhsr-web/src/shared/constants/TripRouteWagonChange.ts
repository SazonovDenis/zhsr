/**
 * Журнал состава и участие вагона в составе маршрута рейса: значения trip_route_wagon_change_item.change_type,
 * trip_route_wagon_change.kind и plan_status, trip_route_wagon.kind и train_wagon.kind. Таблиц справочника нет:
 * константы — как TripRouteWagonChangeType.java, TripRouteWagonKind.java и TripRouteWagonPlanStatus.java на сервере.
 */
export const TripRouteWagonChangeType = {
  /** Прицепка: вагон входит в состав маршрута рейса и в поезд — на станции отправления или в пути */
  ATTACH: 1,
  /** Отцепка: вагон выходит из состава маршрута рейса и из поезда; вне рейса — только из поезда */
  DETACH: 2,
  /** Порядок и нумерация: вагонам состава задаются позиции и номера */
  SEQ_NUM: 3,
} as const

export const TripRouteWagonKind = {
  /** План: у журнала — запланированная прицепка или отцепка; у участия — ожидаемый состав */
  PLAN: 1,
  /** Факт: у журнала — прицепка или отцепка, которая состоялась; у участия — история состава */
  FACT: 2,
} as const

export const TripRouteWagonPlanStatus = {
  /** Ожидает: факт по плану ещё не отмечен */
  WAITING: 1,
  /** Отработан: отмечен факт по плану */
  DONE: 2,
  /** Отменён: план не состоялся */
  CANCELLED: 3,
} as const
