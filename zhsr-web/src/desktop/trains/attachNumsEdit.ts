import type { InjectionKey } from 'vue'

import type { WagonRow } from '@/api/wagons'

/** Поле номера в диалоге нумерации прицепляемых вагонов (AttachNumsDialog): ячейка CellAttachNumInput. */
export interface AttachNumsEdit {
  /** номер вагона: заданный или по порядку */
  numOf: (row: WagonRow) => number
  /** номер задан вручную */
  isChosen: (row: WagonRow) => boolean
  /** номер занят: в составе или у другого вагона */
  isBusy: (row: WagonRow) => boolean
  /** задать номер; null — по порядку */
  setNum: (row: WagonRow, num: number | null) => void
  /** поменять номер с вагоном выше (-1) или ниже (1) по номеру; крайнего — нельзя */
  canMove: (row: WagonRow, dir: -1 | 1) => boolean
  move: (row: WagonRow, dir: -1 | 1) => void
}

export const ATTACH_NUMS_EDIT: InjectionKey<AttachNumsEdit> = Symbol('attachNumsEdit')
