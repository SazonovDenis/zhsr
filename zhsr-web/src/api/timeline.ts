import { http } from './http'
import type { WagonRef } from './requests'
import type { TripRouteRef } from './wagons'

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
  /** маршрут рейса прицепки или отцепки; у передачи null */
  tripRoute: TripRouteRef | null
  /** где: станция прицепки или отцепки; у передачи — расположение «куда»: вид (LocationType) и место */
  locationType: number
  place: number | null
  /** передача: расположение «откуда» — вид (LocationType) и место; у прицепки и отцепки или не выбрано — null */
  fromLocationType: number | null
  fromPlace: number | null
  /** операция, которую готовит окно, ещё не записанная: черта пунктиром */
  candidate?: boolean
  /** записанный план, выполнение которого отметит окно: время и подпись — как у операции окна, черта — плана */
  marked?: boolean
  /** передача по акту, который ожидает приёма: вагон ещё в «откуда» */
  pending?: boolean
}

/** Участок полосы: вагон в одном расположении от dbeg до dend. */
export interface TimelineSegment {
  dbeg: string
  /** конец; null — вагон остаётся в этом расположении */
  dend: string | null
  /** вид расположения (LocationType) */
  locationType: number
  /** станция, депо, парк отстоя или маршрут рейса — по виду */
  place: number | null
  /** маршрут рейса участка; null — вагон не в рейсе */
  tripRoute: TripRouteRef | null
  departureStation: number | null
  arrivalStation: number | null
  /** расположение по журналу; false — по плану */
  fact: boolean
  /** вагон в поезде: в рейсе, а вне рейса — в поезде (до рейса или после прибытия, до отцепки) */
  inTrain: boolean
  /** первое событие, которое открыло участок */
  event: TimelineEvent | null
  /** все события, которые открыли участок, в одно время — по порядку выполнения (формирующие, затем целевая) */
  events?: TimelineEvent[]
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
  /** маршрут рейса окна (shownTripRoute) от отправления до прибытия — своей строкой над вагонами; нет — null */
  route?: TimelineSegment | null
  /** маршруты рейса участков и событий: план и факт отправления и прибытия — для подсказки */
  trips?: TimelineTrip[]
}

/** Маршрут рейса таймлайна: план и факт отправления и прибытия, ISO. */
export interface TimelineTrip {
  id: number
  /** константы TripStatus */
  tripStatusType: number
  plannedDt: string
  /** null — не отправлен */
  departedDt: string | null
  plannedArrival: string
  /** null — не прибыл */
  arrivedDt: string | null
}

/**
 * Операция, которую готовит окно: сервер добавляет её к планам каждого показанного вагона и раскладывает по полосам
 * так же, как записанные планы. Прицепка и отцепка — маршрут рейса и станция (у отцепки станция не задана — там, где вагон);
 * передача — откуда и куда (у каждой стороны одно из полей).
 */
export interface TimelineCandidate {
  /** TimelineCause */
  cause: number
  /** время операции, ISO с поясом */
  dt: string
  tripRoute?: number | null
  station?: number | null
  fromStation?: number | null
  fromDepot?: number | null
  fromYard?: number | null
  toStation?: number | null
  toDepot?: number | null
  toYard?: number | null
  /** отметка выполнения записанного плана (trip_route_wagon_change.id): событие плана помечается; прицепка — во время dt */
  markPlan?: number | null
  /** передача: записанный план (transfer_wagon.id), вместо которого показывается операция окна */
  replacePlan?: number | null
}

/**
 * Что показать: выбранные вагоны; иначе вагоны маршрута рейса, которые так или иначе будут в нём; иначе вагоны поезда
 * сейчас.
 * from и to — период, ISO; не заданы — сервер считает по правилу и возвращает.
 */
export interface TimelineQuery {
  wagons?: number[]
  /** поезд — train.id: его вагоны сейчас */
  train?: number | null
  /** маршрут рейса — trip_route.id */
  tripRoute?: number | null
  from?: string | null
  to?: string | null
  candidate?: TimelineCandidate | null
  /** вагоны, которым готовится операция; пусто — всем вагонам запроса */
  candidateWagons?: number[]
  /** операции окна отдельных вагонов: формирующие операции и прицепка; запрос уходит телом (POST) */
  wagonCandidates?: WagonCandidate[]
  /** маршрут рейса окна: всегда показывается своей строкой в рамке */
  shownTripRoute?: number | null
  /** время операции окна, ISO: период по правилу его захватывает */
  operationAt?: string | null
}

/** Операция окна одного вагона. */
export interface WagonCandidate {
  wagon: number
  candidate: TimelineCandidate
}

export async function fetchWagonTimeline(query: TimelineQuery): Promise<WagonTimeline> {
  if (query.wagonCandidates?.length) return (await http.post<WagonTimeline>('/wagon-timeline', query)).data
  const params = {
    wagons: query.wagons?.length ? query.wagons : undefined,
    train: query.train ?? undefined,
    tripRoute: query.tripRoute ?? undefined,
    from: query.from ?? undefined,
    to: query.to ?? undefined,
    candidateWagons: query.candidateWagons?.length ? query.candidateWagons : undefined,
    shownTripRoute: query.shownTripRoute ?? undefined,
    operationAt: query.operationAt ?? undefined,
    // вложенная запись - полями candidate.cause, candidate.dt...
    ...Object.fromEntries(
      Object.entries(query.candidate ?? {})
        .filter(([, v]) => v !== null && v !== undefined)
        .map(([k, v]) => [`candidate.${k}`, v]),
    ),
  }
  return (await http.get<WagonTimeline>('/wagon-timeline', { params })).data
}
