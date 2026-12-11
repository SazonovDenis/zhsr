<template>
  <q-checkbox
    class="cell-route-wagon-pick"
    :model-value="pick.isPicked(row)"
    dense
    @click.stop
    @update:model-value="pick.toggle(row)"
  />
</template>

<script setup lang="ts">
import { inject } from 'vue'

import type { WagonRow } from '@/api/wagons'
import type { CellProps } from '@/shared/components/table/types'
import { ROUTE_WAGON_PICK } from './routeWagonPick'

/** Отметка вагона в списке экрана «Вагоны для маршрута» — первой колонкой. */
defineProps<CellProps<WagonRow>>()

const pick = inject(ROUTE_WAGON_PICK)!
</script>

<style scoped lang="scss">
// колонка «Вагон» стоит ближе к галочке
.cell-route-wagon-pick {
  margin-right: -0.75rem;
}
</style>
