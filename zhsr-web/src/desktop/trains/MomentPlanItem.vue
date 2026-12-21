<template>
  <div class="moment-plan" :class="{ 'moment-plan--selected': selected }">
    <div>
      <span @click.stop
        ><SoftLink text="{time}" :params="{ time: formatDateTime(change.dt) }" @click="emit('select')"
      /></span>
      <span v-if="change.overdue" class="moment-plan__overdue q-ml-xs">{{ t('план просрочен') }}</span>
    </div>
    <span class="moment-plan__what"><ChangeTitle :change="change" /></span>
    <span>{{ t('Станция: {station}', { station: dictManager.getValue('Station', changeStation(change)) }) }}</span>
    <span v-if="change.tripRoute && change.tripRoute.id === selectedTrip">{{ t('в выбранном маршруте') }}</span>
    <span v-else-if="change.tripRoute">
      {{ t('Маршрут:') }}
      <span @click.stop
        ><SoftLink text="{n}" :params="{ n: change.tripRoute.routeNumber }" @click="emit('trip', change.tripRoute.id)"
      /></span>
      {{ t('от {date}', { date: formatDateTime(change.tripRoute.plannedDt) }) }}
    </span>
    <span v-if="withComment && change.comment" class="moment-plan__muted">{{ change.comment }}</span>
  </div>
</template>

<script setup lang="ts">
import type { CompositionChange } from '@/api/composition'
import { changeStation } from '@/api/composition'
import { t } from '@/boot/i18n'
import SoftLink from '@/shared/components/form/SoftLink.vue'
import { dictManager } from '@/shared/dict/DictManager'
import { formatDateTime } from '@/shared/format'
import ChangeTitle from '@/shared/trains/ChangeTitle.vue'

/**
 * Ожидающий план вагона — в колонке планов состава и в панели рейса: время (мягкой ссылкой, событие select — выбрать
 * запись плана в журнале) и в той же строке «план просрочен», «Прицепка вагона 12345 на 3» или «Отцепка вагона 12345»,
 * «Станция: …», маршрут рейса плана: выбранный на экране — «в выбранном маршруте», другой — «Маршрут: 655 от 22.12
 * 12:45» (номер мягкой ссылкой, событие trip с id маршрута рейса). withComment — ещё основания и примечания. Справочник Station готовит страница.
 */
withDefaults(
  defineProps<{ change: CompositionChange; selected: boolean; selectedTrip: number | null; withComment?: boolean }>(),
  { withComment: false },
)
const emit = defineEmits<{ select: []; trip: [id: number] }>()
</script>

<style scoped lang="scss">
.moment-plan {
  display: flex;
  flex-direction: column;
  gap: 0.1rem;

  &--selected {
    background: $zs-row-selected-bg;
  }
}

.moment-plan__muted {
  color: $zs-text-muted;
}

.moment-plan__what {
  font-weight: 600;
}

.moment-plan__overdue {
  color: $zs-error-fg;
  font-weight: 600;
}
</style>
