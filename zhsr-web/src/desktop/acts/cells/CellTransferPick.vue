<template>
  <q-checkbox :model-value="pick.isPicked(row.id)" dense @click.stop @update:model-value="pick.toggle(row.id)" />
</template>

<script setup lang="ts">
import { inject } from 'vue'

import type { TransferWagon } from '@/api/transfers'
import type { CellProps } from '@/shared/components/table/types'
import { TRANSFER_PICK } from '../transferChoice'

/** Отметка вагона показанного акта — первой колонкой. */
defineProps<CellProps<TransferWagon>>()

const pick = inject(TRANSFER_PICK)!
</script>
