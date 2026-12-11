<template>
  <div class="zs-mono text-weight-bold">{{ row.number }}</div>
  <div>{{ dictManager.getValue('WagonType', row.wagonType) }}</div>
</template>

<script setup lang="ts">
import type { WagonRow } from '@/api/wagons'
import type { CellProps } from '@/shared/components/table/types'
import { dictManager } from '@/shared/dict/DictManager'

/** Список вагонов: номер жирным, под ним тип вагона обычным шрифтом. */
defineProps<CellProps<WagonRow>>()
</script>
