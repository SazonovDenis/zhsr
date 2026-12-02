import { dictManager } from '@/shared/dict/DictManager'

/**
 * Участок (узел) станции: станции участка - один узел, между узлами вагоны и сотрудники переезжают только рейсом;
 * станция без участка - узел из одной станции. Справочник Station должен загрузить вызывающий.
 */

/** Участок станции (Station.section); у станции без участка - null. */
export function stationSection(station: number | null): number | null {
  if (station === null) return null
  return (dictManager.getRec('Station', station)?.section as number | null | undefined) ?? null
}

/** Станции в одном узле: та же станция или станции одного участка. */
export function sameNode(a: number | null, b: number | null): boolean {
  if (a === null || b === null) return false
  if (a === b) return true
  const section = stationSection(a)
  return section !== null && section === stationSection(b)
}
