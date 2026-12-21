<template>
  <!-- пустое поле — номер по порядку: он подсказкой; стрелки меняют номер с соседним вагоном -->
  <div class="row items-center no-wrap q-gutter-x-xs">
    <TextInput
      :model-value="edit.isChosen(row) ? String(edit.numOf(row)) : ''"
      :placeholder="String(edit.numOf(row))"
      mono
      inputmode="numeric"
      width="4.5rem"
      :class="{ 'cell-attach-num-input--bad': edit.isBusy(row) }"
      @update:model-value="change"
    />
    <q-btn
      flat
      dense
      round
      size="sm"
      color="primary"
      icon="arrow_upward"
      :disable="!edit.canMove(row, -1)"
      :title="t('Выше')"
      :aria-label="t('Выше')"
      @click="edit.move(row, -1)"
    />
    <q-btn
      flat
      dense
      round
      size="sm"
      color="primary"
      icon="arrow_downward"
      :disable="!edit.canMove(row, 1)"
      :title="t('Ниже')"
      :aria-label="t('Ниже')"
      @click="edit.move(row, 1)"
    />
  </div>
</template>

<script setup lang="ts">
import { inject } from 'vue'

import type { WagonRow } from '@/api/wagons'
import { t } from '@/boot/i18n'
import TextInput from '@/shared/components/form/TextInput.vue'
import type { CellProps } from '@/shared/components/table/types'
import { parseNum } from '@/shared/trains/wagonNums'
import { ATTACH_NUMS_EDIT } from '../attachNumsEdit'

/**
 * Номер в поезде в диалоге нумерации прицепляемых вагонов (AttachNumsDialog): поле ввода; пустое — номер по порядку,
 * он подсказкой; занятый номер выделен. Стрелки вверх и вниз меняют номер с вагоном выше или ниже.
 */
const props = defineProps<CellProps<WagonRow>>()

const edit = inject(ATTACH_NUMS_EDIT)!

function change(value: string) {
  if (value.trim() === '') {
    edit.setNum(props.row, null)
    return
  }
  const num = parseNum(value)
  if (num !== undefined) edit.setNum(props.row, num)
}
</script>

<style scoped lang="scss">
.cell-attach-num-input--bad :deep(input) {
  color: $zs-error-fg;
}
</style>
