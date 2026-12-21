<template>
  <div class="row no-wrap items-start">
    <!-- порядковый номер — отдельно от блока вагона; у вагона вне состава место под номер пустое: блоки стоят ровно -->
    <div v-if="row.num !== undefined" class="cell-moment-wagon__num text-center q-mr-sm">{{ row.num }}</div>
    <div>
      <div class="zs-mono text-weight-bold">{{ row.number }}</div>
      <div
        v-for="mark in (row.marks ?? []).filter((x) => !x.planned)"
        :key="mark.text"
        class="cell-moment-wagon__mark"
        :class="{ 'cell-moment-wagon__mark--muted': mark.muted }"
      >
        {{ mark.text }}
      </div>
      <div>{{ dictManager.getValue('WagonType', row.wagonType) }}</div>
      <div class="zs-sub">{{ dictManager.getValue('WagonModel', row.modelType) }}</div>
    </div>
  </div>
</template>

<script setup lang="ts">
import type { CompositionWagon } from '@/api/composition'
import type { CellProps } from '@/shared/components/table/types'
import { dictManager } from '@/shared/dict/DictManager'
import type { WagonMark } from '@/shared/trains/tripWagonMarks'

/**
 * Вагон в составе поезда: номер в поезде (num; у строки без num его нет), рядом номер вагона жирным, под ним пометки о выполненных прицепках и отцепках рейса, тип и модель. Пометок
 * «по плану» нет: планы — в колонке «Запланировано на рейс».
 */
defineProps<CellProps<CompositionWagon & { marks?: WagonMark[]; num?: number | null }>>()
</script>

<style scoped lang="scss">
.cell-moment-wagon__num {
  flex: none;
  width: 1.5rem;
}

.cell-moment-wagon__mark {
  font-size: 0.8rem;

  &--muted {
    color: $zs-text-muted;
  }
}
</style>
