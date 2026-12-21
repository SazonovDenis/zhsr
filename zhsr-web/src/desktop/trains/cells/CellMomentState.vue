<template>
  <template v-if="row.wagonStatusType !== null">
    <DictBadge :id="row.wagonStatusType" dict="WagonState" class="cell-moment-state" />
    <div v-if="row.dbegStatus" class="zs-sub">{{ since(row.dbegStatus, row.momentAt ?? nowMinute) }}</div>
  </template>
  <div v-else>—</div>
</template>

<script setup lang="ts">
import type { CompositionMomentWagon } from '@/api/composition'
import { t } from '@/boot/i18n'
import DictBadge from '@/shared/components/DictBadge.vue'
import type { CellProps } from '@/shared/components/table/types'
import { formatDateTime } from '@/shared/format'
import { nowMinute, sinceText } from '@/shared/since'

/**
 * Состояние вагона состава плашкой, с какого времени и сколько длится к моменту состава (momentAt, мс; null — сейчас).
 * Длится меньше минуты (например, на отправлении рейса, где состояние только началось) — без срока.
 */
defineProps<CellProps<Pick<CompositionMomentWagon, 'wagonStatusType' | 'dbegStatus'> & { momentAt: number | null }>>()

/** «с 30.11 14:56, 10 час»; срок меньше минуты не пишется: «с 30.11 14:56». at — момент состава, мс. */
function since(iso: string, at: number): string {
  return at - Date.parse(iso) < 60_000 ? t('с {date}', { date: formatDateTime(iso) }) : sinceText(iso, at)
}
</script>

<style scoped lang="scss">
// как в списке вагонов: плашка выступает влево на свой отступ, текст плашки стоит ровно по краю колонки
.cell-moment-state {
  margin: 0 0 0.2rem -0.5rem;
}
</style>
