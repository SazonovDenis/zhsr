import { date } from 'quasar'

import type { RouteOption, RoutePoint } from '@/api/routes'
import { t } from '@/boot/i18n'
import { dictManager } from '@/shared/dict/DictManager'
import { sameNode } from '@/shared/section'

/** Маршрут рейса в диалоге рейса. */
export interface DraftRoute {
  /** ключ строки диалога */
  key: string
  /** маршрут рейса — trip_route.id; null — новый */
  id: number | null
  /** маршрут — id маршрута; null — ещё не выбран */
  route: number | null
  /** плановое отправление — время браузера без пояса «2026-11-24T19:07»; null — не задано */
  plannedDt: string | null
  /** маршрут рейса отправлен или отменён: не правится и не переставляется */
  locked: boolean
  /** маршрут рейса отменён: в проверках и схеме не участвует */
  cancelled: boolean
}

/** Расписание маршрута для проверок: остановки и когда маршрут бывает на них. */
export interface RouteSchedule {
  /** остановки по порядку — id справочника Station */
  stops: number[]
  /** все станции по порядку: остановки и станции следования — id справочника Station */
  stations: number[]
  /** прибытие на остановку от отправления с начальной станции, мин, по порядку stops; у начальной — 0 */
  arrivals: number[]
  /** время в пути, мин */
  duration: number
  /** отправление с начальной станции, мин от полуночи; null — в маршруте не задано */
  departureMin: number | null
}

/** Расписание маршрута по его точкам: время остановок от отправления с начальной станции, с переходом через полночь. */
export function routeSchedule(points: RoutePoint[]): RouteSchedule {
  const stops: number[] = []
  const arrivals: number[] = []
  // время с отправления с начальной станции, мин; prev — время последнего отправления от полуночи
  let acc = 0
  let prev: number | null = null
  for (const p of points) {
    if (prev === null) {
      if (p.haveStop) {
        stops.push(p.station)
        arrivals.push(0)
      }
      prev = p.departureMin ?? p.arrivalMin
      continue
    }
    const arr = p.arrivalMin ?? p.departureMin
    if (arr === null) continue
    acc += (arr - prev + 1440) % 1440
    if (p.haveStop) {
      stops.push(p.station)
      arrivals.push(acc)
    }
    if (p.departureMin !== null) {
      acc += (p.departureMin - arr + 1440) % 1440
      prev = p.departureMin
    } else prev = arr
  }
  return {
    stops,
    stations: points.map((p) => p.station),
    arrivals,
    duration: arrivals.at(-1) ?? 0,
    departureMin: points[0]?.departureMin ?? null,
  }
}

const MINUTE = 60_000

/**
 * Маршруты, которые можно выбрать в строке index: начинаются на промежуточной или конечной остановке (в её узле)
 * одного из маршрутов рейса перед ней. У первой строки и когда перед строкой нет выбранных неотменённых маршрутов —
 * все. Во всех строках — только маршруты, которые действуют в период маршрута рейса (activeFor). Выбранный в строке маршрут остаётся в списке, даже если не подходит: ошибка о нём — в полосе ошибок.
 */
export function compatibleOptions(routes: DraftRoute[], index: number, options: RouteOption[]): RouteOption[] {
  const prevStops = routes
    .slice(0, index)
    .filter((x) => x.route !== null && !x.cancelled)
    .flatMap((x) => options.find((o) => o.id === x.route)?.stops.slice(1) ?? [])
  const own = routes[index]?.route ?? null
  // время строки, а пока его нет — первое заданное время маршрутов перед ней
  const at =
    routes[index]?.plannedDt ??
    routes
      .slice(0, index)
      .map((x) => x.plannedDt)
      .find((x) => x !== null) ??
    null
  return options.filter((o) => {
    if (o.id === own) return true
    if (!activeFor(o, at)) return false
    if (prevStops.length === 0) return true
    const start = o.stops[0]
    return start !== undefined && prevStops.some((s) => sameNode(s, start))
  })
}

/**
 * Действует ли маршрут в период маршрута рейса: даты от планового отправления до прибытия по плану пересекаются с
 * периодом действия маршрута. Время не задано — действует. Текущая дата не участвует: план вносится и задним числом.
 */
export function activeFor(option: RouteOption, plannedDt: string | null): boolean {
  if (!plannedDt) return true
  const dep = new Date(plannedDt).getTime()
  const from = date.formatDate(dep, 'YYYY-MM-DD')
  const to = date.formatDate(dep + option.duration * MINUTE, 'YYYY-MM-DD')
  return option.dbeg.slice(0, 10) <= to && (option.dend === null || option.dend.slice(0, 10) >= from)
}

/**
 * Когда маршрут рейса from бывает на станции station (её узле) на промежуточной или конечной остановке, мс; маршрута
 * или времени нет, или такой остановки нет — null.
 */
export function timeAt(from: DraftRoute, schedule: RouteSchedule | undefined, station: number): number | null {
  if (!schedule || !from.plannedDt) return null
  // начальная остановка не считается: маршрут, который начинается там же, не продолжает from
  const i = schedule.stops.findIndex((s, k) => k > 0 && sameNode(s, station))
  if (i < 0) return null
  return new Date(from.plannedDt).getTime() + schedule.arrivals[i]! * MINUTE
}

/**
 * Время по умолчанию для маршрута рейса index: когда предыдущие маршруты рейса бывают на его начальной станции — у
 * ближайшего такого маршрута; у первого и без такого — null.
 */
export function defaultTime(routes: DraftRoute[], index: number, schedules: Map<number, RouteSchedule>): number | null {
  const own = routes[index]
  const start = own?.route ? schedules.get(own.route)?.stops[0] : undefined
  if (start === undefined) return null
  for (let j = index - 1; j >= 0; j--) {
    const r = routes[j]!
    if (r.cancelled) continue
    const at = r.route ? timeAt(r, schedules.get(r.route), start) : null
    if (at !== null) return at
  }
  return null
}

/**
 * Время по умолчанию для первого маршрута нового рейса: завтра во время отправления маршрута с начальной станции, время
 * браузера без пояса; отправление в маршруте не задано — null.
 */
export function defaultFirstTime(schedule: RouteSchedule | undefined): string | null {
  const min = schedule?.departureMin ?? null
  if (min === null) return null
  const now = new Date()
  const at = new Date(now.getFullYear(), now.getMonth(), now.getDate() + 1, 0, min % 1440)
  return date.formatDate(at, 'YYYY-MM-DDTHH:mm')
}

/**
 * Ошибки рейса (Ф-РЕЙ-01): время не задано; маршрут не начинается на остановке ни одного маршрута перед ним
 * (та же станция или станция того же участка); время раньше, чем маршрут перед ним бывает на начальной станции.
 * routes — без пустых строк (строка без маршрута считается отсутствующей).
 * Справочник Station загружает вызывающий; расписания — по выбранным маршрутам.
 */
export function draftErrors(
  routes: DraftRoute[],
  schedules: Map<number, RouteSchedule>,
  numberOf: (route: number) => string,
): string[] {
  const res: string[] = []
  routes.forEach((r, i) => {
    if (r.cancelled || r.route === null) return
    if (!r.plannedDt) {
      res.push(t('Маршрут {number}: укажите плановое отправление', { number: numberOf(r.route) }))
      return
    }
    if (routes.slice(0, i).every((x) => x.cancelled)) return
    const schedule = schedules.get(r.route)
    if (!schedule) return
    const start = schedule.stops[0]
    if (start === undefined) return
    const prev = routes.slice(0, i).filter((x) => x.route !== null && !x.cancelled)
    const links = prev.flatMap((x) => {
      const at = timeAt(x, schedules.get(x.route!), start)
      return at === null ? [] : [at]
    })
    if (links.length === 0) {
      res.push(
        t(
          'Маршрут {number} не продолжает ни один маршрут перед ним: станции {station} нет на их промежуточных и конечных остановках',
          {
            number: numberOf(r.route),
            station: dictManager.getValue('Station', start),
          },
        ),
      )
      return
    }
    const earliest = Math.min(...links)
    if (new Date(r.plannedDt).getTime() < earliest)
      res.push(
        t('Маршрут {number}: отправление раньше, чем маршруты перед ним бывают на станции {station}', {
          number: numberOf(r.route),
          station: dictManager.getValue('Station', start),
        }),
      )
  })
  return res
}
