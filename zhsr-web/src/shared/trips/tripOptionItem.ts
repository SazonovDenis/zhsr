import type { TripOption } from '@/api/trips'
import type { ChoiceItem } from '@/shared/components/choice/choice'
import { dictManager } from '@/shared/dict/DictManager'
import { formatDateTime } from '@/shared/format'

/**
 * Рейс как значение TripCbList: текст — номер поезда, маршрут и плановое отправление, поиск — ещё и по остановкам
 * маршрута, в data — сам рейс. Плановое отправление в тексте отличает выбранный рейс от других рейсов того же
 * маршрута.
 */
export function tripOptionItem(trip: TripOption): ChoiceItem {
  return {
    id: trip.id,
    text: `${trip.trainNumber} • ${trip.name} • ${formatDateTime(trip.plannedDt)}`,
    search: trip.stops.map((station) => dictManager.getValue('Station', station)).join(' '),
    data: { trip },
  }
}

/** Рейс из значения, собранного tripOptionItem. */
export function tripOptionOf(item: ChoiceItem): TripOption {
  return item.data!.trip as TripOption
}
