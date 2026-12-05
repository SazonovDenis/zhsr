<template>
  <FilterBar>
    <slot name="kind" />
    <TextInput v-model="search" width="18rem" placeholder="Поиск" @keydown.down.prevent="dataTable?.focus()" />
    <template #right>{{ t('{n} станций', rows.length) }}</template>
  </FilterBar>

  <DataTable
    ref="dataTable"
    space-pick
    :columns="[checkColumn, ...columns]"
    :rows="rows"
    row-key="id"
    :sort="sort"
    :loading="busy.active.value"
    :error="loadError"
    :retry="load"
    empty="Станций нет"
    @sort="sort = $event"
    @row-click="toggle(($event as AdminRow).id)"
  />
</template>

<script setup lang="ts">
import { computed, ref, shallowRef, useTemplateRef, watch } from 'vue'

import type { AdminRow } from '@/api/admin'
import { fetchAdminAll } from '@/api/admin'
import { fetchRouteOptions } from '@/api/routes'
import { t } from '@/boot/i18n'
import { adminColumns, adminTable } from '@/admin/table/adminTables'
import { provideBusy } from '@/shared/busy'
import FilterBar from '@/shared/components/FilterBar.vue'
import TextInput from '@/shared/components/form/TextInput.vue'
import DataTable from '@/shared/components/table/DataTable.vue'
import type { Column, TableSort } from '@/shared/components/table/types'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import { compareText } from '@/shared/format'
import type { QrItem } from './qrCode'
import { fileSlug } from './qrCode'
import { useQrChecks } from './qrChecks'

/**
 * Список станций генератора QR-кодов: колонки и поиск — как в администрировании станций, но только станции, которые
 * есть в маршрутах (остановки всех маршрутов). Отмеченные станции — событие items (QrItem).
 */
const emit = defineEmits<{ items: [QrItem[]] }>()

const dataTable = useTemplateRef<{ focus: () => void }>('dataTable')
const busy = provideBusy()
const columns = shallowRef<Column<AdminRow>[]>([])
const found = shallowRef<AdminRow[]>([])
const search = ref('')
const sort = ref<TableSort | null>({ field: 'name', desc: false })
const loadError = ref<ShownError | null>(null)
// станции маршрутов — id; null — маршруты ещё не загружены
let routeStations: Set<number> | null = null
let seq = 0
let timer: ReturnType<typeof setTimeout> | undefined

/** Значение строки для сортировки по колонке: ссылка сортируется по тексту. */
function sortValue(row: AdminRow, field: string): string | number | boolean | null {
  const value = row[`${field}_text`] ?? row[field]
  return typeof value === 'string' || typeof value === 'number' || typeof value === 'boolean' ? value : null
}

function compareValues(a: string | number | boolean | null, b: string | number | boolean | null): number {
  if (a === b) return 0
  if (a === null) return 1
  if (b === null) return -1
  if (typeof a === 'string' && typeof b === 'string') return compareText(a, b)
  return Number(a) - Number(b)
}

const rows = computed(() => {
  const s = sort.value
  if (!s) return found.value
  return [...found.value].sort(
    (a, b) => (s.desc ? -1 : 1) * compareValues(sortValue(a, s.field), sortValue(b, s.field)),
  )
})

async function load() {
  const current = ++seq
  loadError.value = null
  try {
    const result = await busy.run(
      (async () => {
        const table = await adminTable('station')
        if (!routeStations) {
          const routes = await fetchRouteOptions({ kinds: [], states: [] })
          routeStations = new Set(routes.flatMap((r) => r.stops))
        }
        const list = await fetchAdminAll('station', search.value)
        return { table, list }
      })(),
    )
    if (current !== seq) return
    if (result.table) columns.value = adminColumns(result.table)
    found.value = result.list.filter((row) => routeStations?.has(row.id))
  } catch (e) {
    if (current !== seq) return
    found.value = []
    loadError.value = shownError(e)
  }
}

// другой поиск — другой список: отметки сняты
watch(search, () => clear())
watch(search, () => {
  clearTimeout(timer)
  timer = setTimeout(() => void load(), 300)
})

const { toggle, clear, checkColumn } = useQrChecks(
  () => found.value,
  (row: AdminRow): QrItem => {
    const name = typeof row.name === 'string' ? row.name : ''
    const code = typeof row.code === 'string' ? row.code : ''
    return {
      kind: 'station',
      path: `time-table?station=${encodeURIComponent(code)}`,
      caption: name,
      plateText: name,
      fileName: fileSlug(name) || code || String(row.id),
    }
  },
  (items) => emit('items', items),
)

void load()
</script>
