import { computed, ref } from 'vue'

import type { ChangeWhere } from './changeWhere'

/** План в рейсе на станции отправления: рейс плана выбран, и остановка — первая. */
function isPlanAtDeparture(where: ChangeWhere): boolean {
  return where.state.mode === 'plan' && where.state.trip !== null && where.stopChoices[0]?.id === where.state.stop
}

/**
 * Ответственные на экранах прицепки и отцепки. Выбирают их у факта в рейсе в статусе «выполняется» и у
 * плана в рейсе на любой остановке. Никого не отметили — у факта ответственных нет, у плана они не выбраны. У плана прицепки на станции отправления выбор — это план на рейс, и
 * выбирают только из бригады; у остальных планов выбранные становятся ответственными при отметке выполнения. У плана и
 * факта вне рейса ответственных нет.
 *
 * @param where  поля «как и где» экрана; пока не созданы — undefined
 * @param attach прицепка, иначе отцепка
 */
export function useCouplingResponsible(where: () => ChangeWhere | null | undefined, attach: boolean) {
  const choice = ref<number[]>([])
  const plan = computed(() => where()?.state.mode === 'plan')
  /** Почему ответственных не выбирают — на русском; пусто — выбирают. */
  const reason = computed(() => {
    const w = where()
    const outside = 'Прицепка и отцепка вне рейса не меняют ответственных за вагоны'
    if (!w) return outside
    if (!plan.value) return w.live ? '' : outside
    return w.state.trip === null ? outside : ''
  })
  /** Выбирают только из бригады: прицепка на станции отправления — план на рейс. */
  const crewOnly = computed(() => {
    const w = where()
    return attach && !!w && isPlanAtDeparture(w)
  })
  /** Что сказать о выборе ответственных в пояснении экрана — на русском; не выбирают — пусто. */
  const note = computed(() => {
    if (reason.value) return ''
    if (!plan.value) return 'Выбранные ответственные за вагоны назначаются всем отмеченным вагонам.'
    return crewOnly.value
      ? 'Выбранные ответственные за вагоны назначаются всем отмеченным вагонам. Выбирать их сейчас не обязательно: выбор запишется в план ответственных на рейс.'
      : 'Выбранные ответственные за вагоны назначаются всем отмеченным вагонам. Выбирать их сейчас не обязательно: при отметке выполнения плана выбор подставится, и его можно будет изменить.'
  })
  /** Рейс, из бригады которого выбирают; не выбирают — null. */
  const trip = computed(() => {
    const w = where()
    if (reason.value || !w) return null
    return plan.value ? w.state.trip : (w.live?.trip.id ?? null)
  })

  /** Ответственные для запроса: у факта пусто — не назначены; у плана null — не выбраны. */
  function usrs(): number[] | null {
    if (plan.value) return reason.value || !choice.value.length ? null : choice.value
    return reason.value ? [] : choice.value
  }

  return { choice, reason, crewOnly, note, trip, usrs }
}
