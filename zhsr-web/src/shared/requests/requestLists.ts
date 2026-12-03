import type { RequestScope } from '@/api/requests'
import { RequestStatus } from '@/shared/constants/systemDicts'

import { requestsWeekPeriod } from './requestView'

/**
 * Списки заявок (Ф-ЗАЯ-06), одинаковые на компьютере и телефоне: «созданные мной», «мне на исполнение», «открытые»,
 * «завершённые». Какой фильтр сервера за ними стоит — только здесь, чтобы списки на обоих устройствах не расходились.
 */
export type RequestListId = 'mine' | 'todo' | 'open' | 'ended'

/** Статусы открытых заявок: работа ещё не выполнена. */
export const OPEN_STATUSES: number[] = [
  RequestStatus.NEW,
  RequestStatus.ASSIGNED,
  RequestStatus.IN_PROGRESS,
  RequestStatus.DEFERRED,
]

/** Статусы завершённых заявок: работа выполнена (ждёт приёмки) или заявка в конечном статусе. */
export const ENDED_STATUSES: number[] = [
  RequestStatus.DONE,
  RequestStatus.CLOSED,
  RequestStatus.REJECTED,
  RequestStatus.CANCELLED,
]

/** Заданное списком в фильтре сервера: scope всегда, остальное — по списку. */
export interface ListFilter {
  scope: RequestScope
  statuses: number[]
  openAlways: boolean
  from: string | null
  to: string | null
}

/**
 * Фильтр списка. «Созданные мной» — все мои открытые и завершённые за неделю; «открытые» — видные мне, работа не
 * выполнена; «завершённые» — видные мне, завершённые за неделю (по времени выполнения, закрытия).
 */
export function listFilter(list: RequestListId): ListFilter {
  const none = { statuses: [], openAlways: false, from: null, to: null }
  switch (list) {
    case 'mine':
      return { ...none, scope: 'mine', openAlways: true, ...requestsWeekPeriod() }
    case 'todo':
      return { ...none, scope: 'todo' }
    case 'open':
      return { ...none, scope: 'all', statuses: [...OPEN_STATUSES] }
    case 'ended':
      return { ...none, scope: 'all', statuses: [...ENDED_STATUSES], ...requestsWeekPeriod() }
  }
}

/** Подходит ли заявка списку — для показа без связи по сохранённым заявкам; видимость решает вызывающий. */
export function inList(list: RequestListId, r: { requestStatusType: number; dbegStatus: string }): boolean {
  const week = requestsWeekPeriod().from
  const ended = ENDED_STATUSES.includes(r.requestStatusType)
  const inWeek = String(r.dbegStatus).slice(0, 10) >= week
  switch (list) {
    case 'mine':
      return !ended || inWeek
    case 'todo':
      return true
    case 'open':
      return OPEN_STATUSES.includes(r.requestStatusType)
    case 'ended':
      return ended && inWeek
  }
}

/** Названия списков на компьютере. */
export const DESKTOP_LISTS: { id: RequestListId; text: string }[] = [
  { id: 'mine', text: 'Созданные мной' },
  { id: 'todo', text: 'Для меня' },
  { id: 'open', text: 'Действующие' },
  { id: 'ended', text: 'Завершённые за неделю' },
]
