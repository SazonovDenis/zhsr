import type { TripOption } from '@/api/trips'
import type { ChoiceItem } from '@/shared/components/choice/choice'
import { dictManager } from '@/shared/dict/DictManager'
import { TripStatus } from '@/shared/constants/systemDicts'
import { formatDateTime } from '@/shared/format'

/**
 * Рейс как значение TripCbList: текст — номера маршрутов рейса, названия маршрутов и плановое отправление, поиск — ещё
 * и по остановкам маршрутов, в data — сам рейс. Плановое отправление в тексте отличает выбранный рейс от других рейсов
 * тех же маршрутов.
 */
export function tripOptionItem(trip: TripOption): ChoiceItem {
  return {
    id: trip.id,
    text: `${trip.routeNumbers} • ${tripOptionNames(trip)} • ${formatDateTime(trip.plannedDt)}`,
    search: [...new Set(trip.tripRoutes.flatMap((r) => r.stops))]
      .map((station) => dictManager.getValue('Station', station))
      .join(' '),
    data: { trip },
  }
}

/** Рейс из значения, собранного tripOptionItem. */
export function tripOptionOf(item: ChoiceItem): TripOption {
  return item.data!.trip as TripOption
}

/** Названия неотменённых маршрутов рейса через запятую: «Астана — Аркалык, Аркалык — Астана». */
export function tripOptionNames(trip: TripOption): string {
  const active = trip.tripRoutes.filter((r) => r.tripStatusType !== TripStatus.CANCELLED)
  return (active.length ? active : trip.tripRoutes).map((r) => r.name).join(', ')
}
