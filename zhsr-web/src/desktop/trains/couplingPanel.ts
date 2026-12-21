import type { InjectionKey } from 'vue'

import type { Phrase } from '@/shared/trains/phrase'

/** Проблемы вагона списка экрана прицепки или отцепки: фразы без номера вагона. */
export interface WagonNotes {
  wagon: number
  number: string
  notes: Phrase[]
  /** блокеры: операцию выполнить нельзя — красным, перед предупреждениями; нет — пусто */
  blockers?: Phrase[]
  /** предварительные шаги перед основной операцией, по порядку: над проблемами вагона; нет — пусто */
  steps?: Phrase[]
  /** вагон уже в составе маршрута рейса окна: подробности — своей информационной панелью; не в составе — пусто */
  inTrain?: Phrase[]
  /** задать время предварительных шагов вагона («Указать время»); нельзя — нет */
  editSteps?: () => void
  /** есть предварительный шаг без времени: в панели шагов — красная строка, выполнить нельзя (блокер) */
  stepsUnset?: boolean
}

/** Панель под списком экрана прицепки или отцепки для ячеек таблицы (provide/inject CouplingFrame). */
export interface CouplingPanel {
  /** у вагона есть проблемы: в строке — ссылка «Проблемы» */
  has: (wagon: number) => boolean
  /** открыть панель проблем вагона */
  show: (wagon: number) => void
}

export const COUPLING_PANEL: InjectionKey<CouplingPanel> = Symbol('couplingPanel')
