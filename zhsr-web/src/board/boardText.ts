import type { BoardRow, BoardTrip } from '@/api/board'
import { BoardKind, BoardState, BoardTrainStatus } from '@/api/board'
import { t } from '@/boot/i18n'

/** Тексты и время табло. Время — местное время станций: Казахстан, одно на всю сеть. */

const ZONE = 'Asia/Almaty'
const MIN = 60_000

/** С какого опоздания, минут, поезд считается опаздывающим. */
export const LATE_MIN = 5

const timeFormat = new Intl.DateTimeFormat('ru-RU', { timeZone: ZONE, hour: '2-digit', minute: '2-digit' })
const dayFormat = new Intl.DateTimeFormat('ru-RU', { timeZone: ZONE, day: 'numeric', month: 'long' })
const dateFormat = new Intl.DateTimeFormat('ru-RU', { timeZone: ZONE, day: 'numeric', month: 'long', weekday: 'long' })
const dayKeyFormat = new Intl.DateTimeFormat('en-CA', { timeZone: ZONE })

/** Часы и минуты. */
export function fmtTime(iso: string | number): string {
  return timeFormat.format(new Date(iso))
}

/** День и месяц: «5 декабря». */
export function fmtDay(iso: string | number): string {
  return dayFormat.format(new Date(iso))
}

/** День, месяц и день недели: «5 декабря, суббота». */
export function fmtDate(iso: string | number): string {
  return dateFormat.format(new Date(iso))
}

/** Календарный день для сравнения: два момента одного дня дают одну строку. */
export function dayKey(iso: string | number): string {
  return dayKeyFormat.format(new Date(iso))
}

/** Длительность: «12 мин», «2 ч 05 мин». */
export function fmtDuration(ms: number): string {
  const min = Math.max(1, Math.round(ms / MIN))
  if (min < 60) return t('{n} мин', { n: min })
  if (min % 60 === 0) return t('{h} ч', { h: min / 60 })
  return t('{h} ч {m} мин', { h: Math.floor(min / 60), m: String(min % 60).padStart(2, '0') })
}

/** «позже на 25 мин». */
export function fmtDelay(min: number): string {
  if (min < 60) return t('позже на {n} мин', { n: min })
  if (min % 60 === 0) return t('позже на {h} ч', { h: min / 60 })
  return t('позже на {h} ч {m} мин', { h: Math.floor(min / 60), m: String(min % 60).padStart(2, '0') })
}

/** Опоздание не меньше LATE_MIN. */
export function isLate(delayMin: number): boolean {
  return delayMin >= LATE_MIN
}

/** Состояние рейса под временем: Вовремя, позже на N мин, Отменён. */
export interface RowWord {
  text: string
  /** ok — вовремя, late — опаздывает, cancel — отменён */
  tone: 'ok' | 'late' | 'cancel'
}

export function rowWord(row: { state: number; delayMin: number }): RowWord {
  if (row.state === BoardState.CANCELLED) return { text: t('Отменён'), tone: 'cancel' }
  // «позже на» и время — в две строки: колонка времени узкая
  if (isLate(row.delayMin)) return { text: fmtDelay(row.delayMin).replace(/^(\D+?) (?=\d)/, '$1\n'), tone: 'late' }
  return { text: t('Вовремя'), tone: 'ok' }
}

/**
 * Плашка события на станции. boarding — яркая «Посадка», arriving — «Прибывает», wait — «Ожидается»,
 * arrived — «Прибыл», gone — «Отправился». Оборотный рейс, уже ушедший со станции, — «Вернётся» (как arriving).
 */
export interface RowBadge {
  text: string
  tone: 'boarding' | 'arriving' | 'wait' | 'arrived' | 'gone'
}

export function rowBadge(row: BoardRow, kind: number): RowBadge | null {
  const dep = kind === BoardKind.DEPARTURE
  if (row.state === BoardState.BOARDING) return { text: t('Посадка'), tone: 'boarding' }
  if (row.state === BoardState.PRESENT) return { text: t('На станции'), tone: 'arrived' }
  if (row.state === BoardState.DONE)
    return dep ? { text: t('Отправился'), tone: 'gone' } : { text: t('Прибыл'), tone: 'arrived' }
  if (row.state === BoardState.ARRIVING) return { text: t('Прибывает'), tone: 'arriving' }
  if (row.state === BoardState.RETURNING) return { text: t('Вернётся'), tone: 'arriving' }
  if (row.state === BoardState.SCHEDULED) return { text: t('Ожидается'), tone: 'wait' }
  return null
}

/** «Когда» из двух частей: что (отправление, прибытие) и когда (через 12 мин, 5 мин назад); пустые — нет. */
export function rowWhen(row: BoardRow, kind: number, now: number): [string, string] {
  const dep = kind === BoardKind.DEPARTURE
  const left = new Date(row.forecast).getTime() - now
  if (row.state === BoardState.CANCELLED || row.state === BoardState.PRESENT) return ['', '']
  if (row.state === BoardState.DONE) return ['', t('{time} назад', { time: fmtDuration(-left) })]
  // «через» и время — в две строки: колонка узкая
  return [
    dep ? t('отправление') : t('прибытие'),
    t('через {time}', { time: fmtDuration(left) }).replace(/^(\D+?) (?=\d)/, '$1\n'),
  ]
}

/** Где поезд: одна короткая строка; пусто — нечего сказать. */
export function rowWhere(row: BoardRow): string {
  if (row.state === BoardState.CANCELLED) return t('рейс не состоится')
  if (row.state === BoardState.DONE || row.state === BoardState.PRESENT) return ''
  if (row.distanceKm == null) return ''
  if (row.standsAt) return t('стоит в {station}, {km} км', { station: row.standsAt, km: row.distanceKm })
  return ''
}

/** Цвет по состоянию поезда: чёрный — не отправился, синий — посадка, оранжевый — с опозданием, зелёный — по графику. */
export function trainTone(status: number): 'wait' | 'boarding' | 'late' | 'ok' {
  if (status === BoardTrainStatus.BOARDING) return 'boarding'
  if (status === BoardTrainStatus.LATE) return 'late'
  if (status === BoardTrainStatus.ON_TIME) return 'ok'
  return 'wait'
}

/** За сколько минут до отправления с начальной станции начинается посадка (как на сервере). */
const BOARDING_MIN = 30

/**
 * Состояние поезда на станции seq рейса: не отправился — ожидание, на начальной станции за BOARDING_MIN минут —
 * посадка; в пути — по опозданию на этой станции: с опозданием либо по графику.
 */
export function stopTrainStatus(trip: BoardTrip, seq: number, now: number): number {
  const stop = trip.stops.find((s) => s.seq === seq)
  if (!stop || trip.cancelled) return BoardTrainStatus.WAITING
  if (!trip.departed) {
    const out = stop === trip.stops[0] ? stop.forecastDeparture : null
    return out && new Date(out).getTime() - now <= BOARDING_MIN * MIN
      ? BoardTrainStatus.BOARDING
      : BoardTrainStatus.WAITING
  }
  const plan = stop.arrival ?? stop.departure
  const forecast = stop.forecastArrival ?? stop.forecastDeparture
  if (!plan || !forecast) return trip.trainStatus
  const delay = Math.round((new Date(forecast).getTime() - new Date(plan).getTime()) / MIN)
  return delay >= LATE_MIN ? BoardTrainStatus.LATE : BoardTrainStatus.ON_TIME
}
