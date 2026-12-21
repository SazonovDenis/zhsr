<template>
  <template v-if="row.locationAt">
    <!-- в рейсе — сам рейс; иначе вид и место: «Депо: Вагонное депо Астана» -->
    <div v-if="row.locationAt.locationType === LocationType.TRIP">{{ journalPlace(row.locationAt) }}</div>
    <div v-else>
      {{ dictManager.getValue('LocationKind', row.locationAt.locationType) }}: {{ journalPlace(row.locationAt) }}
    </div>
    <div v-if="row.dbegLocationAt" class="zs-sub">
      {{ t('с {date}', { date: formatDateTime(row.dbegLocationAt) }) }}
    </div>
    <div class="zs-sub">
      {{ responsibles.length > 1 ? t('ответственные:') : t('ответственный:') }}
      <UserNames :users="responsibles" />
    </div>
  </template>
  <div v-else class="zs-sub">—</div>
</template>

<script setup lang="ts">
import { computed } from 'vue'

import type { WagonRow } from '@/api/wagons'
import { t } from '@/boot/i18n'
import type { CellProps } from '@/shared/components/table/types'
import UserNames from '@/shared/components/UserNames.vue'
import { LocationType } from '@/shared/constants/systemDicts'
import { dictManager } from '@/shared/dict/DictManager'
import { formatDateTime } from '@/shared/format'
import { journalPlace } from '../../wagons/journalText'

/**
 * Колонка «Расположение на момент операции» экрана «Прицепить вагоны»: где вагон на момент прицепки (по журналу, а
 * планом — с учётом ожидающих планов), с какого времени он там и ответственные за вагон на этот момент. Вагона тогда
 * ещё не было — прочерк.
 */
const props = defineProps<CellProps<WagonRow>>()

const responsibles = computed(() => props.row.responsibleUsrsAt ?? [])
</script>
