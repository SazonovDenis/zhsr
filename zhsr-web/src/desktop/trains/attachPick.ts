import type { InjectionKey } from 'vue'

import type { WagonRow } from '@/api/wagons'
import type { Phrase } from '@/shared/trains/phrase'
import type { WagonFit } from '../trips/wagonPick'
import type { AttachPlan } from './attachSteps'

/** Как вагон подходит для прицепки: к причинам выбора добавлена занятость в поезде. */
export interface AttachFit extends WagonFit {
  /** «Уже в поезде» (переведено) — вагон не выбирается; пусто — можно */
  busy: string
  /** предупреждения вагона фразами без номера */
  notes: Phrase[]
  /** блокеры: операцию выполнить нельзя — фразами без номера */
  blockers: Phrase[]
  /** блокеры, из-за которых вагон нельзя отметить (замок); «Нужны предварительные шаги» отметке не мешает */
  locks: Phrase[]
}

/** Состояние выбора вагонов окна «Прицепить вагоны» для ячеек таблицы (provide/inject). */
export interface AttachPick {
  isPicked: (row: WagonRow) => boolean
  toggle: (row: WagonRow) => void
  /** номер в поезде, с которым прицепят отмеченный вагон; не отмечен — undefined */
  numOf: (row: WagonRow) => number | undefined
  /** задать номер отмеченного вагона; null — номер стёрт: номер по порядку */
  setNum: (row: WagonRow, num: number | null) => void
  /** номер отмеченного вагона занят: в поезде или другим отмеченным */
  isBusyNum: (row: WagonRow) => boolean
  fit: (row: WagonRow) => AttachFit
  /** операции вагона: формирующие перед прицепкой и прицепка */
  planOf: (row: WagonRow) => AttachPlan
}

export const ATTACH_PICK: InjectionKey<AttachPick> = Symbol('attachPick')
