<template>
  <div class="route-wagon-list">
    <GroupTitle class="q-mb-sm">
      <span>{{ t(title) }}</span>
      <span v-if="picked.size > 0" class="zs-sub text-weight-regular">{{
        t('Отмечено: {n}', { n: picked.size })
      }}</span>
    </GroupTitle>
    <!-- фильтры списка и кнопка переноса -->
    <FilterBar class="route-wagon-list__filter">
      <slot name="filter" />
      <template #right>
        <q-btn
          unelevated
          no-caps
          color="primary"
          :label="t(actionText)"
          :disable="picked.size === 0"
          @click="emit('action')"
        />
      </template>
    </FilterBar>
    <DataTable
      space-pick
      :columns="columns"
      :rows="rows"
      :error="error"
      :retry="retry"
      row-key="id"
      :sort="sort"
      :loading="loading"
      :empty="empty"
      class="route-wagon-list__table"
      @sort="emit('update:sort', $event)"
      @row-click="toggle($event as WagonRow)"
    />
  </div>
</template>

<script setup lang="ts">
import { computed, provide } from 'vue'

import type { WagonRoutes } from '@/api/routes'
import type { WagonRow } from '@/api/wagons'
import { t } from '@/boot/i18n'
import FilterBar from '@/shared/components/FilterBar.vue'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import DataTable from '@/shared/components/table/DataTable.vue'
import type { TableSort } from '@/shared/components/table/types'
import { defineColumns } from '@/shared/components/table/types'
import type { ShownError } from '@/shared/errors'
import { locationColumn, pickColumn, stateColumn } from '../wagons/compositionColumns'
import { wagonsColumns } from '../wagons/wagonsColumns'
import CellRouteWagonPick from './CellRouteWagonPick.vue'
import { ROUTE_WAGON_PICK } from './routeWagonPick'

/**
 * Один из двух списков экрана «Вагоны для маршрута»: заголовок с числом отмеченных, фильтры (слот filter), кнопка
 * переноса отмеченных вагонов в другой список и таблица с отметками. Последняя колонка — маршруты, на которые назначен
 * вагон. Отметки (picked) ведёт владелец.
 *
 * @prop title      заголовок на русском
 * @prop actionText текст кнопки переноса на русском
 * @prop routes     маршруты вагонов — по id вагона
 */
const props = withDefaults(
  defineProps<{
    title: string
    actionText: string
    rows: WagonRow[]
    routes: Map<number, WagonRoutes['routes']>
    loading?: boolean
    error?: ShownError | null
    retry?: (() => void) | null
    sort?: TableSort | null
    empty: string
  }>(),
  { loading: false, error: null, retry: null, sort: null },
)
const picked = defineModel<Set<number>>('picked', { required: true })
const emit = defineEmits<{ action: []; 'update:sort': [sort: TableSort | null] }>()

function toggle(w: WagonRow) {
  const next = new Set(picked.value)
  if (next.has(w.id)) next.delete(w.id)
  else next.add(w.id)
  picked.value = next
}

provide(ROUTE_WAGON_PICK, { isPicked: (w) => picked.value.has(w.id), toggle })

// «Номер» и «Тип» — из списка вагонов
const base = (field: string) => wagonsColumns.find((c) => c.field === field)!
const columns = computed(() =>
  defineColumns<WagonRow>([
    pickColumn<WagonRow>(CellRouteWagonPick),
    { ...base('number'), width: '10ch' },
    { ...base('wagonType'), width: '10rem' },
    locationColumn<WagonRow>({ sortable: true }),
    stateColumn<WagonRow>({ sortable: true }),
    {
      field: 'id',
      title: 'Назначен на маршруты',
      width: 'minmax(6rem, 0.8fr)',
      format: (_id, row) => (props.routes.get(row.id) ?? []).map((r) => r.routeNumber).join(', ') || '—',
    },
  ]),
)
</script>

<style scoped lang="scss">
// списки стоят в общей сетке экрана: заголовки, фильтры и таблицы обоих списков — на одном уровне
.route-wagon-list {
  display: grid;
  grid-row: span 3;
  grid-template-rows: subgrid;
  min-width: 0;
  min-height: 0;
}

// фильтры и кнопка прижаты к таблице: у списка с более низкой строкой фильтров лишнее место — над ними
.route-wagon-list__filter {
  align-self: end;
  margin-bottom: 0.4rem;
}

.route-wagon-list__table {
  min-height: 0;
}
</style>
