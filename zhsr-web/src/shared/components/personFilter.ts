/** Категория сотрудника в фильтре: все, только старшие, только не старшие. */
export type PersonCategory = 'all' | 'senior' | 'other'

/** Фильтр списка сотрудников в памяти: поиск по ФИО и роли, категория «старший». */
export interface PersonFilterValue {
  query: string
  category: PersonCategory
}

/** Пустой фильтр: все сотрудники. */
export function emptyPersonFilter(): PersonFilterValue {
  return { query: '', category: 'all' }
}

/**
 * Проходит ли сотрудник фильтр. name — ФИО, duty — роли и прочие подписи строки (по ним тоже ищется), senior —
 * категория «старший». Поиск — без учёта регистра, каждое слово запроса должно найтись в ФИО или в подписях.
 */
export function personMatches(
  filter: PersonFilterValue,
  person: { name: string; duty?: string; senior?: boolean },
): boolean {
  if (filter.category === 'senior' && !person.senior) return false
  if (filter.category === 'other' && person.senior) return false
  const words = filter.query.trim().toLowerCase().split(/\s+/).filter(Boolean)
  if (words.length === 0) return true
  const text = `${person.name} ${person.duty ?? ''}`.toLowerCase()
  return words.every((w) => text.includes(w))
}
