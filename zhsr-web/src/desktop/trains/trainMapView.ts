import type { CompositionChange } from '@/api/composition'

/**
 * Что выбрано на экране состава рейса — для карты: «сейчас», запись журнала или маршрут рейса (trip — trip_route.id) на
 * отправление (end = false) либо прибытие.
 * at — момент, ISO: у плана — когда он действует.
 */
export type TrainMapView =
  | { kind: 'now' }
  | { kind: 'change'; change: CompositionChange; at: string }
  | { kind: 'trip'; trip: number; end: boolean; at: string }
