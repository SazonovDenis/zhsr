import type { CurrentUser, UserTrip } from '@/api/session'
import { TripStatus } from '@/shared/constants/systemDicts'

/** Вид рейса выбора вагона: выполняется, по плану (ещё не отправился), прошедший (последний завершённый). */
export type RequestTripKind = 'active' | 'plan' | 'past'

/**
 * Рейс, по которому выбирается вагон в заявке, чек-листе и описи. Рейс выполняется — он. Иначе берётся ближайший рейс
 * из плана (текущий или соседний рейс пользователя в статусе «план»): до отметки отправления вагоны пользователя и
 * состав рейса видны по плану. Планового рейса нет — текущий рейс: завершённый — «прошедший». Заявка на вагон планового
 * или прошедшего рейса подаётся вне рейса: вагон в рейсе только пока он выполняется.
 */
export function requestTrip(user: CurrentUser | null): { trip: UserTrip | null; kind: RequestTripKind } {
  const current = user?.trip ?? null
  if (current?.tripStatusType === TripStatus.IN_PROGRESS) return { trip: current, kind: 'active' }
  const planned = [current, user?.otherTrip ?? null].find((t) => t?.tripStatusType === TripStatus.PLANNED)
  if (planned) return { trip: planned, kind: 'plan' }
  return { trip: current, kind: current?.tripStatusType === TripStatus.DONE ? 'past' : 'active' }
}

/** Названия режимов «мой вагон» и «мой рейс» по виду рейса. */
export function wagonModeTexts(kind: RequestTripKind): { my: string; trip: string } {
  if (kind === 'plan') return { my: 'Мой вагон по плану', trip: 'Мой рейс по плану' }
  if (kind === 'past') return { my: 'Мой вагон в последнем рейсе', trip: 'Мой последний рейс' }
  return { my: 'Мой вагон', trip: 'Мой рейс' }
}
