/**
 * Передача вагона (transfer_wagon): значения kind и plan_status. Таблиц справочника нет: константы — как
 * TransferKind.java и TransferPlanStatus.java на сервере.
 */
export const TransferKind = {
  PLAN: 1,
  FACT: 2,
} as const

export const TransferPlanStatus = {
  /** Ожидает: принятого факта по плану ещё нет */
  WAITING: 1,
  /** Отработан: факт по плану принят */
  DONE: 2,
  /** Отменён: план не состоялся */
  CANCELLED: 3,
} as const
