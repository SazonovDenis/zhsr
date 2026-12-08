import type { Ref } from 'vue'
import { isRef, ref, watch } from 'vue'
import { useRoute } from 'vue-router'

import type { RowKey } from '@/shared/components/table/types'

// выбранная строка списка по адресу страницы — в памяти, пока открыто приложение (не в хранилище браузера)
const kept = new Map<string, RowKey | null>()
// фильтры и сортировка списка по адресу страницы и имени — копией JSON, там же в памяти
const keptStates = new Map<string, string>()

/**
 * Выбранная строка списка, которая остаётся при возврате на страницу из экрана функции (кнопкой «назад», Esc, назад
 * браузера), пока приложение открыто. Переход пунктом левого меню выбор забывает (forgetKeptSelection). Ключ — адрес
 * страницы без параметров (у списка шаблона — с его id).
 *
 * @param initial выбор, заданный переходом (например, ?id= в адресе), — сильнее запомненного; null — запомненный
 */
export function useKeptSelection(initial: RowKey | null = null): Ref<RowKey | null> {
  const key = useRoute().path
  const selected = ref<RowKey | null>(initial ?? kept.get(key) ?? null)
  watch(selected, (id) => kept.set(key, id), { immediate: true })
  return selected
}

/**
 * Фильтр (reactive) или иное состояние списка (ref): сортировка, переключатели. Остаётся в точности при возврате на
 * страницу из экрана функции, как выбранная строка (useKeptSelection): запомненное значение подставляется сразу при
 * вызове. Вызывать до наблюдателей, которые реагируют на изменение состояния, и до разбора перехода из адреса
 * (?…): переход сильнее запомненного. Переход пунктом левого меню состояние забывает (forgetKeptSelection).
 *
 * @param name имя состояния на странице: у страницы их может быть несколько
 */
export function useKeptState(name: string, state: Ref<unknown> | object): void {
  const key = `${useRoute().path}#${name}`
  const saved = keptStates.get(key)
  if (saved !== undefined) {
    const value: unknown = JSON.parse(saved)
    if (isRef(state)) state.value = value
    else Object.assign(state, value)
  }
  watch(
    () => JSON.stringify(isRef(state) ? state.value : state),
    (json) => keptStates.set(key, json),
    { immediate: true },
  )
}

/** Забыть выбранные строки и фильтры всех списков: переход пунктом левого меню открывает раздел без выбора. */
export function forgetKeptSelection() {
  kept.clear()
  keptStates.clear()
}
