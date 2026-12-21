<template>
  <!-- маршруты рейса ссылкой на состав рейса и статус маршрута рейса плашкой -->
  <div v-if="trips.length > 0" class="trip-links">
    <GroupTitle>{{ t(title) }}</GroupTitle>
    <div v-for="tr in trips" :key="tr.tripRoute.id" class="trip-links__trip">
      <button type="button" class="trip-links__link q-pa-none" @click="open(tr.tripRoute)">
        {{ tripRouteRefDatedText(tr.tripRoute) }}
      </button>
      <DictBadge :id="tr.tripStatusType" dict="TripState" />
    </div>
  </div>
</template>

<script setup lang="ts">
import { useRouter } from 'vue-router'

import type { TripRouteRef } from '@/api/wagons'
import { t } from '@/boot/i18n'
import DictBadge from '@/shared/components/DictBadge.vue'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import { tripRouteRefDatedText } from '@/shared/trips/tripRefText'
import { openTripComposition } from './openTripComposition'

/**
 * Блок «Рейсы» правой панели вагона: маршрут рейса ссылкой на экран состава рейса с этим маршрутом рейса (состав на
 * его отправление) и его статус плашкой.
 * title — подпись блока на русском, по умолчанию «Рейсы». Рейсов нет — блока нет. Справочник TripState готовит страница.
 */
withDefaults(defineProps<{ trips: { tripRoute: TripRouteRef; tripStatusType: number }[]; title?: string }>(), {
  title: 'Рейсы',
})

const router = useRouter()

function open(tr: TripRouteRef) {
  void openTripComposition(router, tr.trip, tr.id)
}
</script>

<style scoped lang="scss">
.trip-links {
  display: flex;
  flex-direction: column;
  gap: 0.5rem;
}

.trip-links__trip {
  display: flex;
  align-items: center;
  gap: 0.5rem;
}

.trip-links__link {
  border: 0;
  background: none;
  color: $primary;
  font: inherit;
  text-align: left;
  cursor: pointer;
}
</style>
