import type { InjectionKey } from 'vue'

/** Отметки таблицы CheckList — для ячейки с галочкой (provide/inject). */
export interface CheckListMarks {
  isChecked: (id: number) => boolean
  isDisabled: () => boolean
  toggle: (id: number) => void
}

export const CHECK_LIST: InjectionKey<CheckListMarks> = Symbol('checkList')
