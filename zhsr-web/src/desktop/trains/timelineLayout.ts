import type { TimelineSegment, TimelineWagon, WagonTimeline } from '@/api/timeline'
import { LocationType } from '@/shared/constants/systemDicts'

/**
 * Раскладка таймлайна по колонкам. Время по ширине не масштабируется: колонок столько, сколько различных моментов
 * (начала и концы участков всех вагонов), порядок событий сохраняется. Ширина колонок - минимальная, при которой
 * помещаются подписи своей полосы: участок не растягивается оттого, что внутри него есть момент другого вагона. Положение
 * моментов - самый длинный путь: момент не ближе к предыдущему, чем нужно подписям, и не ближе к началу участка, чем
 * нужно его тексту. Участок без конца идёт от своей колонки до правого края: у последнего момента это «квадратик».
 */

/** Участок в колонках: from — первая колонка, to — после последней (count — до правого края). */
export interface PlacedSegment {
  seg: TimelineSegment
  from: number
  to: number
}

/**
 * Весь рейс участка «в рейсе», когда вагон вошёл в рейс позже отправления или вышел раньше прибытия: прямоугольник рейса
 * с подписями поверх участка, залит только участок вагона. at — время отправления над началом; null — вагон с
 * отправления.
 */
export interface PlacedGhost {
  seg: TimelineSegment
  from: number
  to: number
  at: string | null
}

/** Полоса вагона в сетке: строка и участки. */
export interface PlacedLane {
  row: number
  /** у полосы есть события: под блоками место для описаний */
  captions: boolean
  segments: PlacedSegment[]
  /** части рейсов без вагона — под блоками участков, контуром */
  ghosts: PlacedGhost[]
}

export interface PlacedWagon {
  wagon: TimelineWagon
  /** первая строка вагона (с 1) и число его полос */
  row: number
  lanes: PlacedLane[]
}

/** Ширины подписей, rem: текст участка (в рейсе или в расположении), описание события и время над участком (ISO). */
export interface Measure {
  segment: (seg: TimelineSegment) => number
  /** ширина подписи событий участка (через запятую), rem */
  caption: (seg: TimelineSegment) => number
  time: (iso: string) => number
  /** ширина подписи выноски, rem */
  callout: (kind: CalloutKind) => number
}

/** Выноски: прибытие на станцию, время операции, текущее время. В один момент подписи стоят в этом порядке. */
export type CalloutKind = 'arrival' | 'op' | 'now'

export interface TimelineLayout {
  /** число колонок */
  count: number
  /** ширина колонок, rem; сумма - total */
  widths: number[]
  /** начало каждой колонки от начала колонок, rem */
  starts: number[]
  total: number
  wagons: PlacedWagon[]
  /** маршрут рейса окна — первой строкой, над вагонами; null — нет */
  route: PlacedLane | null
  /** положение настоящего момента от начала колонок, rem; null - вне периода */
  now: number | null
  /** время операции окна от начала колонок, rem; null - не задано или вне периода */
  op: number | null
  /** прибытие на станцию операции от начала колонок, rem; null - не задано или вне периода */
  arrival: number | null
  /** положение планируемой в окне операции, rem; null - нет или вне периода */
}

/** Просвет между подписями выносок, rem. */
export const CALLOUT_GAP = 0.4
/** Наименьшая ширина подписи времени с запасом, rem. */
const TIME_W = 5.2
/** Запас к ширине текста времени, rem. */
const TIME_PAD = 1.6
/** Отступ времени и подписи события от границы колонок, rem. */
const EVENT_GAP = 0.35
/** шаг черт событий одного времени, rem */
export const EVENT_STEP = 0.5
/** ширина черты события, rem */
export const EVENT_WIDTH = 0.3
/** просвет между чертой события и блоком пребывания, rem */
const EVENT_SPACE = 0.1
/** Отступ блока от границы колонок, на которой стоит черта: половина черты и просвет, rem. */
export const EVENT_INSET = EVENT_WIDTH / 2 + EVENT_SPACE
/** Запас между подписями соседних моментов, rem. */
const GAP = 0.6
/** Отступ между временем начала и временем конца над маршрутом рейса окна, с полями по краям блока, rem. */
const ROUTE_TIMES_GAP = 1.6
/** Наименьшее расстояние между соседними моментами, rem: чтобы линии и черты разных вагонов не сливались. */
const STEP = 3

/**
 * Отступы блока участка под черты событий, rem: слева — свои события, справа — события следующего участка. Черты занимают
 * своё место и на блоки не заходят. Черты одного времени стоят вокруг границы колонок, у первой колонки — правее её.
 */
export function barInsets(p: PlacedSegment, next: PlacedSegment | undefined): { left: number; right: number } {
  const count = eventCount(p.seg)
  // от границы колонок до середины крайней черты
  const spread = (n: number) => ((n - 1) * EVENT_STEP) / 2
  const left = count === 0 ? 0 : eventsCenter(p) + spread(count) + EVENT_INSET
  const nextCount = next && next.from === p.to ? eventCount(next.seg) : 0
  const right = nextCount === 0 ? 0 : spread(nextCount) + EVENT_INSET
  return { left, right }
}

/** Середина черт событий участка от границы колонок, rem: на границе, у первой колонки — правее, черты там целиком внутри. */
export function eventsCenter(p: PlacedSegment): number {
  return p.from === 0 ? ((eventCount(p.seg) - 1) * EVENT_STEP + EVENT_WIDTH) / 2 : 0
}

/** Левый край черты события номер i от границы колонок, rem. */
export function eventLeft(p: PlacedSegment, i: number): number {
  return eventsCenter(p) + (i - (eventCount(p.seg) - 1) / 2) * EVENT_STEP - EVENT_WIDTH / 2
}

/** Число событий участка; у старого ответа без events — одно event. */
function eventCount(seg: TimelineSegment): number {
  return seg.events?.length || (seg.event ? 1 : 0)
}

/**
 * Отправление и прибытие рейса участка «в рейсе», мс: факт, нет факта — план; обрезано периодом. null — участок не в
 * рейсе или рейса нет в ответе.
 */
function tripSpan(tl: WagonTimeline, seg: TimelineSegment): { beg: number; end: number } | null {
  if (seg.locationType !== LocationType.TRIP || !seg.tripRoute) return null
  const trip = tl.trips?.find((x) => x.id === seg.tripRoute!.id)
  if (!trip) return null
  const from = Date.parse(tl.from)
  const to = Date.parse(tl.to)
  return {
    beg: Math.max(from, Date.parse(trip.departedDt ?? trip.plannedDt)),
    end: Math.min(to, Date.parse(trip.arrivedDt ?? trip.plannedArrival)),
  }
}

/**
 * Боковые стенки участка «в рейсе»: левая — вагон в рейсе с отправления, правая — до прибытия (до минуты). Участок без
 * конца уходит за край ленты: правой стенки нет. Рейса нет в ответе — обе.
 */
export function tripWalls(tl: WagonTimeline, seg: TimelineSegment): { left: boolean; right: boolean } {
  const span = tripSpan(tl, seg)
  return {
    left: !span || minuteOf(Date.parse(seg.dbeg)) <= minuteOf(span.beg),
    right: !!seg.dend && (!span || minuteOf(Date.parse(seg.dend)) >= minuteOf(span.end)),
  }
}

/** Части рейса без вагона у участка «в рейсе», мс: до входа вагона и после выхода. */
function ghostSpans(tl: WagonTimeline, seg: TimelineSegment): { beg: number; end: number; before: boolean }[] {
  // части маршрута рейса окна без вагона стоят своей строкой (routeParts)
  if (isWindowRoute(tl, seg)) return []
  const span = tripSpan(tl, seg)
  if (!span) return []
  const res: { beg: number; end: number; before: boolean }[] = []
  const beg = Date.parse(seg.dbeg)
  if (span.beg < beg) res.push({ beg: span.beg, end: beg, before: true })
  if (seg.dend && span.end > Date.parse(seg.dend)) res.push({ beg: Date.parse(seg.dend), end: span.end, before: false })
  return res
}

/** Различные моменты таймлайна по возрастанию, мс: границы участков и текущее время, если оно в периоде. */
/** Участок «в рейсе» по маршруту рейса окна. */
function isWindowRoute(tl: WagonTimeline, seg: TimelineSegment): boolean {
  const { route } = tl
  if (!route || seg.locationType !== LocationType.TRIP) return false
  return Number(seg.tripRoute?.id ?? seg.place) === Number(route.tripRoute?.id ?? route.place)
}

/**
 * Маршрут рейса окна отдельной строкой: части рейса, которых нет в цепочке ни одного вагона; на месте участков вагонов в
 * этом рейсе — вырезы. Рейса нет ни у одного вагона — он весь; вагоны занимают его целиком — пусто. Станция отправления
 * есть только у части, которая начинается отправлением, станция прибытия — у части, которая кончается прибытием.
 */
function routeParts(tl: WagonTimeline): TimelineSegment[] {
  const { route } = tl
  if (!route) return []
  const used = tl.wagons
    .flatMap((w) => w.lanes.flatMap((lane) => lane.segments))
    .filter((s) => isWindowRoute(tl, s))
    .map((s) => ({ beg: Date.parse(s.dbeg), end: s.dend ? Date.parse(s.dend) : Infinity }))
    .sort((a, b) => a.beg - b.beg)
  if (used.length === 0) return [route]
  const routeBeg = Date.parse(route.dbeg)
  const routeEnd = route.dend ? Date.parse(route.dend) : Date.parse(tl.to)
  // участки вагонов обрезаны периодом - и рейс тоже: иначе остатком стало бы то, что за его краем
  const last = Math.min(routeEnd, Date.parse(tl.to))
  let beg = Math.max(routeBeg, Date.parse(tl.from))
  const parts: TimelineSegment[] = []
  for (const u of [...used, { beg: last, end: last }]) {
    const end = Math.min(u.beg, last)
    // остаток короче минуты не виден по времени
    if (minuteOf(end) > minuteOf(beg))
      parts.push({
        ...route,
        dbeg: new Date(beg).toISOString(),
        dend: new Date(end).toISOString(),
        departureStation: beg === routeBeg ? route.departureStation : null,
        arrivalStation: end === routeEnd ? route.arrivalStation : null,
      })
    beg = Math.max(beg, u.end)
  }
  return parts
}

/** Начало минуты, мс: выноски показывают время до минуты, секунды их не разводят. */
const minuteOf = (ms: number) => Math.floor(ms / 60_000) * 60_000

/** Два времени совпадают с точностью до минуты. */
export function sameMinute(a: string | null, b: string | null): boolean {
  return !!a && !!b && minuteOf(Date.parse(a)) === minuteOf(Date.parse(b))
}

/** Номер момента, на котором стоит выноска: первый в её минуте. */
const momentIndex = (times: number[], iso: string) => times.findIndex((x) => minuteOf(x) === minuteOf(Date.parse(iso)))

/** Время выноски задано и попадает в период таймлайна. */
function inPeriod(tl: WagonTimeline, iso: string | null): iso is string {
  const at = iso ? Date.parse(iso) : NaN
  return at >= Date.parse(tl.from) && at <= Date.parse(tl.to)
}

export function timelineTimes(
  tl: WagonTimeline,
  operationAt: string | null = null,
  arrivalAt: string | null = null,
): number[] {
  const set = new Set<number>()
  for (const w of tl.wagons)
    for (const lane of w.lanes)
      for (const s of lane.segments) {
        set.add(Date.parse(s.dbeg))
        if (s.dend) set.add(Date.parse(s.dend))
        // части рейса без вагона: отправление и прибытие рейса — свои моменты
        for (const g of ghostSpans(tl, s)) set.add(g.before ? g.beg : g.end)
      }
  // текущее время - такой же момент, как остальные: от соседних его отделяет тот же минимальный зазор
  for (const part of routeParts(tl)) {
    set.add(Date.parse(part.dbeg))
    if (part.dend) set.add(Date.parse(part.dend))
  }
  // время операции окна и прибытие на станцию - свои моменты, как текущее время, даже без операции на ленте; с точностью
  // до минуты: в минуте, где момент уже есть, выноска стоит на нём
  for (const iso of [tl.now, operationAt, arrivalAt]) {
    if (!inPeriod(tl, iso)) continue
    const at = minuteOf(Date.parse(iso))
    if (![...set].some((x) => minuteOf(x) === at)) set.add(at)
  }
  return [...set].sort((a, b) => a - b)
}

export function layoutTimeline(
  tl: WagonTimeline,
  measure: Measure,
  operationAt: string | null = null,
  arrivalAt: string | null = null,
): TimelineLayout {
  const times = timelineTimes(tl, operationAt, arrivalAt)
  const count = times.length
  const index = new Map(times.map((x, i) => [x, i]))
  let row = 1
  // маршрут рейса окна - первой строкой
  const parts = routeParts(tl)
  const route: PlacedLane | null =
    parts.length > 0
      ? {
          row: row++,
          captions: false,
          segments: parts.map((seg) => {
            const from = index.get(Date.parse(seg.dbeg))!
            return { seg, from, to: seg.dend ? Math.max(index.get(Date.parse(seg.dend))!, from + 1) : count }
          }),
          ghosts: [],
        }
      : null
  const wagons: PlacedWagon[] = []
  for (const wagon of tl.wagons) {
    const first = row
    const lanes: PlacedLane[] = wagon.lanes.map((lane) => {
      const segments = lane.segments.map((seg) => {
        const from = index.get(Date.parse(seg.dbeg))!
        const to = seg.dend ? Math.max(index.get(Date.parse(seg.dend))!, from + 1) : count
        return { seg, from, to }
      })
      // весь рейс — только если части рейса без вагона не заходят на другие участки полосы
      const ghosts: PlacedGhost[] = segments.flatMap((p) => {
        const spans = ghostSpans(tl, p.seg)
        if (spans.length === 0) return []
        const before = spans.find((g) => g.before)
        const after = spans.find((g) => !g.before)
        const from = before ? index.get(before.beg)! : p.from
        const to = after ? Math.max(index.get(after.end) ?? count, p.to + 1) : p.to
        if (segments.some((o) => o !== p && o.from < to && o.to > from)) return []
        return [{ seg: p.seg, from, to, at: before ? new Date(before.beg).toISOString() : null }]
      })
      return { row: row++, captions: lane.segments.some((seg) => !!seg.event), segments, ghosts }
    })
    if (lanes.length > 0) wagons.push({ wagon, row: first, lanes })
  }

  // условия на положение моментов: подписи одной полосы не налезают друг на друга, участок не уже своего текста;
  // подписи разных полос друг другу не мешают - они в разных строках
  const edges = Array.from({ length: count }, () => [] as { from: number; min: number }[])
  const tails: { from: number; min: number }[] = []
  for (const lane of [...(route ? [route] : []), ...wagons.flatMap((w) => w.lanes)]) {
    // время стоит над блоком, описание события - под ним: время мешает только времени, описание - только описанию
    const items = lane.segments.map((p, i) => {
      const inset = barInsets(p, lane.segments[i + 1])
      const text = measure.segment(p.seg) + inset.left + inset.right
      // наш маршрут рейса: над блоком время отправления (слева) и прибытия (справа) - блок не уже их с отступом; у
      // выреза времени нет
      const isRoute = lane === route
      const routeTimes = [
        p.seg.departureStation === null ? null : p.seg.dbeg,
        p.seg.arrivalStation === null ? null : p.seg.dend,
      ].flatMap((iso) => (iso ? [measure.time(iso) + ROUTE_TIMES_GAP / 2] : []))
      const width = isRoute
        ? Math.max(
            text,
            routeTimes.reduce((sum, w) => sum + w, 0),
          )
        : text
      const cap = p.seg.event ? measure.caption(p.seg) : 0
      // время события: место считается от границы колонок вправо (у первой колонки - от её края); с transform время
      // сдвинуто влево на полширины, но места ему хватает и в соседнем участке
      // несколько событий одного времени - черты подряд: место под каждую следующую
      const extra = Math.max(0, (p.seg.events?.length ?? 0) - 1) * EVENT_STEP
      const gap = p.seg.event && p.from !== 0 ? EVENT_GAP + extra : 0
      return {
        p,
        width,
        timeLeft: 0,
        // над частями маршрута рейса окна времени начала может не быть, его место учтено в ширине блока
        timeRight: isRoute ? 0 : gap + Math.max(TIME_W, measure.time(p.seg.event?.dt ?? p.seg.dbeg) + TIME_PAD),
        // описание стоит по центру границы колонок: по половине в обе стороны; у первой колонки - целиком вправо
        capLeft: p.from === 0 ? 0 : cap / 2,
        capRight: p.from === 0 ? cap : cap / 2,
      }
    })
    // подпись отправления над частью рейса без вагона — не уже своего времени; рейс до правого края ленты — место справа
    for (const g of lane.ghosts) {
      if (!g.at) continue
      const min = Math.max(TIME_W, measure.time(g.at) + TIME_PAD)
      if (g.to >= count) tails.push({ from: g.from, min })
      else edges[g.to]!.push({ from: g.from, min })
    }
    items.forEach((a, i) => {
      if (a.p.to >= count) tails.push({ from: a.p.from, min: Math.max(a.width, a.timeRight, a.capRight) })
      else edges[a.p.to]!.push({ from: a.p.from, min: a.width })
      for (const b of items.slice(i + 1)) {
        const time = a.timeRight + b.timeLeft + GAP
        const caption = a.p.seg.event && b.p.seg.event ? a.capRight + b.capLeft + GAP : 0
        edges[b.p.from]!.push({ from: a.p.from, min: Math.max(time, caption) })
      }
    })
  }

  // выноски одной линии: подписи прижаты к ней с обеих сторон (последняя справа), поэтому слева от линии нужно место под
  // все предыдущие подписи, справа - под остальные
  const callouts = (
    [
      // прибытие, совпавшее с операцией, не показывается; текущее время - в выноске операции
      ['arrival', sameMinute(operationAt, arrivalAt) ? null : arrivalAt],
      ['op', operationAt],
      ['now', sameMinute(operationAt, tl.now) ? null : tl.now],
    ] as [CalloutKind, string | null][]
  )
    .flatMap(([kind, iso]) => (inPeriod(tl, iso) ? [{ kind, at: momentIndex(times, iso) }] : []))
    .sort((a, b) => a.at - b.at)
  const before = new Array<number>(count).fill(0)
  const roomOf = (list: typeof callouts) =>
    list.reduce((sum, c) => sum + measure.callout(c.kind) + CALLOUT_GAP, 0) - CALLOUT_GAP / 2
  // лента не уже всех подписей выносок
  if (callouts.length > 0) tails.push({ from: 0, min: roomOf(callouts) })
  callouts.forEach((c, i) => {
    if (callouts[i - 1]?.at !== c.at || callouts[i + 1]?.at === c.at) return
    before[c.at] = roomOf(callouts.slice(0, i))
    tails.push({ from: c.at, min: roomOf(callouts.slice(i)) })
  })

  const starts = new Array<number>(count).fill(0)
  for (let k = 1; k < count; k++) {
    let x = Math.max(starts[k - 1]! + STEP, before[k]!)
    for (const e of edges[k]!) x = Math.max(x, starts[e.from]! + e.min)
    starts[k] = x
  }
  let total = count > 0 ? starts[count - 1]! + STEP : 0
  for (const e of tails) total = Math.max(total, starts[e.from]! + e.min)
  const widths = starts.map((x, k) => (k + 1 < count ? starts[k + 1]! : total) - x)

  // выноска стоит на границе колонки своей минуты (timelineTimes): совпавшие до минуты - на одной
  const calloutX = (iso: string | null) => (inPeriod(tl, iso) ? starts[momentIndex(times, iso)]! : null)
  const now = calloutX(tl.now)
  const op = calloutX(operationAt)
  const arrival = calloutX(arrivalAt)
  return { count, widths, starts, total, wagons, route, now, op, arrival }
}

/** Подпись выноски (или блок подписей одной линии): место, на котором она должна стоять, и полуширина, rem. */
export interface CalloutLabel {
  x: number
  half: number
  /** стоит на своём месте: расходятся с ней только соседние */
  fixed: boolean
}

/**
 * Сдвиги подписей выносок от своих линий, rem: подписи стоят по порядку линий и не налезают друг на друга, соседние
 * расходятся поровну, а от закреплённой (fixed) отодвигается только другая; за края (start…total, start — поле слева от
 * ленты, отрицательное) не выходят. labels — по возрастанию x.
 */
export function calloutShifts(labels: CalloutLabel[], gap: number, start: number, total: number): number[] {
  const last = labels.length - 1
  if (last < 0) return []
  // наименьшее расстояние от первой подписи до каждой, между серединами
  const offsets = [0]
  for (let i = 1; i <= last; i++) offsets.push(offsets[i - 1]! + labels[i - 1]!.half + gap + labels[i]!.half)
  // без этих расстояний места подписей должны не убывать: нарушившие порядок объединяются и стоят по своему среднему
  // (закреплённая почти целиком его и определяет)
  const groups: { sum: number; weight: number; count: number }[] = []
  labels.forEach((l, i) => {
    const weight = l.fixed ? 1000 : 1
    let group = { sum: (l.x - offsets[i]!) * weight, weight, count: 1 }
    for (let prev = groups.at(-1); prev && prev.sum / prev.weight > group.sum / group.weight; prev = groups.at(-1)) {
      groups.pop()
      group = {
        sum: prev.sum + group.sum,
        weight: prev.weight + group.weight,
        count: prev.count + group.count,
      }
    }
    groups.push(group)
  })
  const base = groups.flatMap((g) => new Array<number>(g.count).fill(g.sum / g.weight))
  const min = start + labels[0]!.half
  const max = total - labels[last]!.half - offsets[last]!
  // не помещаются все - важнее левый край: вправо лента прокручивается
  return labels.map((l, i) => Math.max(min, Math.min(max, base[i]!)) + offsets[i]! - l.x)
}

/** Отметка вагонов в колонке «Вагон»: отмечен ли вагон, почему нельзя отметить (пусто — можно), отметить или снять. */
export interface TimelinePick {
  checked(wagon: number): boolean
  block(wagon: number): string
  toggle(wagon: number): void
  /** замок вместо отметки, причина — подсказкой; пусто или не задано — отметка */
  locked?(wagon: number): string
}
