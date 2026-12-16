<template>
  <div class="cell-act-number">
    <div>{{ number }}</div>
    <StatusBadge v-if="badge" :tone="bad ? 'bad' : 'neutral'">{{ badge }}</StatusBadge>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'

import type { Transfer } from '@/api/transfers'
import StatusBadge from '@/shared/components/StatusBadge.vue'
import type { CellProps } from '@/shared/components/table/types'
import { TransferStatus } from '@/shared/constants/systemDicts'
import { isOverdue } from '../transferStates'

/**
 * Номер акта и под ним плашка состояния: column.format возвращает «номер», перевод строки и текст плашки (пусто —
 * плашки нет). Плашка красная у отказанного акта и у просроченного плана, иначе серая.
 */
const props = defineProps<CellProps<Transfer>>()

const lines = computed(() => (props.column.format?.(props.value as never, props.row) ?? '').split('\n'))
const number = computed(() => lines.value[0])
const badge = computed(() => lines.value[1])
const bad = computed(() =>
  props.row.wagons.some((w) => isOverdue(w) || w.transferStatusType === TransferStatus.REJECTED),
)
</script>

<style scoped lang="scss">
.cell-act-number {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 0.2rem;
}

// текст плашки стоит под началом номера: боковой отступ плашки (0.6rem) уходит влево за границу ячейки
.cell-act-number :deep(.badge) {
  margin-left: -0.6rem;
}
</style>
