import type { InjectionKey } from 'vue'

import type { WagonRow } from '@/api/wagons'

/** Отметки вагонов одного списка экрана «Вагоны для маршрута» для ячеек таблицы (provide/inject). */
export interface RouteWagonPick {
  isPicked: (row: WagonRow) => boolean
  toggle: (row: WagonRow) => void
}

export const ROUTE_WAGON_PICK: InjectionKey<RouteWagonPick> = Symbol('routeWagonPick')
