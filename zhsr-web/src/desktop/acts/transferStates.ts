import type { Transfer, TransferRecord } from '@/api/transfers'
import { t } from '@/boot/i18n'
import { TransferKind, TransferPlanStatus } from '@/shared/constants/TransferPlan'
import { TransferStatus } from '@/shared/constants/systemDicts'
import { dictManager } from '@/shared/dict/DictManager'
import { formatDateTime } from '@/shared/format'

/**
 * Состояния записей передачи вагонов и что с ними можно сделать — общие для списка актов и страницы акта. Действие над
 * актом выполняется над теми его вагонами, для которых оно возможно.
 */

export type TransferAction =
  'mark' | 'edit' | 'cancelPlan' | 'restore' | 'accept' | 'reject' | 'unaccept' | 'cancel' | 'comment'

export const PLAN_ACTIONS: TransferAction[] = ['mark', 'edit', 'cancelPlan', 'restore']
export const FACT_ACTIONS: TransferAction[] = ['accept', 'reject', 'unaccept', 'cancel', 'comment']

/** Подписи действий на русском. */
export const ACTION_LABELS: Record<TransferAction, string> = {
  mark: 'Отметить выполнение',
  edit: 'Редактировать',
  cancelPlan: 'Отменить план',
  restore: 'Вернуть план',
  accept: 'Принять вагоны',
  reject: 'Отказать в приёме',
  unaccept: 'Отменить приёмку',
  cancel: 'Отменить акт',
  comment: 'Редактировать',
}

export const actionsOf = (kind: number) => (kind === TransferKind.PLAN ? PLAN_ACTIONS : FACT_ACTIONS)

/** Просроченный план: ожидает, а плановое время прошло. */
export const isOverdue = (w: TransferRecord) =>
  w.planStatus === TransferPlanStatus.WAITING && !w.planPending && new Date(w.dt).getTime() <= Date.now()

/** Состояние записи словами. */
export function recordStateText(w: TransferRecord): string {
  if (w.kind === TransferKind.PLAN) {
    if (w.planStatus === TransferPlanStatus.DONE) return t('План отработан')
    if (w.planStatus === TransferPlanStatus.CANCELLED) return t('План отменён')
    if (w.planPending) return t('Сдан по плану, ждёт приёма')
    return isOverdue(w) ? t('План просрочен') : t('Запланирован')
  }
  if (w.transferStatusType === TransferStatus.PENDING) return t('Ожидает приёма')
  if (w.transferStatusType === TransferStatus.DONE) return t('Принят')
  if (w.transferStatusType === TransferStatus.REJECTED) return t('Отказан')
  return t('Отменён')
}

/** Состояния вагонов акта: одно у всех — оно, разные — «состояние: сколько» построчно. */
export function actStateLines(a: Transfer): string[] {
  const counts = new Map<string, number>()
  for (const w of a.wagons) {
    const state = recordStateText(w)
    counts.set(state, (counts.get(state) ?? 0) + 1)
  }
  if (counts.size <= 1) return [...counts.keys()]
  return [...counts].map(([state, n]) => `${state}: ${n}`)
}

/** Возможно ли действие над записью вагона (без учёта прав). */
export function fits(action: TransferAction, w: TransferRecord): boolean {
  const waiting = w.kind === TransferKind.PLAN && w.planStatus === TransferPlanStatus.WAITING && !w.planPending
  const pending = w.transferStatusType === TransferStatus.PENDING
  switch (action) {
    case 'mark':
    case 'edit':
    case 'cancelPlan':
      return waiting
    case 'restore':
      return w.planStatus === TransferPlanStatus.CANCELLED && new Date(w.dt).getTime() > Date.now()
    case 'accept':
    case 'reject':
      return pending
    case 'unaccept':
      return w.transferStatusType === TransferStatus.DONE && w.receivedDt !== null && w.receivedDt !== w.dt
    case 'cancel':
      return w.kind === TransferKind.FACT && w.transferStatusType !== TransferStatus.CANCELLED
    case 'comment':
      return w.kind === TransferKind.FACT
  }
}

/** Записи, над которыми действие возможно. */
export const fitting = (action: TransferAction, records: TransferRecord[]) => records.filter((w) => fits(action, w))

/** Почему у текущего сотрудника нет права на действие; пусто — право есть. */
function rightReason(action: TransferAction, a: Transfer): string {
  if (action === 'accept' || action === 'reject') {
    if (a.canTake) return ''
    const section = a.section === null ? '' : dictManager.getValue('Section', a.section)
    return a.toStation !== null
      ? t('Принимает приёмщик участка {section}', { section })
      : t('Принимает мастер депо участка {section}', { section })
  }
  if (action === 'unaccept') {
    return a.canTake ? '' : t('Приёмку отменяет принимающая сторона узла акта или планировщик вагонов')
  }
  if (a.canGive || a.canTake) return ''
  if (action === 'cancel' || action === 'comment') {
    return t('Акт отменяет и исправляет тот, кто мог его оформить: приёмщик или мастер депо узла акта, или планировщик')
  }
  return t('План отмечает и меняет приёмщик или мастер депо узла акта, или планировщик вагонов')
}

/** Почему действие не подходит по состоянию вагонов. */
function stateReason(action: TransferAction, records: TransferRecord[]): string {
  if (fitting(action, records).length) return ''
  if (action === 'restore') return t('Нет отменённых планов с будущим временем')
  if (action === 'accept' || action === 'reject') return t('Нет вагонов, ожидающих приёма')
  if (action === 'unaccept') return t('Нет вагонов, принятых в два шага')
  if (action === 'cancel') return t('Акт уже отменён')
  if (records.some((w) => w.planPending)) return t('По плану вагоны уже сданы и ждут приёма')
  return t('Нет ожидающих планов')
}

/**
 * Почему действие над вагонами records акта недоступно (сначала права, потом состояние), переведённый текст; пусто —
 * доступно.
 */
export function actionReason(action: TransferAction, a: Transfer, records: TransferRecord[] = a.wagons): string {
  return rightReason(action, a) || stateReason(action, records)
}

/** «по плану 22.11 20:10» у факта, отработавшего план, если время отличается; иначе пусто. */
export function deviationText(w: TransferRecord): string {
  if (!w.planDt || formatDateTime(w.planDt) === formatDateTime(w.dt)) return ''
  return t('по плану {time}', { time: formatDateTime(w.planDt) })
}

/**
 * Примечания приёма вагонов акта, по строке на примечание; примечание не всех вагонов акта — с номерами вагонов.
 */
export function receiveComments(a: Transfer): string[] {
  const numbers = new Map<string, string[]>()
  for (const w of a.wagons) {
    if (w.receiveComment) numbers.set(w.receiveComment, [...(numbers.get(w.receiveComment) ?? []), w.number])
  }
  return [...numbers].map(([comment, list]) =>
    list.length === a.wagons.length ? comment : `${comment} (${list.join(', ')})`,
  )
}
