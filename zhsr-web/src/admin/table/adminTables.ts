import type { AdminColumn, AdminOption, AdminRow, AdminTable } from '@/api/admin'
import { fetchAdminOptions, fetchAdminTables } from '@/api/admin'
import { t } from '@/boot/i18n'
import type { Column } from '@/shared/components/table/types'
import { defineColumns } from '@/shared/components/table/types'
import { dictManager } from '@/shared/dict/DictManager'
import type { DictName } from '@/shared/dict/dicts'
import { onSessionReset } from '@/shared/sessionState'
import { sortFields } from '../shared/adminFieldOrder'
import { sortOrderColumn } from '../shared/sortOrder'
import { ADMIN_MAPS } from './adminMaps'

/** Порядок показа: у таблицы с этим полем — сортировка по нему по умолчанию и кнопки перестановки строк. */
export const SORT_ORDER = 'sort_order'

/**
 * Описания таблиц общего редактора и варианты полей-ссылок: загружаются с сервера один раз за сеанс страницы.
 */

let tables: Promise<AdminTable[]> | null = null
const options = new Map<string, Promise<AdminOption[]>>()

// выход: описания и варианты загружал прежний пользователь — у следующего могут быть другие права
onSessionReset(() => {
  tables = null
  options.clear()
})

/** Описание таблицы; null — таблица не редактируется в администрировании. */
export async function adminTable(name: string): Promise<AdminTable | null> {
  tables ??= fetchAdminTables().catch((e: unknown) => {
    tables = null
    throw e
  })
  return (await tables).find((table) => table.name === name) ?? null
}

/** Варианты для поля-ссылки на таблицу ref. */
export function adminOptions(ref: string): Promise<AdminOption[]> {
  let list = options.get(ref)
  if (!list) {
    list = fetchAdminOptions(ref).catch((e: unknown) => {
      options.delete(ref)
      throw e
    })
    options.set(ref, list)
  }
  return list
}

/** Забыть загруженные варианты таблицы: она изменилась, при следующем показе они загрузятся заново. */
export function forgetAdminOptions(ref: string): void {
  options.delete(ref)
}

/** Постоянная ширина колонок: таблица — поле — ширина; остальные колонки — по умолчанию DataTable. */
const COLUMN_WIDTH: Record<string, Record<string, string>> = {
  station: { code: '11rem' },
}

function widthOf(table: string, field: string): { width?: string } {
  const width = COLUMN_WIDTH[table]?.[field]
  return width ? { width } : {}
}

/**
 * Колонки перегонов: станции — одной колонкой «Перегон» (сортировка — по первой станции), расстояние — узкой, единица — в
 * значении.
 */
function stageColumns(): Column<AdminRow>[] {
  return defineColumns<AdminRow>([
    {
      field: 'from_station_text',
      title: 'Перегон',
      sortable: true,
      sortField: 'from_station',
      format: (_, row) => stageName(row),
    },
    {
      field: 'km',
      title: 'Расстояние',
      width: '10rem',
      align: 'right',
      sortable: true,
      format: (value) => t('{km} км', { km: value }),
    },
  ])
}

/** Название перегона: станции через длинное тире. */
export function stageName(row: AdminRow): string {
  return [row.from_station_text, row.to_station_text].filter((v) => typeof v === 'string').join(' — ')
}

/** Колонки DataTable по полям таблицы: ссылка показывается текстом записи, «да/нет» — словом. */
export function adminColumns(table: AdminTable): Column<AdminRow>[] {
  if (table.name === 'stage') return stageColumns()
  return defineColumns<AdminRow>(
    sortFields(table.name, table.columns, (col) => col.name)
      .filter((col) => col.listed)
      // координаты участка — только в диалоге
      .filter((col) => !(ADMIN_MAPS[table.name]?.ownPoint && (col.name === 'x' || col.name === 'y')))
      // порядок показа — первой колонкой
      .sort((a, b) => Number(b.name === SORT_ORDER) - Number(a.name === SORT_ORDER))
      .map((col) =>
        col.name === SORT_ORDER
          ? { ...sortOrderColumn<AdminRow>(SORT_ORDER), sortField: SORT_ORDER }
          : {
              field: col.type === 'REF' ? `${col.name}_text` : col.name,
              title: col.title,
              ...widthOf(table.name, col.name),
              sortable: true,
              sortField: col.name,
              align: col.type === 'INT' || col.type === 'DECIMAL' ? 'right' : 'left',
              format: (value: unknown) => formatValue(col, value),
            },
      ),
  )
}

function formatValue(col: AdminColumn, value: unknown): string {
  if (value === null || value === undefined) return ''
  if (col.type === 'BOOL') return value === true ? t('Да') : ''
  if (col.dict && typeof value === 'number') return dictManager.getValue(col.dict as DictName, value)
  return typeof value === 'string' ? value : JSON.stringify(value)
}
