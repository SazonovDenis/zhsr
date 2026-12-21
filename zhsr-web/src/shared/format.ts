import { i18n, t } from '@/boot/i18n'
import { MONTHS_SHORT } from '@/shared/locale'

const pad = (n: number) => String(n).padStart(2, '0')

function monthName(d: Date): string {
  return MONTHS_SHORT[i18n.global.locale.value][d.getMonth()]!
}

/**
 * День для показа: «20 дек»; год — «20 дек 2025»: withYear — всегда, иначе только если год не текущий. Пробелы
 * неразрывные: месяц не отрывается от числа переносом строки.
 */
export function formatDay(d: Date, withYear = false): string {
  const year = withYear || d.getFullYear() !== new Date().getFullYear() ? `\u00a0${d.getFullYear()}` : ''
  return `${d.getDate()}\u00a0${monthName(d)}${year}`
}

/** Дата ISO «2026-10-30» (или начало ISO-момента) для показа с годом: «30 окт 2026»; пусто — прочерк. */
export function formatIsoDate(iso: string | null | undefined): string {
  if (!iso) return '—'
  const [y, m, d] = iso.slice(0, 10).split('-').map(Number)
  return formatDay(new Date(y!, m! - 1, d), true)
}

/** Время «21:00». */
export function formatClock(d: Date): string {
  return `${pad(d.getHours())}:${pad(d.getMinutes())}`
}

/**
 * Дата и время для показа: «28 окт 21:00»; год показывается, только если он не текущий. Пусто — прочерк. Между датой
 * и временем — неразрывный пробел: дата не отделяется от времени переносом строки.
 */
export function formatDateTime(iso: string | null | undefined): string {
  if (!iso) return '—'
  const d = new Date(iso)
  return `${formatDay(d)}\u00a0${formatClock(d)}`
}

/**
 * Момент в ISO с часовым поясом браузера: «2026-10-29T07:05:00+05:00». Сервер принимает время только с поясом.
 */
export function isoDateTime(d: Date): string {
  const offset = -d.getTimezoneOffset()
  const sign = offset >= 0 ? '+' : '-'
  const abs = Math.abs(offset)
  return (
    `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}` +
    `T${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}` +
    `${sign}${pad(Math.floor(abs / 60))}:${pad(abs % 60)}`
  )
}

/**
 * Начало календарного дня в поясе браузера, ISO с поясом. day — ISO-дата «2026-10-30»; addDays — сдвиг в днях: начало
 * следующего дня — граница «по день включительно».
 */
export function dayStart(day: string, addDays = 0): string {
  const [y, m, d] = day.split('-').map(Number)
  return isoDateTime(new Date(y!, m! - 1, d! + addDays))
}

/** Округлить часы до двух знаков после запятой. */
export function roundHours(hours: number): number {
  return Math.round(hours * 100) / 100
}

/** Часы числом, не больше двух знаков после запятой: «2,5»; null — прочерк. */
export function formatHours(hours: number | null): string {
  if (hours === null) return '—'
  return new Intl.NumberFormat(i18n.global.locale.value, { maximumFractionDigits: 2 }).format(hours)
}

/** Пробелы неразрывные: длительность «4 час 37 мин» не рвётся переносом строки. */
export function noBreak(text: string): string {
  return text.replace(/ /g, '\u00a0')
}

/** Дробные часы — часы и минуты: 2.5 → «2:30». */
export function formatHoursMinutes(hours: number): string {
  const minutes = Math.round(hours * 60)
  return `${Math.floor(minutes / 60)}:${pad(minutes % 60)}`
}

/** Сравнить тексты для сортировки по языку интерфейса; числа внутри текста — по величине. */
export function compareText(a: string, b: string): number {
  return collator(i18n.global.locale.value).compare(a, b)
}

const collators = new Map<string, Intl.Collator>()

function collator(locale: string): Intl.Collator {
  let res = collators.get(locale)
  if (!res) collators.set(locale, (res = new Intl.Collator(locale, { numeric: true })))
  return res
}

/** Целое число с разбивкой на тысячи пробелом: 1234567 → «1 234 567». */
export function formatThousands(value: number): string {
  return String(value).replace(/\B(?=(\d{3})+(?!\d))/g, ' ')
}

/** Число вагонов с согласованным словом на языке интерфейса: 1 → «1 вагон», 3 → «3 вагона», 5 → «5 вагонов». */
export function formatWagons(n: number): string {
  return t('{n} вагонов', n)
}
