/** Слой справочника категорий — category_type.kind (константы CategoryKind в коде сервера). */
export const CategoryKind = {
  /** категория проводника */
  CONDUCTOR: 1,
  /** категория ЛНП */
  LNP: 2,
} as const

/** Записи словаря CategoryKind для DictManager. */
export const CATEGORY_KIND_RECORDS = [
  { id: CategoryKind.CONDUCTOR, text: 'Проводник' },
  { id: CategoryKind.LNP, text: 'ЛНП' },
]

export type CategoryKindValue = (typeof CategoryKind)[keyof typeof CategoryKind]
