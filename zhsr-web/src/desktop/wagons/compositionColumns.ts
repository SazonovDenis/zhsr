import type { Column } from '@/shared/components/table/types'
import CellMomentWagon from '../trains/cells/CellMomentWagon.vue'
import { wagonsColumns } from './wagonsColumns'

/**
 * Колонки таблиц вагонов поезда — одно описание для состава поезда и экранов «Прицепить вагоны» и «Отцепить вагоны»:
 * галочка, «Вагон», «Расположение», «Состояние». «Расположение» и «Состояние» берутся из колонок списка вагонов
 * (wagonsColumns). Колонки не сортируются; где сортировка нужна, вызывающий задаёт sortable.
 *
 * Ширины не зависят от содержимого: каждая строка таблицы — своя сетка, и ширина «по содержимому» (min-content) у строк
 * разная — колонки прыгали бы от строки к строке.
 */
const LOCATION_WIDTH = 'minmax(8rem, 1.3fr)'
const STATE_WIDTH = 'minmax(4.7rem, 0.7fr)'

/**
 * Отметка выбора первой колонкой; cell — галочка экрана. Колонка уже галочки с отступами: у самой галочки отрицательный
 * отступ справа.
 */
export function pickColumn<Row>(cell: NonNullable<Column<Row>['cell']>): Column<Row> {
  return { field: 'id', title: '', width: '1.75rem', dense: true, cell } as Column<Row>
}

/** «Вагон»: порядковый номер в составе, если он есть у строки, и рядом номер вагона жирным, под ним тип и модель. */
export function wagonColumn<Row>(over: Partial<Column<Row>> = {}): Column<Row> {
  return {
    field: 'number' as Column<Row>['field'],
    title: 'Вагон',
    width: 'minmax(7.5rem, 0.7fr)',
    cell: CellMomentWagon,
    ...over,
  }
}

function listColumn<Row>(field: string, width: string, over: Partial<Column<Row>>): Column<Row> {
  const column = (wagonsColumns as unknown as Column<Row>[]).find((c) => c.field === field)!
  return { ...column, width, sortable: false, ...over }
}

/** «Расположение» списка вагонов. */
export const locationColumn = <Row>(over: Partial<Column<Row>> = {}) =>
  listColumn<Row>('locationType', LOCATION_WIDTH, over)

/** «Состояние» списка вагонов. */
export const stateColumn = <Row>(over: Partial<Column<Row>> = {}) =>
  listColumn<Row>('wagonStatusType', STATE_WIDTH, over)

/** «Расположение на момент» — шириной как «Расположение». */
export function locationAtColumn<Row>(cell: NonNullable<Column<Row>['cell']>): Column<Row> {
  return { field: 'locationAt', title: 'Расположение на момент', width: LOCATION_WIDTH, cell } as Column<Row>
}

/** «Состояние на момент» — шириной как «Состояние». */
export function stateAtColumn<Row>(cell: NonNullable<Column<Row>['cell']>): Column<Row> {
  return { field: 'wagonStatusTypeAt', title: 'Состояние на момент', width: STATE_WIDTH, cell } as Column<Row>
}
