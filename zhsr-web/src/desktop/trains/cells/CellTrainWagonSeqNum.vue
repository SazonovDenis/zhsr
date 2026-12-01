<template>
  <div class="row no-wrap items-start">
    <div class="cell-train-wagon-seq-num q-mr-sm">
      <WagonNum :num="row.trainNum" :bad="seq.isBusy(row.wagon)" @change="seq.setNum(row.wagon, $event)" />
    </div>
    <CellMomentWagon :row="row as never" :value="value" :column="column as never" />
  </div>
</template>

<script setup lang="ts">
import { inject } from 'vue'

import type { CellProps } from '@/shared/components/table/types'
import WagonNum from '@/shared/trains/WagonNum.vue'
import { TRAIN_WAGON_SEQ_MOVE } from '../trainWagonSeqMove'
import CellMomentWagon from './CellMomentWagon.vue'

/**
 * «Вагон» окна «Порядок и нумерация вагонов»: как в составе поезда, номер в поезде — с карандашом; повторяющийся номер
 * выделен.
 */
defineProps<CellProps<{ wagon: number; trainNum: number }>>()

const seq = inject(TRAIN_WAGON_SEQ_MOVE)!
</script>

<style scoped lang="scss">
.cell-train-wagon-seq-num {
  flex: none;
  width: 6rem;
}
</style>
