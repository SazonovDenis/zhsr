import type { AttachBody, AttachStep, TripComposition, CompositionChangeBody } from '@/api/composition'
import type { TripRouteRef } from '@/api/wagons'
import { TripStatus } from '@/shared/constants/systemDicts'

/** Остановка рейса для прицепки и отцепки: route_station.id, станция и время стоянки по расписанию (ISO). */
export interface AttachStop {
  routeStation: number
  station: number
  time: string
}

/** Маршрут рейса в статусе «план» или «выполняется» и его остановки (без станции прибытия). */
export interface StopGroup {
  tripRoute: TripRouteRef
  /** маршрут рейса в статусе «выполняется»: факт — только на его остановке в пути */
  inProgress: boolean
  stops: AttachStop[]
  /** период маршрута рейса по расписанию, ISO: отправление и прибытие */
  from: string
  to: string
}

/**
 * Выбор на экранах прицепки и отцепки: fact — факт или план; time — время (план на остановке — время стоянки);
 * routeStation — остановка маршрута рейса; seq — прицепка: позиция первого вагона, null — в конец; comment —
 * основания, примечания.
 */
export interface ChangeChoice {
  fact: boolean
  time: string | null
  routeStation: number | null
  seq: number | null
  comment: string
}

/** Выбор окна «Прицепить вагоны»: id вагонов и как прицепить. */
export interface AttachChoice extends ChangeChoice {
  wagons: number[]
  /** прицепка, порядок и нумерация: номера вагонов в поезде, по одному на вагон из wagons */
  nums?: number[]
  /** ответственные, общие для всех вагонов: пусто — не назначены; у плана null — не выбраны */
  responsibleUsrs?: number[] | null
  /** формирующие операции перед прицепкой — по списку на вагон из wagons; нет — вагоны готовы к прицепке */
  steps?: AttachStep[][]
}

/** Тело пакетной прицепки из выбора окна «Прицепить вагоны». */
export function attachBody(choice: AttachChoice): AttachBody {
  return {
    fact: choice.fact,
    time: choice.time,
    routeStation: choice.routeStation,
    seq: choice.seq,
    comment: choice.comment,
    responsibleUsrs: choice.responsibleUsrs === undefined ? [] : choice.responsibleUsrs,
    wagons: choice.wagons.map((wagon, i) => ({
      wagon,
      num: choice.nums?.[i] ?? null,
      steps: choice.steps?.[i] ?? [],
    })),
  }
}

/** Тело запроса прицепки или отцепки из выбора окна. */
export function changeBody(
  wagons: number[],
  choice: ChangeChoice & { nums?: number[]; responsibleUsrs?: number[] | null },
): CompositionChangeBody {
  return {
    wagons,
    ...(choice.nums ? { nums: choice.nums } : {}),
    fact: choice.fact,
    time: choice.time,
    routeStation: choice.routeStation,
    seq: choice.seq,
    comment: choice.comment,
    responsibleUsrs: choice.responsibleUsrs === undefined ? [] : choice.responsibleUsrs,
  }
}

/** Остановки рейса для прицепки и отцепки: все, кроме станции прибытия. */
export function tripStops(trip: { routeStations: number[]; stops: number[]; stopTimes: string[] }): AttachStop[] {
  return trip.routeStations
    .map((routeStation, i) => ({ routeStation, station: trip.stops[i]!, time: trip.stopTimes[i]! }))
    .slice(0, -1)
}

/** Маршруты рейса в статусе «план» и «выполняется» с остановками — для выбора места на экранах прицепки и отцепки. */
export function stopGroups(card: TripComposition): StopGroup[] {
  return card.tripRoutes
    .filter((r) => r.tripStatusType === TripStatus.PLANNED || r.tripStatusType === TripStatus.IN_PROGRESS)
    .map((r) => ({
      tripRoute: r.tripRoute,
      inProgress: r.tripStatusType === TripStatus.IN_PROGRESS,
      stops: tripStops(r),
      from: r.stopTimes[0] ?? r.plannedDt,
      to: r.stopTimes[r.stopTimes.length - 1] ?? r.arrival,
    }))
}

/** То же, что stopGroups, — для вызовов, которые ждут промис. */
export async function loadStopGroups(card: TripComposition): Promise<StopGroup[]> {
  return Promise.resolve(stopGroups(card))
}
