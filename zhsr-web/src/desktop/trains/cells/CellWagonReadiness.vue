<template>
  <div v-if="readiness" class="cell-wagon-readiness">
    <ReadinessChip v-for="(e, i) in readiness.entries" :key="i" :level="e.level" :icon="e.icon" :svg="e.svg">{{
      e.title
    }}</ReadinessChip>
    <ReadinessChip v-for="r in readiness.ready" :key="r.text" :level="ReadinessLevel.OK" :icon="r.icon" :svg="r.svg">{{
      r.text
    }}</ReadinessChip>
  </div>
</template>

<script setup lang="ts">
import { computed, inject } from 'vue'

import ReadinessChip from '@/shared/components/ReadinessChip.vue'
import type { CellProps } from '@/shared/components/table/types'
import { ReadinessLevel } from '@/shared/constants/ReadinessLevel'
import { TRIP_READINESS } from '../tripMoment'

/**
 * Готовность вагона состава на момент — только плашками: неготовности цветом своего уровня (ReadinessLevel), затем
 * выполненные пункты зелёными. Пояснения и действия неготовностей — в панели поезда (TrainWagonDetails). Пункты
 * считает wagonReadiness.
 */
const props = defineProps<CellProps<{ key: number }>>()

const readinessOf = inject(TRIP_READINESS)!
const readiness = computed(() => readinessOf(props.row.key))
</script>

<style scoped lang="scss">
.cell-wagon-readiness {
  display: flex;
  flex-wrap: wrap;
  gap: 0.4rem;
}
</style>
