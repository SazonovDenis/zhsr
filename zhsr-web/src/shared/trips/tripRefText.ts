import type { TrainRef, TripRef, TripRouteRef } from '@/api/wagons'
import { t } from '@/boot/i18n'
import { formatDateTime } from '@/shared/format'

/** Рейс для показа: номера маршрутов рейса через стрелку — «655 → 656». */
export function tripRefText(trip: Pick<TripRef, 'routeNumbers'>): string {
  return trip.routeNumbers
}

/** Рейс для показа с датой: рейсы одних маршрутов ходят регулярно, поэтому номера не отличают один рейс от другого. */
export function tripRefDatedText(trip: Pick<TripRef, 'routeNumbers' | 'plannedDt'>): string {
  return `${tripRefText(trip)} • ${formatDateTime(trip.plannedDt)}`
}

/** Маршрут рейса для показа: «655 • Астана — Аркалык». */
export function tripRouteRefText(tripRoute: Pick<TripRouteRef, 'routeNumber' | 'name'>): string {
  return `${tripRoute.routeNumber} • ${tripRoute.name}`
}

/** Маршрут рейса для показа с плановым отправлением: «655 • Астана — Аркалык • 24.11 19:07». */
export function tripRouteRefDatedText(tripRoute: Pick<TripRouteRef, 'routeNumber' | 'name' | 'plannedDt'>): string {
  return `${tripRouteRefText(tripRoute)} • ${formatDateTime(tripRoute.plannedDt)}`
}

/** Поезд для показа: первый и последний вагоны и число вагонов — «54956 … 12345, 7 вагонов». */
export function trainRefText(train: Pick<TrainRef, 'count' | 'firstNumber' | 'lastNumber'>): string {
  if (train.count === 0 || !train.firstNumber) return t('нет вагонов')
  const wagons = t('{n} вагонов', train.count)
  return train.count === 1 || train.firstNumber === train.lastNumber
    ? `${train.firstNumber}, ${wagons}`
    : `${train.firstNumber} … ${train.lastNumber}, ${wagons}`
}
