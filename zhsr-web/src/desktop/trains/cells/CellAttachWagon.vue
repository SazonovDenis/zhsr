<template>
  <!-- отметка вагона — только галочкой; щелчок по ячейке выделяет строку -->
  <CellMomentWagon :row="row as never" :value="value" :column="column as never" />
  <div v-if="fit.block && !fit.busy" class="cell-attach-wagon__block">{{ fit.block }}</div>
</template>

<script setup lang="ts">
import { computed, inject } from 'vue'

import type { WagonRow } from '@/api/wagons'
import type { CellProps } from '@/shared/components/table/types'
import { ATTACH_PICK } from '../attachPick'
import CellMomentWagon from './CellMomentWagon.vue'

/**
 * «Вагон» на экране «Прицепить вагоны»: номер вагона и его характеристики (номер в поезде — в колонке «Номер в поезде»,
 * CellAttachPick); ниже — почему вагон не выбирается. Предупреждения, с которыми выбрать можно, — не в строке: ссылка
 * «Проблемы» под галочкой.
 */
const props = defineProps<CellProps<WagonRow>>()

const pick = inject(ATTACH_PICK)!
const fit = computed(() => pick.fit(props.row))
</script>

<style scoped lang="scss">
.cell-attach-wagon__block {
  color: $zs-error-fg;
  font-size: 0.7rem;
  font-weight: 600;
}
</style>
