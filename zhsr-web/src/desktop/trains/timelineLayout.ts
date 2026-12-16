import type { TimelineSegment, TimelineWagon, WagonTimeline } from '@/api/timeline'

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

/** Полоса вагона в сетке: строка и участки. */
export interface PlacedLane {
  row: number
  /** у полосы есть события: под блоками место для описаний */
  captions: boolean
  segments: PlacedSegment[]
}

export interface PlacedWagon {
  wagon: TimelineWagon
  /** первая строка вагона (с 1) и число его полос */
  row: number
  lanes: PlacedLane[]
}

/** Ширины подписей, rem: текст участка (в рейсе или в расположении) и описание события. */
export interface Measure {
  segment: (seg: TimelineSegment) => number
  caption: (event: NonNullable<TimelineSegment['event']>) => number
}

export interface TimelineLayout {
  /** число колонок */
  count: number
  /** ширина колонок, rem; сумма - total */
  widths: number[]
  /** начало каждой колонки от начала колонок, rem */
  starts: number[]
  total: number
  wagons: PlacedWagon[]
  /** положение настоящего момента от начала колонок, rem; null - вне периода */
  now: number | null
  /** положение планируемой в окне операции, rem; null - нет или вне периода */
}

/** Ширина подписи времени «15.12 09:18», rem. */
const TIME_W = 5.2
/** Отступ времени и подписи события от границы колонок, rem. */
const EVENT_GAP = 0.35
/** Запас между подписями соседних моментов, rem. */
const GAP = 0.6
/** Наименьшее расстояние между соседними моментами, rem: чтобы линии и черты разных вагонов не сливались. */
const STEP = 3

/** Различные моменты таймлайна по возрастанию, мс: границы участков и текущее время, если оно в периоде. */
export function timelineTimes(tl: WagonTimeline): number[] {
  const set = new Set<number>()
  for (const w of tl.wagons)
    for (const lane of w.lanes)
      for (const s of lane.segments) {
        set.add(Date.parse(s.dbeg))
        if (s.dend) set.add(Date.parse(s.dend))
      }
  // текущее время - такой же момент, как остальные: от соседних его отделяет тот же минимальный зазор
  const now = Date.parse(tl.now)
  if (now >= Date.parse(tl.from) && now <= Date.parse(tl.to)) set.add(now)
  return [...set].sort((a, b) => a - b)
}

export function layoutTimeline(tl: WagonTimeline, measure: Measure): TimelineLayout {
  const times = timelineTimes(tl)
  const count = times.length
  const index = new Map(times.map((x, i) => [x, i]))
  let row = 1
  const wagons: PlacedWagon[] = []
  for (const wagon of tl.wagons) {
    const first = row
    const lanes: PlacedLane[] = wagon.lanes.map((lane) => ({
      row: row++,
      captions: lane.segments.some((seg) => !!seg.event),
      segments: lane.segments.map((seg) => {
        const from = index.get(Date.parse(seg.dbeg))!
        const to = seg.dend ? Math.max(index.get(Date.parse(seg.dend))!, from + 1) : count
        return { seg, from, to }
      }),
    }))
    if (lanes.length > 0) wagons.push({ wagon, row: first, lanes })
  }

  // условия на положение моментов: подписи одной полосы не налезают друг на друга, участок не уже своего текста;
  // подписи разных полос друг другу не мешают - они в разных строках
  const edges = Array.from({ length: count }, () => [] as { from: number; min: number }[])
  const tails: { from: number; min: number }[] = []
  for (const w of wagons)
    for (const lane of w.lanes) {
      // время стоит над блоком, описание события - под ним: время мешает только времени, описание - только описанию
      const items = lane.segments.map((p) => {
        const width = measure.segment(p.seg)
        const cap = p.seg.event ? measure.caption(p.seg.event) : 0
        // событие: время и описание стоят в своём участке, от границы колонок вправо (у первой колонки - от её края);
        // с transform они сдвинуты влево на полширины, но места подписям хватает и в соседнем участке
        const gap = p.seg.event && p.from !== 0 ? EVENT_GAP : 0
        return {
          p,
          width,
          timeLeft: 0,
          timeRight: gap + TIME_W,
          capLeft: 0,
          capRight: p.seg.event ? gap + cap : 0,
        }
      })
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

  const starts = new Array<number>(count).fill(0)
  for (let k = 1; k < count; k++) {
    let x = starts[k - 1]! + STEP
    for (const e of edges[k]!) x = Math.max(x, starts[e.from]! + e.min)
    starts[k] = x
  }
  let total = count > 0 ? starts[count - 1]! + STEP : 0
  for (const e of tails) total = Math.max(total, starts[e.from]! + e.min)
  const widths = starts.map((x, k) => (k + 1 < count ? starts[k + 1]! : total) - x)

  // текущее время - свой момент: стоит на границе своей колонки
  const nowAt = index.get(Date.parse(tl.now))
  const now = nowAt === undefined ? null : starts[nowAt]!
  return { count, widths, starts, total, wagons, now }
}

/** Отметка вагонов в колонке «Вагон»: отмечен ли вагон, почему нельзя отметить (пусто — можно), отметить или снять. */
export interface TimelinePick {
  checked(wagon: number): boolean
  block(wagon: number): string
  toggle(wagon: number): void
}
