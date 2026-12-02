<template>
  <div class="cell-act-number">
    <div>{{ number }}</div>
    <StatusBadge v-if="badge" :tone="row.actStatusType === ActStatus.REJECTED ? 'bad' : 'neutral'">{{ badge }}</StatusBadge>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'

import type { Transfer } from '@/api/transfers'
import StatusBadge from '@/shared/components/StatusBadge.vue'
import type { CellProps } from '@/shared/components/table/types'
import { ActStatus } from '@/shared/constants/systemDicts'

/**
 * Номер акта и под ним плашка состояния: column.format возвращает «номер», перевод строки и текст плашки (пусто —
 * плашки нет). Плашка красная у отказанного акта, серая у отменённого.
 */
const props = defineProps<CellProps<Transfer>>()

const lines = computed(() => (props.column.format?.(props.value as never, props.row) ?? '').split('\n'))
const number = computed(() => lines.value[0])
const badge = computed(() => lines.value[1])
</script>

<style scoped lang="scss">
.cell-act-number {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 0.15rem;
}

// текст плашки стоит под началом номера: боковой отступ плашки (0.6rem) уходит влево за границу ячейки
.cell-act-number :deep(.badge) {
  margin-left: -0.6rem;
}
</style>
