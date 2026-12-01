import type { InjectionKey } from 'vue'

/** Перестановка вагона и его номер в строке окна «Порядок и нумерация вагонов» (provide/inject). */
export interface TrainWagonSeqMove {
  /** на одну позицию: step -1 — вверх, 1 — вниз */
  move: (wagon: number, step: -1 | 1) => void
  /** сдвинуть в эту сторону можно */
  canMove: (wagon: number, step: -1 | 1) => boolean
  /** задать номер вагона в поезде; null — номер стёрт: вагон получает номер по порядку */
  setNum: (wagon: number, num: number | null) => void
  /** номер вагона задан ещё и другому вагону */
  isBusy: (wagon: number) => boolean
}

export const TRAIN_WAGON_SEQ_MOVE: InjectionKey<TrainWagonSeqMove> = Symbol('trainWagonSeqMove')
