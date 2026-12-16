import type { InjectionKey, Ref } from 'vue'

/**
 * Выбор вагонов передачи — общий для страницы акта и ячейки «Передача» / «Приём» в таблице вагонов:
 * номер вагона → передаётся с имуществом. Вагон без записи не отмечен.
 */
export interface TransferChoice {
  chosen: Ref<Record<string, boolean>>
  /** вносят план: вагон, который ждёт приёма по другому акту, тоже можно запланировать */
  readonly plan: boolean
  /** отметить вагон с имуществом или без; null — снять отметку */
  set(number: string, withProperty: boolean | null): void
}

export const TRANSFER_CHOICE: InjectionKey<TransferChoice> = Symbol('transferChoice')

/** Отметка вагонов показанного акта: над отмеченными выполняются действия. */
export interface TransferPick {
  /** вагон (id) отмечен */
  isPicked(wagon: number): boolean
  toggle(wagon: number): void
}

export const TRANSFER_PICK: InjectionKey<TransferPick> = Symbol('transferPick')
