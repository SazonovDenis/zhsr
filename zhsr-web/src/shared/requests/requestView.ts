import { date } from 'quasar'

import type { RepairRequest, RequestFilter } from '@/api/requests'
import { requestFilter } from '@/api/requests'
import { t } from '@/boot/i18n'
import type { CurrentUser } from '@/api/session'
import type { RequestWagon } from '@/api/wagons'
import { CrewDuty, RequestStatus } from '@/shared/constants/systemDicts'
import { dictManager } from '@/shared/dict/DictManager'
import type { RequestEvent } from './historyTree'

/**
 * Показ заявки на ремонт — общее для десктопной и мобильной частей: название неисправности, исполнитель и тексты
 * истории. Все тексты — уже переведённые.
 */

/** Справочники, нужные для показа заявок. */
export const REQUEST_DICTS = [
  'RequestStatus',
  'Severity',
  'Service',
  'FaultType',
  'FaultGroup',
  'WagonType',
  'Station',
  'Depot',
  'Yard',
] as const

/** Вагон кратко, для строки списка: номер и краткий тип — «54956 куп.» (поле shortText справочника WagonType). */
export function wagonShortText(w: { number: string; wagonType: number }): string {
  const short = dictManager.getRec('WagonType', w.wagonType)?.shortText
  return typeof short === 'string' && short ? `${w.number} ${short}` : w.number
}

/** Название неисправности заявки. */
export function faultName(fault: number): string {
  return dictManager.getValue('FaultType', fault)
}

/** Кому заявка: исполнитель, а если его нет — служба. */
export function executorText(r: Omit<RepairRequest, 'id'>): string {
  return r.executorUsr?.name ?? dictManager.getValue('Service', r.service)
}

/** Текст поверх фото в просмотре: кто и когда — сверху, текст примечания или описание — снизу. */
export interface PhotoCaption {
  meta: string
  text: string
}

/**
 * Плашка вагона в выборе вагона заявки: «Ваш вагон» — вагон, за которым проводник закреплён в текущем рейсе; иначе,
 * если withTrip, «Ваш рейс» — вагон в составе текущего рейса пользователя; пусто — плашки нет. Текст переведён.
 */
export function wagonBadge(user: CurrentUser | null, w: RequestWagon, withTrip: boolean): string {
  const trip = user?.trip
  if (!trip) return ''
  if (trip.crewDutyType === CrewDuty.CONDUCTOR && trip.wagons.includes(w.number)) return t('Ваш вагон')
  return withTrip && w.tripRoute?.trip === trip.id ? t('Ваш рейс') : ''
}

/** Заявка, примечание или фото поступили на сервер более чем через минуту после создания: это показывается. */
export function receivedLate(created: string, received: string | null | undefined): boolean {
  return !!received && Math.abs(Date.parse(received) - Date.parse(created)) > 60_000
}

/** Цвет и насыщенность текста критичности — из справочника Severity. */
export function severityStyle(severity: number): Record<string, string> {
  const rec = dictManager.getRec('Severity', severity)
  return {
    color: (rec?.fg as string | undefined) ?? 'inherit',
    fontWeight: String((rec?.weight as number | undefined) ?? 400),
  }
}

/** Номер шага заявки на пути «Подана → В работе → Выполнена → Закрыта» по статусу заявки. */
const STEP_OF: Record<number, number> = {
  [RequestStatus.NEW]: 0,
  [RequestStatus.ASSIGNED]: 0,
  [RequestStatus.IN_PROGRESS]: 1,
  [RequestStatus.DONE]: 2,
  [RequestStatus.CLOSED]: 3,
}

const ACTION_EVENTS: Record<string, string> = {
  TAKE: 'Взята в работу',
  COMPLETE: 'Работа выполнена',
  RELEASE: 'Исполнитель снял себя',
  ACCEPT: 'Работа принята, заявка закрыта',
  RETURN: 'Возвращена на доработку',
  REJECT: 'Отклонена',
  DEFER: 'Отложена',
  CANCEL: 'Отменена',
}

/** Заголовок записи истории. */
export function eventTitle(e: RequestEvent): string {
  switch (e.kind) {
    case 'CREATED':
      return t('Заявка подана')
    case 'STATUS':
      return t(ACTION_EVENTS[e.action ?? ''] ?? 'Статус изменён')
    case 'ASSIGN':
      return t(e.executor ? 'Назначение' : 'Назначение снято')
    case 'NOTE':
      return t(e.text ? 'Примечание' : 'Приложено фото')
  }
}

/** Шаги, которые заявке ещё предстоят, — серым концом истории. */
export function futureSteps(status: number): { title: string; meta: string }[] {
  const all = [
    { title: t('В работе'), meta: t('работа не начата') },
    { title: t('Выполнена'), meta: t('работа не выполнена') },
    { title: t('Закрыта'), meta: t('приёмка не выполнена') },
  ]
  const from = status === RequestStatus.CLOSED ? undefined : STEP_OF[status]
  return from === undefined ? [] : all.slice(from)
}

/** Период перехода «Заявки вагона»: ровно месяц — с того же числа прошлого месяца по сегодня, ISO-даты. */
export function wagonRequestsPeriod(): { from: string; to: string } {
  const now = new Date()
  return {
    from: date.formatDate(date.subtractFromDate(now, { months: 1 }), 'YYYY-MM-DD'),
    to: date.formatDate(now, 'YYYY-MM-DD'),
  }
}

/** Период списка «Выполненные»: «Неделя» PeriodPicker — сегодня и шесть дней до него, ISO-даты. */
export function requestsWeekPeriod(): { from: string; to: string } {
  const now = new Date()
  return {
    from: date.formatDate(date.subtractFromDate(now, { days: 6 }), 'YYYY-MM-DD'),
    to: date.formatDate(now, 'YYYY-MM-DD'),
  }
}

/** Фильтр перехода «Заявки вагона»: все видные заявки вагона за месяц — для списка и для числа у ссылки. */
export function wagonRequestsFilter(wagon: number): RequestFilter {
  return requestFilter('all', { wagon, ...wagonRequestsPeriod() })
}
