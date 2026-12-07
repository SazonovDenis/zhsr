import { http } from './http'

/** API текущего состояния: сводка для пользователя, например сколько актов передачи ждут его приёма. */

export interface CurrentState {
  /**
   * Счётчики пунктов левого меню: id пункта из menu.json → число. Пункта нет или 0 — счётчик не показывается.
   * requests — заявки, которые ждут действия пользователя: назначены ему, в работе у него, выполнены и ждут его
   * приёма; requestsUnassigned — не назначенные заявки (только у ЛНП); acts — акты передачи, которые ждут его приёма;
   * trips — рейсы в плане, которые ждут его отметки готовности: его роль не отметила, а роли раньше
   * неё по порядку отметили или отметила роль после неё (tripAwaitsMe).
   */
  counters: Record<string, number>
}

export async function fetchCurrentState(): Promise<CurrentState> {
  return (await http.get<CurrentState>('/session/state')).data
}

/**
 * Счётчик пункта меню: у «Заявок» ЛНП — «ждут меня + не назначены» (например, «2 + 5»), у остальных — число.
 */
export function menuCount(counters: Record<string, number>, id: string): number | string {
  const n = counters[id] ?? 0
  const unassigned = id === 'requests' ? (counters.requestsUnassigned ?? 0) : 0
  return unassigned > 0 ? `${n} + ${unassigned}` : n
}
