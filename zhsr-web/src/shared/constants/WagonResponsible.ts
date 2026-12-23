/**
 * Слой журнала ответственных за вагон: значения wagon_responsible.kind. Таблицы справочника нет: константы — как
 * WagonResponsibleKind.java на сервере.
 */
export const WagonResponsibleKind = {
  /** План */
  PLAN: 1,
  /** Факт */
  FACT: 2,
} as const

/**
 * Стадия маршрута рейса, которой ждёт план ответственных: значения wagon_responsible.trip_point. Константы — как
 * WagonResponsibleTripPoint.java на сервере.
 */
export const WagonResponsibleTripPoint = {
  /** Отправление: план на маршрут рейса */
  DEPARTURE: 1,
  /** Прибытие: план после маршрута рейса */
  ARRIVAL: 2,
} as const
