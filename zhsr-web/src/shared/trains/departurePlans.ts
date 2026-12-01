import type { TrainCard, TrainChange } from '@/api/trains'
import { t } from '@/boot/i18n'
import { dictManager } from '@/shared/dict/DictManager'
import { formatDateTime } from '@/shared/format'
import { tripRefDatedText } from '@/shared/trips/tripRefText'
import { isAttach, isFact, isWaiting } from './trainJournal'

/** Прицепка или отцепка, которая по плану должна была быть выполнена до отправления рейса, а к отправке не была. */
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

export interface DepartedTrip {
  id: number
  /** фактическое отправление, ISO */
  departedDt: string
  /** плановое отправление, ISO */
  plannedDt: string
  /** остановка отправления — route_station.id; null — у маршрута нет остановок */
  departureRouteStation: number | null
}

/**
 * Невыполненные к отправлению планы отправленного рейса (Ф-ПОЕ-02). До отправления должны быть выполнены планы рейса на
 * станции отправления и планы вне рейса со временем не позже планового отправления. Ожидающий такой план — «не
 * выполнен», выполненный фактом позже отправления — «с опозданием». Отменённый план ничего не требует. Смена порядка
 * вагонов не учитывается.
 */
export function departureIssues(card: TrainCard, trip: DepartedTrip): DepartureIssue[] {
  const required = (planDt: string, c: TrainChange) =>
    c.trip
      ? c.trip.id === trip.id && c.routeStation === trip.departureRouteStation
      : Date.parse(planDt) <= Date.parse(trip.plannedDt)
  // что требовал план и к чему он относится
  const planLines = (c: TrainChange) => {
    const station = dictManager.getValue('Station', c.station)
    const action = !isAttach(c)
      ? t('План: отцепить на станции {station}', { station })
      : c.num === null
        ? t('План: прицепить на станции {station}', { station })
        : t('План: прицепить на станции {station}, номер в поезде {num}', { station, num: c.num })
    return [action, c.trip ? t('План рейса {trip}', { trip: tripRefDatedText(c.trip) }) : t('План вне рейса')]
  }
  const departed = t('Рейс отправлен {time}', { time: formatDateTime(trip.departedDt) })
  return card.changes.flatMap((c) => {
    if (!c.wagon) return []
    const attach = isAttach(c)
    if (isWaiting(c)) {
      if (!required(c.dt, c)) return []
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
    const late = isFact(c) && c.plan !== null && c.planDt !== null && Date.parse(c.dt) > Date.parse(trip.departedDt)
    if (!late || !required(c.planDt!, c)) return []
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
