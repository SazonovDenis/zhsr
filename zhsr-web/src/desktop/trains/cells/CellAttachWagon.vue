<template>
  <!-- отметка вагона - по ячейке вагона и по галочке, не по всей строке -->
  <div class="cell-attach-wagon row no-wrap items-start" data-keep-select @click="pick.toggle(row)">
    <!-- место под номер есть у каждой строки: блоки вагонов стоят ровно -->
    <div class="cell-attach-wagon__num q-mr-sm">
      <WagonNum v-if="num !== undefined" :num="num" :bad="pick.isBusyNum(row)" @change="pick.setNum(row, $event)" />
    </div>
    <CellMomentWagon :row="row as never" :value="value" :column="column as never" />
  </div>
  <div v-if="!fit.busy && fit.block" class="cell-attach-wagon__block">{{ fit.block }}</div>
  <template v-else>
    <div v-for="(note, i) in fit.notes" :key="i" class="cell-attach-wagon__warn"><PhraseView :phrase="note" /></div>
  </template>
</template>

<script setup lang="ts">
import { computed, inject } from 'vue'

import type { WagonRow } from '@/api/wagons'
import type { CellProps } from '@/shared/components/table/types'
import PhraseView from '@/shared/trains/PhraseView.vue'
import WagonNum from '@/shared/trains/WagonNum.vue'
import { ATTACH_PICK } from '../attachPick'
import CellMomentWagon from './CellMomentWagon.vue'

/**
 * «Вагон» на экране «Прицепить вагоны»: как в составе поезда; у отмеченного — номер в поезде с карандашом; ниже — почему вагон не выбирается или предупреждения,
 * с которыми выбрать можно.
 */
const props = defineProps<CellProps<WagonRow>>()

const pick = inject(ATTACH_PICK)!
const fit = computed(() => pick.fit(props.row))
const num = computed(() => pick.numOf(props.row))
</script>

<style scoped lang="scss">
.cell-attach-wagon {
  cursor: pointer;
}

.cell-attach-wagon__num {
  flex: none;
  width: 6rem;
}

.cell-attach-wagon__block {
  color: $zs-error-fg;
  font-size: 0.7rem;
  font-weight: 600;
}

.cell-attach-wagon__warn {
  color: $zs-text-muted;
  font-size: 0.7rem;
  font-style: italic;

  // фраза без номера вагона начинается с заглавной буквы
  &::first-letter {
    text-transform: uppercase;
  }
}
</style>
