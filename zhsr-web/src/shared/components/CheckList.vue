<template>
  <!-- щелчок по строке и пробел на выделенной строке — отметить или снять -->
  <DataTable
    space-pick
    :columns="allColumns"
    :rows="items"
    row-key="id"
    :empty="empty"
    @row-click="toggle(($event as Item).id)"
  />
</template>

<script setup lang="ts" generic="Item extends { id: number }">
import { computed, provide } from 'vue'

import { CHECK_LIST } from './table/checkList'
import CellCheck from './table/CellCheck.vue'
import DataTable from './table/DataTable.vue'
import type { Column } from './table/types'

/**
 * Таблица с отметками галочками в первой колонке: отмечено может быть несколько. columns — остальные колонки (как у
 * DataTable); selected — id отмеченных; щелчок по строке или галочке — событие toggle, отметки ведёт владелец.
 * disabled — только просмотр. empty — текст на русском, когда строк нет.
 *
 *   <CheckList :columns="columns" :items="users" :selected="picked" @toggle="toggle" />
 */
const props = withDefaults(
  defineProps<{ columns: Column<Item>[]; items: Item[]; selected: number[]; disabled?: boolean; empty?: string }>(),
  { disabled: false, empty: 'Нет данных' },
)
const emit = defineEmits<{ toggle: [id: number] }>()

function toggle(id: number) {
  if (!props.disabled) emit('toggle', id)
}

provide(CHECK_LIST, {
  isChecked: (id) => props.selected.includes(id),
  isDisabled: () => props.disabled,
  toggle,
})

const allColumns = computed<Column<Item>[]>(() => [
  { field: 'id', title: '', width: '2.8rem', dense: true, cell: CellCheck },
  ...props.columns,
])
</script>
