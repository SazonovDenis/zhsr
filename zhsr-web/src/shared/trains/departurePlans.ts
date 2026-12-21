import type { CompositionChange, TripComposition } from '@/api/composition'
import { changeStation } from '@/api/composition'
import { t } from '@/boot/i18n'
import { dictManager } from '@/shared/dict/DictManager'
import { formatDateTime } from '@/shared/format'
import { isAttach, isFact, isWaiting } from './trainJournal'

/**
 * Прицепка или отцепка, которая по плану должна была быть выполнена до отправления маршрута рейса, а к отправке не
 * была.
 */
export interface DepartureIssue {
  /** вагон — wagon.id */
  wagon: number
  attach: boolean
  /** позиция прицепки по плану (у выполненной позже — фактическая), с 1; null — отцепка или позиция не задана */
  seq: number | null
  /** плановое время, у выполненной позже — время факта, мс */
  time: number
  /** что не так — готовый текст (переведён) */
  text: string
  /** пояснения: что за план и почему он обязателен к отправлению — готовые тексты (переведены) */
  details: string[]
}

/** Отправленный маршрут рейса. */
export interface DepartedTrip {
  /** маршрут рейса — trip_route.id */
  id: number
  /** номер маршрута */
  routeNumber: string
  /** фактическое отправление, ISO */
  departedDt: string
  /** плановое отправление, ISO */
  plannedDt: string
  /** остановка отправления — route_station.id; null — у маршрута нет остановок */
  departureRouteStation: number | null
}

/**
 * Невыполненные к отправлению планы отправленного маршрута рейса (Ф-ПОЕ-02). До отправления должны быть выполнены планы
 * маршрута рейса на станции отправления. Ожидающий такой план — «не выполнен», выполненный фактом позже отправления —
 * «с опозданием». Отменённый план ничего не требует. Смена порядка вагонов не учитывается.
 */
export function departureIssues(card: TripComposition, trip: DepartedTrip): DepartureIssue[] {
  const required = (c: CompositionChange) =>
    c.tripRoute?.id === trip.id && c.routeStation === trip.departureRouteStation
  // что требовал план и к чему он относится
  const planLines = (c: CompositionChange) => {
    const station = dictManager.getValue('Station', changeStation(c))
    const action = !isAttach(c)
      ? t('План: отцепить на станции {station}', { station })
      : c.num === null
        ? t('План: прицепить на станции {station}', { station })
        : t('План: прицепить на станции {station}, номер в составе {num}', { station, num: c.num })
    return [action, t('План маршрута {number}', { number: trip.routeNumber })]
  }
  const departed = t('Маршрут {number} отправлен {time}', {
    number: trip.routeNumber,
    time: formatDateTime(trip.departedDt),
  })
  return card.changes.flatMap((c) => {
    if (!c.wagon) return []
    const attach = isAttach(c)
    if (isWaiting(c)) {
      if (!required(c)) return []
      const text = attach ? 'Не прицеплен по плану на {time}' : 'Не отцеплен по плану на {time}'
      return [
        {
          wagon: c.wagon.id,
          attach,
          seq: c.seq,
          time: Date.parse(c.dt),
          text: t(text, { time: formatDateTime(c.dt) }),
          details: [...planLines(c), departed],
        },
      ]
    }
    const late =
      isFact(c) &&
      c.tripRouteWagonChangePlan !== null &&
      c.planDt !== null &&
      Date.parse(c.dt) > Date.parse(trip.departedDt)
    if (!late || !required(c)) return []
    const text = attach ? 'Прицеплен позже: {time}' : 'Отцеплен позже: {time}'
    return [
      {
        wagon: c.wagon.id,
        attach,
        seq: c.seq,
        time: Date.parse(c.dt),
        text: t(text, { time: formatDateTime(c.dt) }),
        details: [...planLines(c), t('Время по плану {time}', { time: formatDateTime(c.planDt) }), departed],
      },
    ]
  })
}
