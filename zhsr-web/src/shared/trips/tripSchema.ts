import { sameNode } from '@/shared/section'

/** Маршрут рейса для схемы рейса. */
export interface SchemaRoute {
  /** ключ маршрута рейса: trip_route.id, у нового маршрута в диалоге — свой ключ */
  key: string
  routeNumber: string
  /** остановки маршрута по порядку — id справочника Station */
  stops: number[]
  /** время остановок по расписанию, мс, по порядку stops: у начальной отправление, у остальных прибытие; null — время
   * не задано */
  times: number[] | null
  /** маршрут рейса отменён: на схеме пунктиром */
  cancelled: boolean
}

/** Маршрут рейса на схеме: полоса и черта от начала до конца, rem от левого края схемы. */
export interface SchemaLine {
  route: SchemaRoute
  lane: number
  from: number
  to: number
}

/** Пунктир сочленения: по полосе (lane1 = lane2, от x1 до x2) или между полосами (x1 = x2), rem. */
export interface SchemaDash {
  x1: number
  x2: number
  lane1: number
  lane2: number
}

/** Развилка или слияние на маршруте: кружок на его полосе, rem; станция — в подсказке. */
export interface SchemaPoint {
  key: string
  x: number
  lane: number
  station: number
}

/**
 * Подпись схемы: по центру над чертой полосы (top — время, номер маршрута) или под ней (bottom — станция), rem.
 */
export interface SchemaLabel {
  key: string
  x: number
  lane: number
  row: 'top' | 'bottom'
  text: string
  bold: boolean
}

/** Схема рейса: маршруты по полосам, пунктиры, развилки и слияния, подписи, ширина (rem) и число полос. */
export interface SchemaLayout {
  lines: SchemaLine[]
  dashes: SchemaDash[]
  points: SchemaPoint[]
  labels: SchemaLabel[]
  width: number
  lanes: number
}

/** Тексты схемы: название станции, время, ширина текста подписи в rem (bold — номер маршрута). */
export interface SchemaText {
  station: (id: number) => string
  time: (ms: number | null) => string
  width: (text: string, bold: boolean) => number
}

/** Промежуток между подписями, rem. */
const PAD = 0.6
/** Наименьшая длина маршрута, rem. */
const MIN_ROUTE = 3
/** Наименьшая длина пунктира сочленения, rem. */
const JOIN = 1.2
/** Наименьший сдвиг события позже относительно события раньше, rem. */
const ORDER = 1.2
/** Промежуток сочленения на порядковой шкале (только для порядка и полос). */
const JOIN_KEY = 0.3

/** Узел схемы: остановка маршрута, у которой есть кружок — начало, конец, развилка или слияние. */
interface Node {
  route: number
  stop: number
  /** место на порядковой шкале: время или порядок */
  key: number
  /** ширина подписей над и под чертой, rem */
  top: number
  bottom: number
}

/**
 * Раскладка схемы рейса (Ф-РЕЙ-01).
 *
 * Строение. Маршрут, который начинается на конечной станции маршрута перед ним, продолжает его полосу; маршрут,
 * который начинается на промежуточной остановке, — ответвление на другой полосе, на маршруте перед ним — развилка.
 * Маршрут, который никто не продолжает со станции его прибытия, вливается в маршрут рейса, который проходит эту станцию
 * промежуточной остановкой не раньше его прибытия (без времени — идёт после него в рейсе), из таких — в ближайший по
 * времени; на том маршруте — слияние. Станции сравниваются по узлу: та же станция или станция того же участка;
 * начальная остановка маршрута перед ним не считается. Отменённые маршруты не продолжаются и не сливаются.
 *
 * Порядок. События упорядочены по плановому времени остановок (если время задано не у всех маршрутов — по порядку
 * маршрутов); событие позже — правее, одновременные — могут совпадать. По порядку маршруты раскладываются по полосам: занятое место — следующая полоса.
 *
 * Длины. Время не задаёт длину: каждая черта и каждый пунктир — наименьшей длины, при которой подписи (время над
 * кружком, номер маршрута, станция под кружком) не наезжают друг на друга и не сокращаются.
 */
export function layoutSchema(routes: SchemaRoute[], text: SchemaText): SchemaLayout {
  const timed =
    routes.length > 0 &&
    routes.every((r) => r.times !== null && r.stops.length > 0 && r.times.length === r.stops.length)
  const last = (r: number) => routes[r]!.stops.length - 1

  // строение: от чьей остановки маршрут начинается
  const parent: number[] = []
  const parentStop: number[] = []
  const continued = new Set<number>()
  routes.forEach((route, i) => {
    const start = route.stops[0] ?? null
    parent.push(-1)
    parentStop.push(-1)
    for (let j = i - 1; j >= 0 && start !== null; j--) {
      const b = routes[j]!
      if (b.cancelled) continue
      const n = b.stops.length
      if (n > 1 && sameNode(b.stops[n - 1]!, start)) {
        parent[i] = j
        parentStop[i] = n - 1
        break
      }
      const k = b.stops.findIndex((x, m) => m > 0 && sameNode(x, start))
      if (parent[i]! < 0 && k > 0) {
        parent[i] = j
        parentStop[i] = k
      }
    }
    if (parent[i]! >= 0 && parentStop[i] === last(parent[i]!) && !route.cancelled) continued.add(parent[i]!)
  })

  // порядковая шкала: время остановок; без времени — маршруты по порядку равными отрезками от места сочленения
  const keys: number[][] = []
  routes.forEach((route, i) => {
    if (timed) {
      keys.push(route.times!)
      return
    }
    const at = parent[i]! >= 0 ? keys[parent[i]!]![parentStop[i]!]! : null
    const base = at !== null ? at + JOIN_KEY : i === 0 ? 0 : Math.max(...keys.map((k) => k.at(-1) ?? 0)) + JOIN_KEY
    const n = route.stops.length
    keys.push(route.stops.map((_, k) => base + (n > 1 ? k / (n - 1) : 0)))
  })

  // слияния: маршрут, который никто не продолжает, — в маршрут, который проходит его конечную станцию позже
  const merges: { from: number; to: number; stop: number }[] = []
  routes.forEach((a, i) => {
    const end = a.stops.at(-1)
    if (a.cancelled || continued.has(i) || end === undefined) return
    const endKey = keys[i]!.at(-1)!
    let best: { j: number; k: number } | null = null
    routes.forEach((b, j) => {
      if (j === i || b.cancelled || (!timed && j < i)) return
      const n = b.stops.length
      const k = b.stops.findIndex((x, m) => m > 0 && m < n - 1 && sameNode(x, end))
      if (k < 0 || keys[j]![k]! < endKey) return
      if (best === null || keys[j]![k]! < keys[best.j]![best.k]!) best = { j, k }
    })
    if (best !== null) {
      const { j, k } = best as { j: number; k: number }
      merges.push({ from: i, to: j, stop: k })
    }
  })

  // полосы по порядковой шкале
  const lane: number[] = []
  const laneEnd: number[] = []
  routes.forEach((_, i) => {
    const p = parent[i]!
    const from = keys[i]![0] ?? 0
    const free = (l: number) => (laneEnd[l] ?? -Infinity) <= from
    const continues = p >= 0 && parentStop[i] === last(p)
    let l: number
    if (continues && free(lane[p]!)) l = lane[p]!
    else {
      l = 0
      // ответвление — не на полосе маршрута, от которого оно отходит
      while (!free(l) || (p >= 0 && !continues && l === lane[p])) l++
    }
    lane.push(l)
    laneEnd[l] = Math.max(keys[i]!.at(-1) ?? from, from)
  })

  // узлы: начало и конец маршрута, развилки и слияния на нём
  const stopsOf = routes.map((_, i) => new Set<number>([0, Math.max(0, last(i))]))
  routes.forEach((_, i) => {
    if (parent[i]! >= 0) stopsOf[parent[i]!]!.add(parentStop[i]!)
  })
  merges.forEach((m) => stopsOf[m.to]!.add(m.stop))
  const nodes: Node[] = []
  const nodeOf = new Map<string, number>()
  routes.forEach((route, i) => {
    for (const k of [...stopsOf[i]!].sort((a, b) => a - b)) {
      const end = k === 0 || k === last(i)
      const time = text.time(route.times?.[k] ?? null)
      nodeOf.set(`${i}:${k}`, nodes.length)
      nodes.push({
        route: i,
        stop: k,
        key: keys[i]![k] ?? 0,
        top: time ? text.width(time, false) : 0,
        bottom: end && route.stops[k] !== undefined ? text.width(text.station(route.stops[k]), false) : 0,
      })
    }
  })
  const node = (i: number, k: number) => nodeOf.get(`${i}:${k}`)!
  const routeNodes = routes.map((_, i) => nodes.map((n, idx) => (n.route === i ? idx : -1)).filter((x) => x >= 0))

  // ограничения: x[to] ≥ x[from] + gap
  const rules: { from: number; to: number; gap: number }[] = []
  const apart = (a: Node, b: Node) => Math.max((a.top + b.top) / 2, (a.bottom + b.bottom) / 2) + PAD
  routes.forEach((route, i) => {
    const own = routeNodes[i]!
    const numberW = text.width(route.routeNumber, true)
    own.slice(1).forEach((b, m) => {
      const a = own[m]!
      // номер маршрута — над первым отрезком маршрута
      const gap =
        m === 0
          ? Math.max(apart(nodes[a]!, nodes[b]!), nodes[a]!.top / 2 + numberW + nodes[b]!.top / 2 + 2 * PAD)
          : apart(nodes[a]!, nodes[b]!)
      rules.push({ from: a, to: b, gap })
    })
    if (own.length > 1) rules.push({ from: own[0]!, to: own.at(-1)!, gap: MIN_ROUTE })
    const p = parent[i]!
    if (p >= 0) rules.push({ from: node(p, parentStop[i]!), to: own[0]!, gap: JOIN })
  })
  merges.forEach((m) => rules.push({ from: node(m.from, last(m.from)), to: node(m.to, m.stop), gap: JOIN }))
  // маршруты одной полосы друг за другом: подписи конца и начала не наезжают
  const byLane = new Map<number, number[]>()
  routes.forEach((_, i) => byLane.set(lane[i]!, [...(byLane.get(lane[i]!) ?? []), i]))
  for (const list of byLane.values()) {
    list.sort((a, b) => keys[a]![0]! - keys[b]![0]!)
    list.slice(1).forEach((b, m) => {
      const a = list[m]!
      const ea = routeNodes[a]!.at(-1)!
      const sb = routeNodes[b]![0]!
      rules.push({ from: ea, to: sb, gap: Math.max(JOIN, apart(nodes[ea]!, nodes[sb]!)) })
    })
  }
  // порядок событий: позже — правее; каждое событие группы одного времени — правее каждого события группы перед ней
  const order = nodes.map((_, idx) => idx).sort((a, b) => nodes[a]!.key - nodes[b]!.key)
  const groups: number[][] = []
  order.forEach((idx, m) => {
    if (m === 0 || nodes[idx]!.key > nodes[order[m - 1]!]!.key) groups.push([idx])
    else groups.at(-1)!.push(idx)
  })
  groups.slice(1).forEach((group, m) => {
    for (const a of groups[m]!) for (const b of group) rules.push({ from: a, to: b, gap: ORDER })
  })

  // наименьшие места: самый длинный путь по ограничениям
  const x = nodes.map(() => 0)
  for (let pass = 0; pass <= nodes.length; pass++) {
    let changed = false
    for (const r of rules) {
      if (x[r.to]! < x[r.from]! + r.gap - 1e-9) {
        x[r.to] = x[r.from]! + r.gap
        changed = true
      }
    }
    if (!changed) break
  }

  const lines: SchemaLine[] = routes.map((route, i) => ({
    route,
    lane: lane[i]!,
    from: x[routeNodes[i]![0]!]!,
    to: x[routeNodes[i]!.at(-1)!]!,
  }))
  const dashes: SchemaDash[] = []
  const points: SchemaPoint[] = []
  routes.forEach((route, i) => {
    const p = parent[i]!
    if (p < 0) return
    const at = x[node(p, parentStop[i]!)]!
    if (lane[p] !== lane[i]) dashes.push({ x1: at, x2: at, lane1: lane[p]!, lane2: lane[i]! })
    dashes.push({ x1: at, x2: lines[i]!.from, lane1: lane[i]!, lane2: lane[i]! })
    if (parentStop[i] !== last(p))
      points.push({ key: `b-${route.key}`, x: at, lane: lane[p]!, station: routes[p]!.stops[parentStop[i]!]! })
  })
  merges.forEach((m) => {
    const at = x[node(m.to, m.stop)]!
    dashes.push({ x1: lines[m.from]!.to, x2: at, lane1: lane[m.from]!, lane2: lane[m.from]! })
    if (lane[m.from] !== lane[m.to]) dashes.push({ x1: at, x2: at, lane1: lane[m.from]!, lane2: lane[m.to]! })
    points.push({ key: `m-${routes[m.from]!.key}`, x: at, lane: lane[m.to]!, station: routes[m.to]!.stops[m.stop]! })
  })

  // подписи: время над каждым узлом, номер над первым отрезком маршрута, станция под началом и концом
  const labels: SchemaLabel[] = []
  nodes.forEach((n, idx) => {
    const route = routes[n.route]!
    const time = text.time(route.times?.[n.stop] ?? null)
    if (time)
      labels.push({
        key: `t-${idx}`,
        x: x[idx]!,
        lane: lane[n.route]!,
        row: 'top',
        text: time,
        bold: false,
      })
    if (n.bottom > 0)
      labels.push({
        key: `s-${idx}`,
        x: x[idx]!,
        lane: lane[n.route]!,
        row: 'bottom',
        text: text.station(route.stops[n.stop]!),
        bold: false,
      })
  })
  routes.forEach((route, i) => {
    const own = routeNodes[i]!
    const a = x[own[0]!]!
    const b = x[own[1] ?? own[0]!]!
    labels.push({
      key: `n-${i}`,
      x: (a + b) / 2,
      lane: lane[i]!,
      row: 'top',
      text: route.routeNumber,
      bold: true,
    })
  })

  // сдвиг: подписи у левого края не выходят за схему
  const half = (l: SchemaLabel) => text.width(l.text, l.bold) / 2
  const shift = Math.max(0, ...labels.map((l) => half(l) - l.x))
  for (const l of lines) {
    l.from += shift
    l.to += shift
  }
  for (const d of dashes) {
    d.x1 += shift
    d.x2 += shift
  }
  for (const pt of points) pt.x += shift
  for (const l of labels) l.x += shift
  const width = Math.max(0, ...lines.map((l) => l.to), ...labels.map((l) => l.x + half(l)))
  return { lines, dashes, points, labels, width, lanes: Math.max(1, laneEnd.length) }
}
