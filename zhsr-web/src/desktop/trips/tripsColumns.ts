import type { TripRow } from '@/api/trips'
import { defineColumns } from '@/shared/components/table/types'
import CellTripDeparture from './cells/CellTripDeparture.vue'
import CellTripReadiness from './cells/CellTripReadiness.vue'
import CellTripRoute from './cells/CellTripRoute.vue'

/** Колонки таблицы «Рейсы». */
export const tripsColumns = defineColumns<TripRow>([
  {
    field: 'name',
    title: 'Маршрут',
    width: 'minmax(10rem, 1fr)',
    cell: CellTripRoute,
    sortable: true,
    sortField: 'trainNumber',
  },
  // ширина постоянная, не тянется: состояние, время отправления и опоздание помещаются, длинное «в пути» — переносом
  { field: 'plannedDt', title: 'Отправление', width: '14rem', cell: CellTripDeparture, sortable: true },
  // тянутся только «Маршрут» и «Готовность»: остальные колонки постоянной ширины
  { field: 'readiness', title: 'Готовность', width: 'minmax(24.5rem, 2fr)', cell: CellTripReadiness },
])
