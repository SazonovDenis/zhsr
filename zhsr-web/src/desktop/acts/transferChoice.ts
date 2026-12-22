import type { InjectionKey, Ref } from 'vue'

import type { WagonNotes } from '../trains/couplingPanel'

/**
 * Выбор вагонов передачи — общий для страницы акта и ячеек таблицы вагонов:
 * номер вагона → передаётся с имуществом. Вагон без записи не отмечен.
 */
export interface TransferChoice {
  chosen: Ref<Record<string, boolean>>
  /** вносят план: вагон, который ждёт приёма по другому акту, тоже можно запланировать */
  readonly plan: boolean
  /** отметить вагон с имуществом или без; null — снять отметку */
  set(number: string, withProperty: boolean | null): void
  /** блокеры и конфликты планов вагона (id), если его передать */
  notesOf(wagon: number): WagonNotes | undefined
}

export const TRANSFER_CHOICE: InjectionKey<TransferChoice> = Symbol('transferChoice')

/** Отметка вагонов показанного акта: над отмеченными выполняются действия. */
export interface TransferPick {
  /** вагон (id) отмечен */
  isPicked(wagon: number): boolean
  toggle(wagon: number): void
}

export const TRANSFER_PICK: InjectionKey<TransferPick> = Symbol('transferPick')
