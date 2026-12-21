import { TripStatus } from '@/shared/constants/systemDicts'

/** Маршрут рейса для выбора текущего: id, порядок в рейсе и состояние. */
interface RouteLike {
  id: number
  seq: number
  /** состояние маршрута рейса — константы TripStatus */
  tripStatusType: number
}

/**
 * Текущий маршрут рейса: в пути, иначе первый в плане, иначе последний неотменённый, иначе последний; маршрутов нет —
 * null. Так же сервер выбирает текущий маршрут рейса пользователя.
 */
export function currentTripRoute<T extends RouteLike>(routes: T[]): T | null {
  const sorted = [...routes].sort((a, b) => a.seq - b.seq)
  return (
    sorted.find((r) => r.tripStatusType === TripStatus.IN_PROGRESS) ??
    sorted.find((r) => r.tripStatusType === TripStatus.PLANNED) ??
    sorted.filter((r) => r.tripStatusType !== TripStatus.CANCELLED).at(-1) ??
    sorted.at(-1) ??
    null
  )
}
