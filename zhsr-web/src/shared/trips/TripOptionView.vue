<template>
  <div class="trip-option">
    <div class="trip-option__main">
      <div class="trip-option__label">
        {{ trip.routeNumbers }} • {{ tripOptionNames(trip) }} • {{ formatDateTime(trip.plannedDt) }}
      </div>
      <div class="trip-option__sub">{{ sub }}</div>
      <div v-if="foundStops" class="trip-option__sub">{{ foundStops }}</div>
    </div>
    <DictBadge :id="trip.tripStatusType" dict="TripState" class="trip-option__state" />
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'

import type { TripOption } from '@/api/trips'
import { t } from '@/boot/i18n'
import { formatHourMin } from '@/desktop/routes/duration'
import DictBadge from '@/shared/components/DictBadge.vue'
import { searchable } from '@/shared/components/choice/choice'
import { dictManager } from '@/shared/dict/DictManager'
import { formatDateTime } from '@/shared/format'
import { tripOptionNames } from './tripOptionItem'

/**
 * Рейс одной строкой (фильтр «Рейс»): номера маршрутов рейса, их названия и плановое отправление через точку, под ними
 * длина маршрутов и время в пути рейса; справа состояние рейса плашкой, как в списке рейсов (DictBadge). query — текст поиска
 * выпадающего списка: если в нём название станции рейса, третьей строкой показаны станции. Станции — справочник Station:
 * его загружает владелец выпадающего списка.
 */
const props = defineProps<{ trip: TripOption; query?: string }>()

// «1 228 км • 19 час 5 мин»
const sub = computed(() => {
  const km = t('{km} км', { km: props.trip.tripRoutes.reduce((sum, r) => sum + r.km, 0) })
  const hours = formatHourMin(props.trip.duration)
  return [km, hours].filter((part) => part).join(' • ')
})

// «Астана → Караганды → Алматы», когда поиск находит одну из станций; иначе пусто
const foundStops = computed(() => {
  const query = searchable(props.query ?? '')
  if (!query) return ''
  const stops = props.trip.tripRoutes.flatMap((r) => r.stops).map((station) => dictManager.getValue('Station', station))
  return stops.some((stop) => searchable(stop).includes(query)) ? stops.join(' → ') : ''
})
</script>

<style scoped lang="scss">
.trip-option {
  display: flex;
  align-items: center;
  gap: 0.6rem;
  min-width: 0;
  line-height: 1.2;
}

// в выпадающем списке на широком экране — ширина окна из макета; на телефоне — по ширине списка
@media (min-width: $breakpoint-sm-min) {
  .trip-option--list {
    min-width: 53.1rem;
  }
}

.trip-option__main {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 0.1rem;
  min-width: 0;
}

.trip-option__label {
  font-size: 0.8rem;
  font-weight: 600;
  overflow-wrap: anywhere;
}

.trip-option__sub {
  color: $zs-text-muted;
  font-size: 0.8rem;
}

.trip-option__state {
  flex: none;
}
</style>
