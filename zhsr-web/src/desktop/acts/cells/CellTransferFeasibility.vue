<template>
  <div class="cell-transfer-feasibility">{{ text }}</div>
</template>

<script setup lang="ts">
import { computed, inject } from 'vue'

import type { TransferWagon } from '@/api/transfers'
import { t } from '@/boot/i18n'
import type { CellProps } from '@/shared/components/table/types'
import { TRANSFER_CHOICE } from '../transferChoice'

/**
 * Колонка «Выполнимость» при оформлении передачи, как в прицепке: «Невозможно выполнить» — у вагона есть блокеры,
 * «Конфликт планов» — передача помешает планам вагона; подробно — в панели справа (TransferIssues).
 */
const props = defineProps<CellProps<TransferWagon>>()

const choice = inject(TRANSFER_CHOICE)!

const text = computed(() => {
  const notes = choice.notesOf(props.row.id)
  if (notes?.blockers?.length) return t('Невозможно выполнить')
  return notes?.notes.length ? t('Конфликт планов') : ''
})
</script>

<style scoped lang="scss">
.cell-transfer-feasibility {
  font-size: 0.8rem;
  line-height: 1.4;
}
</style>
