<template>
  <div>
    <div v-for="(line, i) in lines" :key="i" :class="{ 'zs-sub': i > 0 }">{{ line }}</div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'

import type { TransferWagon } from '@/api/transfers'
import type { CellProps } from '@/shared/components/table/types'

/** Запись передачи вагона в показанном акте: строки возвращает column.format через перевод строки. */
const props = defineProps<CellProps<TransferWagon>>()

const lines = computed(() => (props.column.format?.(props.value as never, props.row) ?? '').split('\n'))
</script>
