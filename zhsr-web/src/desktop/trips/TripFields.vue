<template>
  <!-- маршруты рейса по порядку: номер маршрута ссылкой на редактор маршрута, название, плановое отправление, статус,
       вагоны состава по типам и отметки маршрута рейса -->
  <div class="trip-fields">
    <div
      v-for="r in routes"
      :key="r.item.id"
      class="trip-fields__route q-pa-sm"
      :class="{ 'trip-fields__route--selected': r.item.id === selected }"
      @click="emit('select', r.item.id)"
    >
      <div class="row items-center no-wrap q-gutter-x-sm">
        <span class="trip-fields__number" @click.stop>
          <SoftRouteLink
            text="{number}"
            :params="{ number: r.item.routeNumber }"
            :to="{ name: 'route-edit', params: { id: r.item.route } }"
          />
        </span>
        <span class="trip-fields__name">{{ r.item.name }}</span>
        <DictBadge :id="r.item.tripStatusType" dict="TripState" class="q-ml-auto" />
      </div>
      <div class="zs-sub">{{ formatDateTime(r.item.departedDt ?? r.item.plannedDt) }}</div>
      <!-- вагоны состава по типам; пока не загружены — строки нет -->
      <WagonTypeCounts v-if="r.wagonTypes" :types="r.wagonTypes" full class="q-mt-xs" />
      <!-- отменённый маршрут рейса: кто и когда отменил -->
      <div v-if="r.note" class="zs-sub q-mt-xs">{{ r.note }}</div>
      <div v-if="r.actions.length > 0" class="trip-fields__actions q-mt-xs" @click.stop>
        <SoftLink
          v-for="a in r.actions"
          :key="a.label"
          :text="a.label"
          :disabled="!!a.reason"
          :title="a.reason || undefined"
          @click="a.run()"
        />
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'

import type { TripRouteItem } from '@/api/trips'
import DictBadge from '@/shared/components/DictBadge.vue'
import SoftLink from '@/shared/components/form/SoftLink.vue'
import SoftRouteLink from '@/shared/components/form/SoftRouteLink.vue'
import type { RowAction } from '@/shared/components/table/rowMenu'
import WagonTypeCounts from '@/shared/components/WagonTypeCounts.vue'
import { TripStatus } from '@/shared/constants/systemDicts'
import { formatDateTime } from '@/shared/format'
import { isMarkExpired } from './tripActions'

/**
 * Маршруты рейса в панели рейса (Ф-РЕЙ-00) по порядку: номер маршрута ссылкой на редактор маршрута, название текстом,
 * плановое (у отправленного — фактическое) отправление, статус, вагоны состава по типам и отметки маршрута рейса.
 * Отметки — по статусу маршрута рейса: в плане — отправление и отмена маршрута, в пути — прибытие, исправление и отмена
 * отправления, выполненный — исправление и отмена прибытия, отменённый — возврат, вагоны — какими были до отмены; исправление и отмена отметки видны 10 минут после неё.
 * Клик по маршруту рейса выбирает его (событие select). Справочники TripState и WagonType готовит страница.
 *
 * @prop wagonTypes тип каждого вагона состава маршрута рейса по его id; маршрута рейса нет — не загружены
 * @prop notes кто и когда отменил маршрут рейса по его id
 * @prop actionsOf отметки маршрута рейса (useTripActions.routeActionsOf)
 */
const props = defineProps<{
  tripRoutes: TripRouteItem[]
  selected: number | null
  wagonTypes: Map<number, number[]>
  notes: Map<number, string>
  actionsOf: (tr: TripRouteItem) => RowAction[]
}>()
const emit = defineEmits<{ select: [tripRoute: number] }>()

/** Отметки, которые показываются в статусе маршрута рейса. */
const SHOWN: Record<number, string[]> = {
  [TripStatus.PLANNED]: ['Отметить отправление', 'Отменить маршрут'],
  [TripStatus.IN_PROGRESS]: ['Отметить прибытие', 'Исправить отправление', 'Отменить отправление'],
  [TripStatus.DONE]: ['Исправить прибытие', 'Отменить прибытие'],
  [TripStatus.CANCELLED]: ['Вернуть маршрут'],
}

const routes = computed(() =>
  [...props.tripRoutes]
    .sort((a, b) => a.seq - b.seq)
    .map((item) => {
      const shown = SHOWN[item.tripStatusType] ?? []
      const actions = props.actionsOf(item).filter((a) => shown.includes(a.label) && !isMarkExpired(a))
      return { item, wagonTypes: props.wagonTypes.get(item.id) ?? null, note: props.notes.get(item.id) ?? '', actions }
    }),
)
</script>

<style scoped lang="scss">
.trip-fields {
  display: flex;
  flex-direction: column;
  gap: 0.4rem;
  font-size: 0.8rem;
}

.trip-fields__route {
  border: $zs-gray-border;
  border-radius: 0.4rem;
  cursor: pointer;

  &--selected {
    border-color: $zs-selected-border;
    background: $zs-selected-bg;
  }
}

.trip-fields__number {
  flex: none;
  font-weight: 600;
}

.trip-fields__name {
  overflow: hidden;
  min-width: 0;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.trip-fields__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 0.2rem 0.8rem;
}
</style>
