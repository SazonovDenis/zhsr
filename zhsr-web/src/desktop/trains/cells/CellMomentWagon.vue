<template>
  <div class="row no-wrap items-start">
    <!-- порядковый номер — отдельно от блока вагона; у вагона вне состава место под номер пустое: блоки стоят ровно -->
    <div v-if="row.seq !== undefined" class="cell-moment-wagon__seq text-center q-mr-sm">{{ row.seq }}</div>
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
import type { TrainWagon } from '@/api/trains'
import type { CellProps } from '@/shared/components/table/types'
import { dictManager } from '@/shared/dict/DictManager'
import type { WagonMark } from '@/shared/trains/tripWagonMarks'

/**
 * Вагон в составе поезда: порядковый номер (seq; у строки без seq его нет), рядом номер жирным, под ним пометки о выполненных прицепках и отцепках рейса, тип и модель. Пометок
 * «по плану» нет: планы — в колонке «Запланировано на рейс».
 */
defineProps<CellProps<TrainWagon & { marks?: WagonMark[]; seq?: number | null }>>()
</script>

<style scoped lang="scss">
.cell-moment-wagon__seq {
  flex: none;
  width: 1.2rem;
}

.cell-moment-wagon__mark {
  font-size: 0.8rem;

  &--muted {
    color: $zs-text-muted;
  }
}
</style>
