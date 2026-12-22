<template>
  <!-- галочка и сразу за ней номер в поезде -->
  <div class="row items-center no-wrap">
    <q-checkbox
      :model-value="pick.isPicked(row)"
      :disable="!!fit.block && !pick.isPicked(row)"
      :title="fit.block || undefined"
      dense
      @update:model-value="pick.toggle(row)"
    />
    <div class="cell-trip-wagon-pick__num q-ml-sm">{{ num ?? '' }}</div>
  </div>
  <!-- у вагона с проблемами под галочкой — ссылка «Проблемы»: панель проблем вагона внизу (CouplingFrame); у
       неотмеченного — серая, но работает; клик по ссылке не отмечает вагон и не выделяет строку -->
  <div v-if="hasProblems" class="cell-trip-wagon-pick__problems" data-keep-select @click.stop>
    <SoftLink
      text="Проблемы"
      :class="{ 'cell-trip-wagon-pick__problems--muted': !pick.isPicked(row) }"
      @click="panel.show(row.id)"
    />
  </div>
</template>

<script setup lang="ts">
import { computed, inject } from 'vue'

import type { WagonRow } from '@/api/wagons'
import type { CellProps } from '@/shared/components/table/types'
import SoftLink from '@/shared/components/form/SoftLink.vue'
import { COUPLING_PANEL } from '../../trains/couplingPanel'
import { WAGON_PICK } from '../wagonPick'

/**
 * Колонка «Номер в поезде» экрана «Отцепить вагоны»: отметка выбора и сразу за ней номер в поезде. Вагон выбрать нельзя
 * — отметка серая, причина в подсказке; у отмеченного отметку можно снять. У вагона с проблемами под галочкой — ссылка «Проблемы».
 */
const props = defineProps<CellProps<WagonRow>>()

const pick = inject(WAGON_PICK)!
const fit = computed(() => pick.fit(props.row))
const panel = inject(COUPLING_PANEL)!
const hasProblems = computed(() => panel.has(props.row.id))
// номер в поезде: у строки состава он есть
const num = computed(() => (props.row as WagonRow & { num?: number | null }).num)
</script>

<style scoped lang="scss">
// место под номер: галочки и номера всех строк стоят ровно
.cell-trip-wagon-pick__num {
  flex: none;
  width: 1.5rem;
  text-align: center;
}

// ссылка под галочкой — одной строкой, с отступом сверху; колонка галочки узкая: ссылка выходит в ячейку «Вагон»
// под номер в поезде, номер стоит сразу после галочки
.cell-trip-wagon-pick__problems {
  margin-top: 0.4rem;
  white-space: nowrap;
}

// у неотмеченного вагона ссылка серая, но работает
.cell-trip-wagon-pick__problems .cell-trip-wagon-pick__problems--muted {
  color: $zs-text-muted;
}
</style>
