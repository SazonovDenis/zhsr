<template>
  <q-checkbox
    class="cell-trip-wagon-pick"
    :model-value="pick.isPicked(row)"
    :disable="!!fit.block"
    :title="fit.block || undefined"
    dense
    @click.stop
    @update:model-value="pick.toggle(row)"
  />
</template>

<script setup lang="ts">
import { computed, inject } from 'vue'

import type { WagonRow } from '@/api/wagons'
import type { CellProps } from '@/shared/components/table/types'
import { WAGON_PICK } from '../wagonPick'

/**
 * Отметка выбора вагона на экране «Отцепить вагоны» — первой колонкой. Вагон выбрать нельзя — отметка серая, причина в
 * подсказке.
 */
const props = defineProps<CellProps<WagonRow>>()

const pick = inject(WAGON_PICK)!
const fit = computed(() => pick.fit(props.row))
</script>

<style scoped lang="scss">
// явный отрицательный отступ справа: колонка «Вагон» стоит ближе к галочке
.cell-trip-wagon-pick {
  margin-right: -0.75rem;
}
</style>
