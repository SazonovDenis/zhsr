<template>
  <!-- в рейсе — сам рейс; иначе вид и место: «Депо: Вагонное депо Астана» -->
  <div v-if="row.locationType === LocationType.TRIP">{{ wagonPlace(row) }}</div>
  <div v-else-if="row.locationType === null">—</div>
  <div v-else>{{ dictManager.getValue('LocationKind', row.locationType) }}: {{ wagonPlace(row) }}</div>
</template>

<script setup lang="ts">
import type { WagonRow } from '@/api/wagons'
import type { CellProps } from '@/shared/components/table/types'
import { LocationType } from '@/shared/constants/systemDicts'
import { dictManager } from '@/shared/dict/DictManager'
import { wagonPlace } from '@/shared/wagonPlace'

/**
 * Расположение вагона в списке генератора QR-кодов: как в списке «Вагоны» (CellWagonLocation), но без ответственных.
 */
defineProps<CellProps<WagonRow>>()
</script>
