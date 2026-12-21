import type {
  CompositionChange,
  CompositionMark,
  CompositionState,
  CompositionWagon,
  TripComposition,
} from '@/api/composition'
import type { TripRouteRef } from '@/api/wagons'
import { TripStatus } from '@/shared/constants/systemDicts'
import { t } from '@/boot/i18n'
import {
  TripRouteWagonChangeType,
  TripRouteWagonKind,
  TripRouteWagonPlanStatus,
} from '@/shared/constants/TripRouteWagonChange'
import { dictManager } from '@/shared/dict/DictManager'
import { formatDateTime } from '@/shared/format'
import { freeNum } from './wagonNums'

/**
 * Журнал состава рейса и состав маршрута рейса на момент (техника «журнал и состояние»,
 * doc/db-doc/journal-state-plan-fact.md) — общее для экранов состава рейса и телефона. Журнал — операции
 * trip_route_wagon_change всех маршрутов рейса: факты и ожидающие планы. Состав — записи trip_route_wagon одного
 * маршрута рейса: слой «факт» — история, слой «план» — ожидаемый состав. Справочник Station готовит страница.
 */

export const isFact = (c: CompositionChange) => c.kind === TripRouteWagonKind.FACT
export const isWaiting = (c: CompositionChange) =>
  c.kind === TripRouteWagonKind.PLAN && c.planStatus === TripRouteWagonPlanStatus.WAITING
export const isAttach = (c: CompositionChange) => c.changeType === TripRouteWagonChangeType.ATTACH
/** Запись порядка и нумерации вагонов. */
export const isSeq = (c: CompositionChange) => c.changeType === TripRouteWagonChangeType.SEQ_NUM

/** Ключ записи журнала на экране. */
export const changeKey = (c: Pick<CompositionChange, 'id'>) => String(c.id)

/** Порядок записей одного времени: порядок и нумерация — после прицепок и отцепок (как на сервере); затем по id. */
const sameTime = (a: CompositionChange, b: CompositionChange) => Number(isSeq(a)) - Number(isSeq(b)) || a.id - b.id

/** Порядок записей журнала: по времени, в один момент — sameTime. */
export const byJournal = (a: CompositionChange, b: CompositionChange) =>
  new Date(a.dt).getTime() - new Date(b.dt).getTime() || sameTime(a, b)

/** Вагоны записи — id: вагон прицепки или отцепки, все вагоны нового порядка. */
export const changeWagons = (c: CompositionChange): number[] =>
  c.wagon ? [c.wagon.id] : c.tripRouteWagonChangeItem.map((x) => x.wagon.id)

/** Номера вагонов записи через запятую: вагон прицепки или отцепки, вагоны нового порядка по позициям. */
export const changeNumbers = (c: CompositionChange): string =>
  c.wagon ? c.wagon.number : c.tripRouteWagonChangeItem.map((x) => x.wagon.number).join(', ')

/** Вагоны порядка и нумерации по позициям с номерами: «№1 — 12345, №12 — 67890». */
export const seqNumText = (c: CompositionChange): string =>
  c.tripRouteWagonChangeItem.map((x) => `№${x.num} — ${x.wagon.number}`).join(', ')

/**
 * Что делает порядок и нумерация, строками записи журнала: новый порядок номерами в составе («Порядок: №1, №12, №3») —
 * если меняется порядок, и каждый изменённый номер («54956: №3 → №12»); у других записей пусто.
 */
export function seqNumLines(c: CompositionChange): string[] {
  if (!isSeq(c)) return []
  const order = c.seqChanged
    ? [t('Порядок: {list}', { list: c.tripRouteWagonChangeItem.map((x) => `№${x.num}`).join(', ') })]
    : []
  const nums = c.tripRouteWagonChangeItem
    .filter((x) => x.prevNum !== null && x.prevNum !== x.num)
    .map((x) => `${x.wagon.number}: №${x.prevNum} → №${x.num}`)
  return [...order, ...nums]
}

/** Пояснения плана: номера, которые заняты, и какие номера вагоны получат вместо них; нет — пусто. */
export function numNotes(c: CompositionChange): string[] {
  const list =
    c.wagon && c.num !== null && c.expectedNum !== null
      ? [{ number: c.wagon.number, num: c.num, expected: c.expectedNum }]
      : c.tripRouteWagonChangeItem.flatMap((x) =>
          x.expectedNum === null ? [] : [{ number: x.wagon.number, num: x.num, expected: x.expectedNum }],
        )
  return list.map((x) => t('номер {num} занят: вагон {number} получит номер {expected}', x))
}

/**
 * Переставить вагоны списка в порядке wanted (как TrainJournal.reorder на сервере): вагоны из wanted меняются местами
 * между собой на занятых ими позициях, остальные остаются на местах.
 */
export function reorderBy<T>(list: T[], wagon: (item: T) => number, wanted: number[]): T[] {
  const moved = list
    .filter((x) => wanted.includes(wagon(x)))
    .sort((a, b) => wanted.indexOf(wagon(a)) - wanted.indexOf(wagon(b)))
  let next = 0
  return list.map((x) => (wanted.includes(wagon(x)) ? moved[next++]! : x))
}

/** Вагон состава на момент: запись участия и вагон с текущим расположением. */
export interface MomentWagon {
  state: CompositionState
  wagon: CompositionWagon
}

/** Маршрут рейса состава по id; нет — null. */
export function markOf(card: TripComposition, tripRoute: number | null | undefined): CompositionMark | null {
  return card.tripRoutes.find((r) => r.tripRoute.id === tripRoute) ?? null
}

/** Время последнего факта маршрута рейса, ISO; фактов нет или маршрута рейса нет — null. */
export function lastFactDt(card: TripComposition, tripRoute: number | null | undefined): string | null {
  return markOf(card, tripRoute)?.lastFactDt ?? null
}

/** Время, с которого действует ожидаемый состав по плану: план, но не раньше последнего факта маршрута рейса. */
export function planMoment(card: TripComposition, c: CompositionChange): string {
  const last = lastFactDt(card, c.tripRoute?.id)
  return last && new Date(c.dt) < new Date(last) ? last : c.dt
}

/** Состав маршрута рейса tripRoute слоя kind на момент time (ISO), по позиции. */
export function compositionAt(card: TripComposition, tripRoute: number, kind: number, time: string): MomentWagon[] {
  const at = new Date(time).getTime()
  const wagons = new Map(card.compositionWagons.map((w) => [w.wagon, w]))
  return card.states
    .filter(
      (s) =>
        s.tripRoute === tripRoute &&
        s.kind === kind &&
        new Date(s.dbeg).getTime() <= at &&
        (s.dend === null || new Date(s.dend).getTime() > at),
    )
    .sort((a, b) => a.seq - b.seq)
    .flatMap((s) => {
      const wagon = wagons.get(s.wagon)
      return wagon ? [{ state: s, wagon }] : []
    })
}

/**
 * Состав маршрута рейса записи после записи журнала c: у факта — по факту, у плана — ожидаемый; у записи вне рейса
 * состава нет — пусто. Записи одного момента применяются по одной в порядке журнала (как TripRouteJournal на сервере): состав до момента, затем записи момента до c включительно. Прицепка
 * ставит вагон на свою позицию (больше числа вагонов — в конец), отцепка убирает.
 */
export function compositionAfter(card: TripComposition, c: CompositionChange): MomentWagon[] {
  return compose(card, c, true)
}

/** Состав перед записью журнала c — с записями того же момента выше неё, как {@link compositionAfter}. */
export function compositionBefore(card: TripComposition, c: CompositionChange): MomentWagon[] {
  return compose(card, c, false)
}

/** Вагоны, у которых порядок и нумерация c меняют позицию или номер, — id. */
export function movedBySeq(card: TripComposition, c: CompositionChange): Set<number> {
  const before = compose(card, c, false)
  return new Set(
    compose(card, c, true)
      .filter((m, i) => before[i]?.wagon.wagon !== m.wagon.wagon || before[i]?.state.num !== m.state.num)
      .map((m) => m.wagon.wagon),
  )
}

/** Состав маршрута рейса на момент записи c: с самой записью (self) или перед ней. */
function compose(card: TripComposition, c: CompositionChange, self: boolean): MomentWagon[] {
  const tripRoute = c.tripRoute?.id
  if (tripRoute === undefined) return []
  const fact = isFact(c)
  const kind = fact ? TripRouteWagonKind.FACT : TripRouteWagonKind.PLAN
  const momentOf = (x: CompositionChange) => (fact ? x.dt : planMoment(card, x))
  const at = new Date(momentOf(c)).getTime()
  const journal = journalOf(card)
  const same = (fact ? journal.facts : journal.plans).filter(
    (x) => x.tripRoute?.id === tripRoute && new Date(momentOf(x)).getTime() === at,
  )
  const start = compositionAt(card, tripRoute, kind, new Date(at - 1).toISOString())
  let order = start.map((m) => m.wagon)
  const nums = new Map(start.map((m) => [m.wagon.wagon, m.state.num]))
  // вагоны, номер которых задали записи момента: порядок и нумерация, прицепка
  const listed = new Set<number>()
  const attached = new Set<number>()
  const wagons = new Map(card.compositionWagons.map((w) => [w.wagon, w]))
  const key = changeKey(c)
  for (const x of same.slice(0, same.findIndex((y) => changeKey(y) === key) + (self ? 1 : 0))) {
    if (!x.wagon) {
      order = reorderBy(order, (w) => w.wagon, changeWagons(x))
      for (const item of x.tripRouteWagonChangeItem) {
        if (order.some((w) => w.wagon === item.wagon.id)) {
          nums.set(item.wagon.id, item.num)
          listed.add(item.wagon.id)
        }
      }
      continue
    }
    const wagonId = x.wagon.id
    const index = order.findIndex((w) => w.wagon === wagonId)
    if (isAttach(x)) {
      const wagon = wagons.get(wagonId)
      if (index >= 0 || !wagon) continue
      order.splice(Math.min(Math.max(x.seq ?? order.length + 1, 1), order.length + 1) - 1, 0, wagon)
      nums.set(wagonId, x.num!)
      attached.add(wagonId)
    } else if (index >= 0) {
      order.splice(index, 1)
    }
  }
  resolveNums(
    order.map((w) => w.wagon),
    nums,
    listed,
    attached,
  )
  const dbeg = new Date(at).toISOString()
  return order.map((wagon, i) => ({
    wagon,
    state: { id: 0, tripRoute, wagon: wagon.wagon, kind, seq: i + 1, num: nums.get(wagon.wagon)!, dbeg, dend: null },
  }))
}

/**
 * Убрать повторы номеров, как TripRouteJournal на сервере: номер сохраняют сначала вагоны порядка и нумерации (listed),
 * затем остальные, затем прицепляемые (attached); прочие получают номер по порядку.
 */
function resolveNums(order: number[], nums: Map<number, number>, listed: Set<number>, attached: Set<number>) {
  const rank = (w: number) => (listed.has(w) ? 0 : attached.has(w) ? 2 : 1)
  const used = new Set<number>()
  const repeated: number[] = []
  for (const w of [...order].sort((a, b) => rank(a) - rank(b))) {
    if (used.has(nums.get(w)!)) repeated.push(w)
    else used.add(nums.get(w)!)
  }
  for (const w of repeated) {
    const num = freeNum(used, order.indexOf(w) + 1)
    nums.set(w, num)
    used.add(num)
  }
}

/**
 * Ожидаемый состав маршрута рейса на момент time (ISO): до последнего факта маршрута рейса — состав по факту
 * (история), с него — ожидаемый по плану. Слой «план» начинается с последнего факта: раньше него в нём только записи,
 * открытые и сейчас.
 */
export function expectedAt(card: TripComposition, tripRoute: number, time: string): MomentWagon[] {
  const last = lastFactDt(card, tripRoute)
  const before = !!last && new Date(time).getTime() < new Date(last).getTime()
  return compositionAt(card, tripRoute, before ? TripRouteWagonKind.FACT : TripRouteWagonKind.PLAN, time)
}

/** Текущий состав маршрута рейса по факту: открытые записи слоя «факт», по позиции. */
export function currentComposition(card: TripComposition, tripRoute: number): MomentWagon[] {
  const wagons = new Map(card.compositionWagons.map((w) => [w.wagon, w]))
  return card.states
    .filter((s) => s.tripRoute === tripRoute && s.kind === TripRouteWagonKind.FACT && s.dend === null)
    .sort((a, b) => a.seq - b.seq)
    .flatMap((s) => {
      const wagon = wagons.get(s.wagon)
      return wagon ? [{ state: s, wagon }] : []
    })
}

/** Подпись плашки состава и карты рейса: «по факту на 24.11 19:07» или «ожидаемый по плану на 24.11 19:07». */
export const momentBadgeText = (plan: boolean, at: string) =>
  t(plan ? 'ожидаемый по плану на {time}' : 'по факту на {time}', { time: formatDateTime(at) })

/** Что меняют порядок и нумерация: «Смена порядка», «Смена нумерации» или «Смена порядка и нумерации» — ключ. */
export const seqNumKey = (c: Pick<CompositionChange, 'seqChanged' | 'numChanged'>) =>
  c.seqChanged === c.numChanged ? 'Смена порядка и нумерации' : c.seqChanged ? 'Смена порядка' : 'Смена нумерации'

/** Вид события словами: «Прицепка», «Отцепка» или что меняют порядок и нумерация. */
export const changeKindText = (c: CompositionChange) =>
  isSeq(c) ? t(seqNumKey(c)) : isAttach(c) ? t('Прицепка') : t('Отцепка')

/**
 * Отклонение факта от отработанного плана словами: «по плану 10:00, Караганда»; без плана или без отклонения — пусто.
 */
export function deviationText(c: CompositionChange): string {
  if (!c.planDt) return ''
  const parts: string[] = []
  if (c.planDt !== c.dt) parts.push(formatDateTime(c.planDt))
  if (c.planStation !== null && c.planStation !== c.station) parts.push(dictManager.getValue('Station', c.planStation))
  return parts.length ? t('по плану {what}', { what: parts.join(', ') }) : t('по плану')
}

/**
 * Отметка маршрута рейса в журнале состава: отправление или прибытие. Не изменение состава — момент, на который можно
 * посмотреть состав. fact — время фактическое (прошлое), иначе плановое (настоящее).
 */
export interface JournalMark {
  key: string
  tripRoute: TripRouteRef
  kind: 'departure' | 'arrival'
  dt: string
  fact: boolean
}

/**
 * Отметки маршрутов рейса: прошлое — фактические отправления и прибытия, настоящее — плановые отправления маршрутов
 * рейса в статусе «план» и плановые прибытия маршрутов рейса в статусе «план» и «выполняется». По времени.
 */
export function tripMarksOf(card: TripComposition, past: boolean): JournalMark[] {
  const res: JournalMark[] = []
  const add = (m: Omit<JournalMark, 'key'>) =>
    res.push({ ...m, key: `${m.tripRoute.id}-${m.kind}-${m.fact ? 'f' : 'p'}` })
  for (const r of card.tripRoutes) {
    if (past) {
      if (r.departedDt) add({ tripRoute: r.tripRoute, kind: 'departure', dt: r.departedDt, fact: true })
      if (r.arrivedDt) add({ tripRoute: r.tripRoute, kind: 'arrival', dt: r.arrivedDt, fact: true })
    } else {
      if (r.tripStatusType === TripStatus.PLANNED)
        add({ tripRoute: r.tripRoute, kind: 'departure', dt: r.plannedDt, fact: false })
      if (r.tripStatusType === TripStatus.PLANNED || r.tripStatusType === TripStatus.IN_PROGRESS)
        add({ tripRoute: r.tripRoute, kind: 'arrival', dt: r.arrival, fact: false })
    }
  }
  return res.sort((a, b) => new Date(a.dt).getTime() - new Date(b.dt).getTime())
}

/**
 * Отметки маршрутов рейса одной шкалой: отправление и прибытие каждого неотменённого маршрута рейса — фактические,
 * если были, иначе плановые. По времени.
 */
export function tripRouteMarks(card: TripComposition): JournalMark[] {
  return card.tripRoutes
    .filter((r) => r.tripStatusType !== TripStatus.CANCELLED)
    .flatMap((r) => tripMarksOfTrip(card, r.tripRoute.id))
    .sort((a, b) => new Date(a.dt).getTime() - new Date(b.dt).getTime())
}

/**
 * Отметки одного маршрута рейса: отправление и прибытие — фактические, если были, иначе плановые. По времени.
 */
export function tripMarksOfTrip(card: TripComposition, tripRoute: number): JournalMark[] {
  const r = markOf(card, tripRoute)
  if (!r) return []
  const mark = (kind: JournalMark['kind'], fact: string | null, plan: string): JournalMark => ({
    key: `${r.tripRoute.id}-${kind}-${fact ? 'f' : 'p'}`,
    tripRoute: r.tripRoute,
    kind,
    dt: fact ?? plan,
    fact: fact !== null,
  })
  return [mark('departure', r.departedDt, r.plannedDt), mark('arrival', r.arrivedDt, r.arrival)]
}

/** Журнал состава рейса для показа: факты по времени, затем ожидающие планы по времени. */
export function journalOf(card: TripComposition): { facts: CompositionChange[]; plans: CompositionChange[] } {
  return {
    facts: card.changes.filter(isFact).sort(byJournal),
    plans: card.changes.filter(isWaiting).sort(byJournal),
  }
}

/**
 * Более поздние факты того же вагона среди известных фактов facts — от последнего: пока они есть, факт c не удалить
 * (сначала удаляются они). Факты других вагонов, порядок и нумерация не мешают; порядку и нумерации не мешают никакие факты.
 * Факты вагона в других рейсах проверяет сервер.
 */
export function laterFactsOfWagon(facts: CompositionChange[], c: CompositionChange): CompositionChange[] {
  const at = Date.parse(c.dt)
  const wagon = c.wagon?.id
  if (wagon === undefined) return []
  return facts
    .filter(
      (x) =>
        isFact(x) &&
        x.wagon?.id === wagon &&
        x.id !== c.id &&
        (Date.parse(x.dt) > at || (Date.parse(x.dt) === at && x.id > c.id)),
    )
    .sort((a, b) => byJournal(b, a))
}

/** Действие с записью журнала: текст на русском, почему недоступно (пусто — доступно). */
export interface ChangeAction {
  label: string
  reason: string
  run: () => void
}

/**
 * Действия с записью журнала — общие для экранов: у ожидающего плана «Редактировать план» (если задан run.edit),
 * «Отметить выполнение» и «Отменить план», у факта «Редактировать» (основания) и «Удалить факт». Недоступное — с причиной (права на сервере: canMark, canCancel, canUndo; удалить факт нельзя, пока после него
 * есть факты того же вагона).
 *
 * @param facts известные факты рейса: по ним — более поздние факты того же вагона
 */
export function changeActions(
  c: CompositionChange,
  facts: CompositionChange[],
  run: {
    mark: (c: CompositionChange) => void
    cancel: (c: CompositionChange) => void
    undo: (c: CompositionChange) => void
    /** исправить запись; нет — пункта правки нет */
    edit?: (c: CompositionChange) => void
  },
): ChangeAction[] {
  const editAction = (label: string, reason: string): ChangeAction[] =>
    run.edit ? [{ label, reason: c.canEdit ? '' : t(reason), run: () => run.edit!(c) }] : []
  if (isWaiting(c)) {
    return [
      ...editAction('Редактировать план', 'Исправляет план планировщик вагонов или ЛНП рейса'),
      {
        label: 'Отметить выполнение',
        reason: c.canMark ? '' : t('Отмечает план планировщик вагонов, в рейсе — ЛНП рейса'),
        run: () => run.mark(c),
      },
      {
        label: 'Отменить план',
        reason: c.canCancel ? '' : t('Отменяет план планировщик вагонов или ЛНП рейса'),
        run: () => run.cancel(c),
      },
    ]
  }
  if (isFact(c)) {
    const reason = !c.canUndo
      ? t('Удаляет факт планировщик вагонов, в рейсе — ЛНП рейса')
      : laterFactsOfWagon(facts, c).length > 0
        ? t('Сначала удалите более позднюю прицепку или отцепку этого вагона')
        : ''
    return [
      ...editAction('Редактировать', 'Основания факта исправляет тот, кто может удалить факт'),
      // факт, который отработал план, — отметка выполнения плана: её отменяют; факт без плана удаляют
      {
        label: c.tripRouteWagonChangePlan !== null ? 'Отменить отметку о выполнении' : 'Удалить факт',
        reason,
        run: () => run.undo(c),
      },
    ]
  }
  return []
}
