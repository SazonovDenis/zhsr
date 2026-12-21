<template>
  <DialogFrame
    v-model:show="show"
    :title="t('Нумерация в поезде')"
    width="56rem"
    :actions="actions"
    :actions-state-text="busyText"
  >
    <DataTable :columns="columns" :rows="sortedRows" row-key="id" />
  </DialogFrame>
</template>

<script setup lang="ts">
import { computed, provide, shallowRef } from 'vue'

import type { WagonRow } from '@/api/wagons'
import { t } from '@/boot/i18n'
import DialogFrame from '@/shared/components/dialog/DialogFrame.vue'
import type { DialogAction } from '@/shared/components/dialog/types'
import DataTable from '@/shared/components/table/DataTable.vue'
import { defineColumns } from '@/shared/components/table/types'
import { attachNums } from '@/shared/trains/wagonNums'
import { locationAtColumn, wagonColumn } from '../wagons/compositionColumns'
import { ATTACH_NUMS_EDIT } from './attachNumsEdit'
import CellAttachLocationAt from './cells/CellAttachLocationAt.vue'
import CellAttachNumInput from './cells/CellAttachNumInput.vue'

/**
 * Нумерация в поезде всех отмеченных вагонов экрана «Прицепить вагоны»: вагоны по номеру, у каждого поле номера;
 * пустое поле — номер по порядку; стрелки вверх и вниз меняют номер с соседним вагоном. Номера состава used и номера вагонов не повторяются: занятый выделен, сохранить
 * нельзя. Результат — событие done: заданные номера по id вагона (без номера по порядку). Открывается через openDialog.
 */
const props = defineProps<{
  /** отмеченные вагоны по порядку прицепки */
  rows: WagonRow[]
  /** номера состава на момент прицепки */
  used: number[]
  /** заданные номера по id вагона */
  chosen: ReadonlyMap<number, number>
  /** позиция в составе, с которой встают вагоны */
  pos: number
}>()

const emit = defineEmits<{ done: [chosen: Map<number, number>] }>()

const show = defineModel<boolean>('show', { default: false })

const draft = shallowRef(new Map(props.chosen))
const nums = computed(() =>
  attachNums(
    props.used,
    props.rows.map((r) => r.id),
    draft.value,
    props.pos,
  ),
)
const busy = computed(() => {
  const seen = new Set(props.used)
  const res = new Set<number>()
  for (const num of nums.value.values()) {
    if (seen.has(num)) res.add(num)
    seen.add(num)
  }
  return res
})
/** Вагоны по номеру. */
const sortedRows = computed(() => [...props.rows].sort((a, b) => nums.value.get(a.id)! - nums.value.get(b.id)!))
function neighbour(row: WagonRow, dir: -1 | 1): WagonRow | undefined {
  const list = sortedRows.value
  return list[list.findIndex((r) => r.id === row.id) + dir]
}
const busyText = computed(() => (busy.value.size > 0 ? t('Номера в поезде не должны повторяться') : ''))

provide(ATTACH_NUMS_EDIT, {
  numOf: (row) => nums.value.get(row.id)!,
  isChosen: (row) => draft.value.has(row.id),
  isBusy: (row) => busy.value.has(nums.value.get(row.id)!),
  setNum: (row, num) => {
    const next = new Map(draft.value)
    if (num === null) next.delete(row.id)
    else next.set(row.id, num)
    draft.value = next
  },
  canMove: (row, dir) => neighbour(row, dir) !== undefined,
  move: (row, dir) => {
    const other = neighbour(row, dir)
    if (!other) return
    const next = new Map(draft.value)
    next.set(row.id, nums.value.get(other.id)!)
    next.set(other.id, nums.value.get(row.id)!)
    draft.value = next
  },
})

const columns = defineColumns<WagonRow>([
  { field: 'id', title: 'Номер в поезде', width: '10rem', cell: CellAttachNumInput },
  wagonColumn<WagonRow>(),
  { ...locationAtColumn<WagonRow>(CellAttachLocationAt), title: 'Расположение на момент операции' },
])

const actions = computed<DialogAction[]>(() => [
  { title: 'Отмена', left: true },
  { title: 'Применить', default: true, disabled: busy.value.size > 0, exec: () => emit('done', draft.value) },
])
</script>
