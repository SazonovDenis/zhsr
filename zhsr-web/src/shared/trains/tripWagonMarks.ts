import type { TripComposition, CompositionChange } from '@/api/composition'
import { t } from '@/boot/i18n'
import { formatDateTime } from '@/shared/format'
import { compositionAfter, compositionBefore, isAttach, isFact, isWaiting, planMoment } from './trainJournal'

/**
 * Прошлое и будущее состава вместе с настоящим (Ф-ПОЕ-02): пометки о прицепках и отцепках рейса у вагонов состава на
 * момент и вагоны вне состава — отцепленные раньше и ожидающие прицепки. Общее для состава на десктопе и на телефоне.
 */

/** Пометка о прицепке или отцепке вагона. */
export interface WagonMark {
  /** готовый текст (переведён) */
  text: string
  /** ещё не выполнено: впереди относительно момента или ожидающий план — показывается серым */
  muted: boolean
  /** пометка о плане («по плану») */
  planned: boolean
}

/** Место вагона вне состава среди вагонов состава. */
export interface GhostPlace {
  /** вагон — wagon.id */
  wagon: number
  /** вагон состава, после которого стоит строка; null — в начале */
  anchor: number | null
  /** порядок строк за одним вагоном: 0 — отцепленные, 1 — ожидающие прицепки */
  group: number
  /** время отцепки или прицепки, мс */
  time: number
  /** позиция в составе, по которому найдено место */
  index: number
}

export interface TripWagonMarks {
  /** пометки вагонов, у которых есть прицепки или отцепки рейса, по вагону (wagon.id), по времени */
  marks: Map<number, WagonMark[]>
  /** вагоны вне состава на момент */
  ghosts: GhostPlace[]
}

export interface MarksMoment {
  /** момент, мс */
  at: number
  /** состав на момент — ожидаемый по плану */
  planView: boolean
  /** вагоны состава на момент по порядку — wagon.id */
  present: number[]
}

/**
 * Ближайший перед вагоном вагон списка reference, который есть в составе present; нет такого — null. reference — состав,
 * в котором вагон был или будет.
 */
export function anchorOf(reference: number[], index: number, present: Set<number>): number | null {
  for (let i = Math.min(index, reference.length) - 1; i >= 0; i--) {
    if (present.has(reference[i]!)) return reference[i]!
  }
  return null
}

/** Вагоны состава present вместе с вагонами вне состава на своих местах. */
export function placeGhosts(present: number[], ghosts: GhostPlace[]): { wagon: number; ghost: boolean }[] {
  const sorted = [...ghosts].sort((a, b) => a.group - b.group || a.time - b.time || a.index - b.index)
  const after = (anchor: number | null) =>
    sorted.filter((g) => g.anchor === anchor).map((g) => ({ wagon: g.wagon, ghost: true }))
  return [...after(null), ...present.flatMap((wagon) => [{ wagon, ghost: false }, ...after(wagon)])]
}

/**
 * Пометки и вагоны вне состава по прицепкам и отцепкам маршрута рейса trip: факты и ожидающие планы, отменённые не учитываются.
 * Всё, что к моменту ещё не произошло, но было или остаётся планом, называется «по плану» с плановым временем.
 */
export function tripWagonMarks(card: TripComposition, trip: number, moment: MarksMoment): TripWagonMarks {
  const present = new Set(moment.present)
  const timeOf = (c: CompositionChange) => Date.parse(isFact(c) ? c.dt : planMoment(card, c))
  const byWagon = new Map<number, CompositionChange[]>()
  for (const c of card.changes) {
    if (!c.wagon || c.tripRoute?.id !== trip || !(isFact(c) || isWaiting(c))) continue
    byWagon.set(c.wagon.id, [...(byWagon.get(c.wagon.id) ?? []), c])
  }

  const res: TripWagonMarks = { marks: new Map(), ghosts: [] }
  for (const [wagon, list] of byWagon) {
    const inside = present.has(wagon)
    // произошло ли событие к моменту; у записей самого момента — по тому, есть ли вагон в составе
    const applied = (c: CompositionChange) => {
      if (isWaiting(c) && !moment.planView) return false
      const time = timeOf(c)
      return time < moment.at || (time === moment.at && inside === isAttach(c))
    }
    list.sort((a, b) => timeOf(a) - timeOf(b))
    res.marks.set(
      wagon,
      list.map((c) => markOf(c, applied(c))),
    )
    if (inside) continue

    const detached = list.filter((c) => !isAttach(c) && applied(c)).at(-1)
    const awaiting = list.find((c) => isAttach(c) && !applied(c))
    const c = detached ?? awaiting
    if (!c) continue
    // отцепленный — по составу перед отцепкой, ожидающий прицепки — по составу после неё
    const reference = (detached ? compositionBefore(card, c) : compositionAfter(card, c)).map((m) => m.wagon.wagon)
    const index = reference.indexOf(wagon)
    res.ghosts.push({
      wagon,
      anchor: anchorOf(reference, index < 0 ? reference.length : index, present),
      group: detached ? 0 : 1,
      time: timeOf(c),
      index,
    })
  }
  return res
}

function markOf(c: CompositionChange, applied: boolean): WagonMark {
  const attach = isAttach(c)
  const muted = !applied || isWaiting(c)
  if (isWaiting(c) || (!applied && c.planDt)) {
    const text = attach ? 'прицепка по плану {time}' : 'отцепка по плану {time}'
    return { muted, planned: true, text: t(text, { time: formatDateTime(isWaiting(c) ? c.dt : c.planDt!) }) }
  }
  const text = applied
    ? attach
      ? 'прицеплен {time}'
      : 'отцеплен {time}'
    : attach
      ? 'прицепка {time}'
      : 'отцепка {time}'
  return { muted, planned: false, text: t(text, { time: formatDateTime(c.dt) }) }
}
