<template>
  <!-- отметка вагона — по ячейке вагона и по галочке, не по всей строке -->
  <div class="cell-detach-wagon" data-keep-select @click="pick.toggle(row as never)">
    <CellMomentWagon :row="{ ...row, num: undefined } as never" :value="value" :column="column as never" />
  </div>
</template>

<script setup lang="ts">
import { inject } from 'vue'

import type { WagonRow } from '@/api/wagons'
import type { CellProps } from '@/shared/components/table/types'
import { WAGON_PICK } from '../../trips/wagonPick'
import CellMomentWagon from './CellMomentWagon.vue'

/**
 * «Вагон» на экране «Отцепить вагоны»: номер вагона и его характеристики (номер в поезде — в колонке «Номер в поезде»,
 * CellTripWagonPick); клик по ячейке отмечает или снимает вагон.
 */
defineProps<CellProps<WagonRow>>()

const pick = inject(WAGON_PICK)!
</script>

<style scoped lang="scss">
.cell-detach-wagon {
  cursor: pointer;
}
</style>
