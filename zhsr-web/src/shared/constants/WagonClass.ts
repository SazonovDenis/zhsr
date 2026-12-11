/**
 * Класс вагона: значения wagon.wagon_class. Таблицы справочника нет: константы - как WagonClass.java на сервере.
 */
export const WagonClass = {
  /** Обычный вагон - по умолчанию */
  ORDINARY: 1,
  /** Фирменный вагон */
  PREMIUM: 2,
} as const

/** Записи справочника WagonClass для DictManager. */
export const WAGON_CLASS_RECORDS = [
  { id: WagonClass.ORDINARY, text: 'Обычный' },
  { id: WagonClass.PREMIUM, text: 'Фирменный' },
]
