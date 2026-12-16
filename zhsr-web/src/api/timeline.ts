import { http } from './http'
import type { WagonRef } from './requests'
import type { TrainRef } from './trains'
import type { TripRef } from './wagons'

/** API таймлайна вагонов: события (прицепка, отцепка, передача) и расположения (в рейсе, на станции, в депо, в парке). */

/** Что произошло: константы WagonLocationCause на сервере. */
export const TimelineCause = { DETACH: 3, TRANSFER: 4, ATTACH: 5 } as const

/** Событие вагона: прицепка, отцепка или передача. */
export interface TimelineEvent {
  /** TimelineCause */
  cause: number
  /** время события, ISO */
  dt: string
  /** выполнено; false — план */
  fact: boolean
  /** поезд прицепки или отцепки; у передачи null */
  train: TrainRef | null
  /** где: станция прицепки или отцепки; у передачи — расположение «куда»: вид (LocationType) и место */
  locationType: number
  place: number | null
  /** операция, которую готовит окно, ещё не записанная: черта пунктиром */
  candidate?: boolean
}

/** Участок полосы: вагон в одном расположении от dbeg до dend. */
export interface TimelineSegment {
  dbeg: string
  /** конец; null — вагон остаётся в этом расположении */
  dend: string | null
  /** вид расположения (LocationType) */
  locationType: number
  /** станция, депо, парк отстоя или рейс — по виду */
  place: number | null
  /** рейс участка; null — вагон не в рейсе */
  trip: TripRef | null
  departureStation: number | null
  arrivalStation: number | null
  /** расположение по журналу; false — по плану */
  fact: boolean
  /** вагон в поезде: в рейсе, а вне рейса — в проезде (до рейса или после него, до отцепки) */
  inTrain: boolean
  /** событие, которое открыло участок */
  event: TimelineEvent | null
}

/** Полоса вагона: первая — от факта, следующие — планы, которые нельзя продолжить от предыдущего события. */
export interface TimelineLane {
  segments: TimelineSegment[]
}

export interface TimelineWagon {
  wagon: WagonRef
  /** модель вагона — id справочника WagonModel */
  modelType: number | null
  lanes: TimelineLane[]
}

export interface WagonTimeline {
  from: string
  to: string
  now: string
  wagons: TimelineWagon[]
}

/**
 * Операция, которую готовит окно: сервер добавляет её к планам каждого показанного вагона и раскладывает по полосам
 * так же, как записанные планы. Прицепка и отцепка — поезд и станция (у отцепки станция не задана — там, где вагон);
 * передача — откуда и куда (у каждой стороны одно из полей).
 */
export interface TimelineCandidate {
  /** TimelineCause */
  cause: number
  /** время операции, ISO с поясом */
  dt: string
  train?: number | null
  station?: number | null
  fromStation?: number | null
  fromDepot?: number | null
  fromYard?: number | null
  toStation?: number | null
  toDepot?: number | null
  toYard?: number | null
}

/**
 * Что показать: выбранные вагоны; иначе вагоны рейса, которые так или иначе будут в нём; иначе вагоны поезда сейчас.
 * from и to — период, ISO; не заданы — сервер считает по правилу и возвращает.
 */
export interface TimelineQuery {
  wagons?: number[]
  train?: number | null
  trip?: number | null
  from?: string | null
  to?: string | null
  candidate?: TimelineCandidate | null
  /** вагоны, которым готовится операция; пусто — всем вагонам запроса */
  candidateWagons?: number[]
}

export async function fetchWagonTimeline(query: TimelineQuery): Promise<WagonTimeline> {
  const params = {
    wagons: query.wagons?.length ? query.wagons : undefined,
    train: query.train ?? undefined,
    trip: query.trip ?? undefined,
    from: query.from ?? undefined,
    to: query.to ?? undefined,
    candidateWagons: query.candidateWagons?.length ? query.candidateWagons : undefined,
    // вложенная запись - полями candidate.cause, candidate.dt...
    ...Object.fromEntries(
      Object.entries(query.candidate ?? {})
        .filter(([, v]) => v !== null && v !== undefined)
        .map(([k, v]) => [`candidate.${k}`, v]),
    ),
  }
  return (await http.get<WagonTimeline>('/wagon-timeline', { params })).data
}
