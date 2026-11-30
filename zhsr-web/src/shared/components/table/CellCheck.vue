<template>
  <q-checkbox
    :model-value="marks.isChecked(row.id)"
    :disable="marks.isDisabled()"
    dense
    @click.stop
    @update:model-value="marks.toggle(row.id)"
  />
</template>

<script setup lang="ts" generic="Row extends { id: number }">
import { inject } from 'vue'

import { CHECK_LIST } from './checkList'
import type { CellProps } from './types'

/** Галочка строки таблицы CheckList. */
defineProps<CellProps<Row>>()

const marks = inject(CHECK_LIST)!
</script>
