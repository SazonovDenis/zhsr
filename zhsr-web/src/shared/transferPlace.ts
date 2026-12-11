import { dictRecords } from '@/shared/dict/dictChoices'
import type { TransferPlace } from '@/api/transfers'
import { LocationType } from '@/shared/constants/systemDicts'
import { dictManager } from '@/shared/dict/DictManager'
import { stationSection } from '@/shared/section'

/**
 * Расположение в акте приёма-передачи (Ф-АКТ-02): станция, депо или парк отстоя. Код расположения — одной строкой для
 * выпадающих списков и запроса страницы: s12 — станция, d3 — депо, y4 — парк отстоя. Справочники Station, Depot, Yard
 * и LocationKind должен загрузить вызывающий.
 */

const PREFIX: Record<string, keyof TransferPlace> = { s: 'station', d: 'depot', y: 'yard' }

/** Код расположения; ничего не заполнено — null. */
export function placeCode(p: TransferPlace): string | null {
  if (p.station !== null) return `s${p.station}`
  if (p.depot !== null) return `d${p.depot}`
  if (p.yard !== null) return `y${p.yard}`
  return null
}

/** Расположение по коду; неизвестный код или null — пустое расположение. */
export function placeOfCode(code: string | null | undefined): TransferPlace {
  const res: TransferPlace = { station: null, depot: null, yard: null }
  const field = code ? PREFIX[code.charAt(0)] : undefined
  const id = code ? Number(code.slice(1)) : NaN
  if (field && id) res[field] = id
  return res
}

/** Вид расположения — константы LocationType; пустое расположение — null. */
export function placeKind(p: TransferPlace): number | null {
  if (p.station !== null) return LocationType.STATION
  if (p.depot !== null) return LocationType.DEPOT
  if (p.yard !== null) return LocationType.YARD
  return null
}

/** Расположение вагона, если вагон стоит на станции, в депо или парке отстоя; в рейсе или не задано — null. */
export function wagonTransferPlace(locationType: number | null, place: number | null): TransferPlace | null {
  const res: TransferPlace = { station: null, depot: null, yard: null }
  if (locationType === LocationType.STATION) res.station = place
  else if (locationType === LocationType.DEPOT) res.depot = place
  else if (locationType === LocationType.YARD) res.yard = place
  else return null
  return res
}

const sectionField = (name: 'Depot' | 'Yard', id: number) =>
  (dictManager.getRec(name, id) as { section?: number | null } | null)?.section ?? null

/** Участок расположения по виду и месту: станции, депо или парка отстоя; рейс, не задано, нет участка — null. */
export function sectionOfPlace(locationType: number | null, place: number | null): number | null {
  if (place === null) return null
  if (locationType === LocationType.STATION) return stationSection(place)
  if (locationType === LocationType.DEPOT) return sectionField('Depot', place)
  if (locationType === LocationType.YARD) return sectionField('Yard', place)
  return null
}

/** Участок расположения: станции, депо или парка отстоя; не задан — null. */
export function placeSection(p: TransferPlace): number | null {
  return sectionOfPlace(placeKind(p), p.station ?? p.depot ?? p.yard)
}

/** Название расположения: станции, депо или парка отстоя. */
export function placeName(p: TransferPlace): string {
  if (p.station !== null) return dictManager.getValue('Station', p.station)
  if (p.depot !== null) return dictManager.getValue('Depot', p.depot)
  if (p.yard !== null) return dictManager.getValue('Yard', p.yard)
  return ''
}

/** Расположение для показа: «Название • вид расположения». */
export function transferPlaceText(p: TransferPlace): string {
  const kind = placeKind(p)
  if (kind === null) return ''
  return `${placeName(p)} • ${dictManager.getValue('LocationKind', kind)}`
}

/**
 * Расположения участка: его станции, депо и парки отстоя. Между расположениями участка вагоны передаются актом, между
 * участками — только рейсом.
 */
export function sectionPlaceList(section: number): TransferPlace[] {
  const at = (name: 'Station' | 'Depot' | 'Yard') =>
    dictRecords(name).filter((r) => (r as { section?: number | null }).section === section)
  return [
    ...at('Station').map((r) => ({ station: r.id, depot: null, yard: null })),
    ...at('Depot').map((r) => ({ station: null, depot: r.id, yard: null })),
    ...at('Yard').map((r) => ({ station: null, depot: null, yard: r.id })),
  ]
}
