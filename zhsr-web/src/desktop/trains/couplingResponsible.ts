import { computed, ref } from 'vue'

import type { ChangeWhere } from './changeWhere'

/** Операция на станции отправления маршрута рейса до его отправления: план на первой остановке или факт до отправления. */
function isAtDeparture(where: ChangeWhere): boolean {
  if (where.state.mode === 'fact') return !where.live
  return where.stopChoices[0]?.id === where.state.stop
}

/**
 * Ответственные на экранах прицепки и отцепки маршрута рейса. Никого не отметили — у факта ответственных нет, у плана
 * они не выбраны. У прицепки на станции отправления выбор — это план ответственных на маршрут рейса, и выбирают только
 * из бригады рейса; у остальных планов выбранные становятся ответственными при отметке выполнения.
 *
 * @param where     поля «как и где» экрана; пока не созданы — undefined
 * @param attach    прицепка, иначе отцепка
 * @param trip      рейс операции — trip.id: из его бригады выбирают
 */
export function useCouplingResponsible(
  where: () => ChangeWhere | null | undefined,
  attach: boolean,
  trip: () => number | null,
) {
  const choice = ref<number[]>([])
  const plan = computed(() => where()?.state.mode === 'plan')
  /** Почему ответственных не выбирают — на русском; пусто — выбирают. */
  const reason = computed(() => (where() && trip() !== null ? '' : 'Маршрут рейса не выбран'))
  /** Выбирают только из бригады: прицепка на станции отправления — план на маршрут рейса. */
  const crewOnly = computed(() => {
    const w = where()
    return attach && !!w && isAtDeparture(w)
  })
  /** Что сказать о выборе ответственных в пояснении экрана — на русском; не выбирают — пусто. */
  const note = computed(() => {
    if (reason.value) return ''
    if (!plan.value) return 'Выбранные ответственные за вагоны назначаются всем отмеченным вагонам.'
    return crewOnly.value
      ? 'Выбранные ответственные за вагоны назначаются всем отмеченным вагонам. Выбирать их сейчас не обязательно: выбор запишется в план ответственных на маршрут рейса.'
      : 'Выбранные ответственные за вагоны назначаются всем отмеченным вагонам. Выбирать их сейчас не обязательно: при отметке выполнения плана выбор подставится, и его можно будет изменить.'
  })
  /** Рейс, из бригады которого выбирают; не выбирают — null. */
  const crewTrip = computed(() => (reason.value ? null : trip()))

  /** Ответственные для запроса: у факта пусто — не назначены; у плана null — не выбраны. */
  function usrs(): number[] | null {
    if (plan.value) return reason.value || !choice.value.length ? null : choice.value
    return reason.value ? [] : choice.value
  }

  return { choice, reason, crewOnly, note, trip: crewTrip, usrs }
}
