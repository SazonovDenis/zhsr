<template>
  <!-- маршруты рейса по порядку, каждый своей строкой; у рейса из нескольких маршрутов — отправление и статус -->
  <div v-for="r in routes" :key="r.id" class="cell-trip-route__route">
    <div
      class="cell-trip-route__name"
      :class="{ 'cell-trip-route__name--cancelled': r.tripStatusType === TripStatus.CANCELLED }"
    >
      {{ r.routeNumber }} • {{ r.name }}
    </div>
    <div>{{ t('{km} км', { km: r.km }) }} • {{ formatHoursMin(r.duration) }}</div>
    <div v-if="routes.length > 1" class="row items-center q-gutter-x-sm">
      <span>{{ formatDateTime(r.departedDt ?? r.plannedDt) }}</span>
      <DictBadge :id="r.tripStatusType" dict="TripState" />
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'

import type { TripRow } from '@/api/trips'
import { t } from '@/boot/i18n'
import { formatHoursMin } from '@/desktop/routes/duration'
import DictBadge from '@/shared/components/DictBadge.vue'
import type { CellProps } from '@/shared/components/table/types'
import { TripStatus } from '@/shared/constants/systemDicts'
import { formatDateTime } from '@/shared/format'

/**
 * Маршруты рейса по порядку (Ф-РЕЙ-00): у каждого номер маршрута и название, под ними длина маршрута («3921 км») и время
 * в пути («23 ч 30 мин»); у рейса из нескольких маршрутов — ещё плановое (у отправленного — фактическое) отправление и
 * статус маршрута рейса. Отменённый маршрут — зачёркнут.
 */
const props = defineProps<CellProps<TripRow>>()

const routes = computed(() => [...props.row.tripRoutes].sort((a, b) => a.seq - b.seq))
</script>

<style scoped lang="scss">
.cell-trip-route__route + .cell-trip-route__route {
  margin-top: 0.4rem;
}

.cell-trip-route__name {
  font-weight: 600;

  &--cancelled {
    text-decoration: line-through;
  }
}
</style>
