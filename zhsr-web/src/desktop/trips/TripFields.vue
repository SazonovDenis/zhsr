<template>
  <SidePanelFields>
    <span>{{ t('Маршрут') }}</span>
    <span>
      <SoftRouteLink
        text="{number}"
        :params="{ number: trip.trainNumber }"
        :to="{ name: 'route-edit', params: { id: trip.route } }"
      />
      • {{ trip.name }}
    </span>
    <span>{{ t('Поезд') }}</span>
    <span>
      <span class="q-mr-sm">{{ trip.train ? trip.train.name : t('не назначен') }}</span>
      <SoftLink
        text="Формирование поезда"
        :disabled="!!formReason"
        :title="formReason || undefined"
        @click="emit('form')"
      />
      <!-- вагоны поезда рейса по типам; пока не загружены — строки нет -->
      <div v-if="wagonTypes" class="q-mt-xs">
        <WagonTypeCounts :types="wagonTypes" full />
      </div>
    </span>
  </SidePanelFields>
</template>

<script setup lang="ts">
import type { TrainRef } from '@/api/trains'
import { t } from '@/boot/i18n'
import SoftLink from '@/shared/components/form/SoftLink.vue'
import SoftRouteLink from '@/shared/components/form/SoftRouteLink.vue'
import WagonTypeCounts from '@/shared/components/WagonTypeCounts.vue'
import SidePanelFields from '../frame/SidePanelFields.vue'

/**
 * Атрибуты рейса в панели списка рейсов: маршрут (номер поезда маршрута ссылкой на редактор маршрута, название
 * текстом) и поезд — обозначение, мягкая ссылка «Формирование поезда» (событие form) и под ними вагоны по типам.
 *
 * @prop formReason почему поезд не формировать; пусто — можно
 * @prop wagonTypes тип каждого вагона поезда рейса по порядку; null — не загружены или поезда нет
 */
defineProps<{
  trip: { route: number; trainNumber: string; name: string; train: TrainRef | null }
  formReason: string
  wagonTypes: number[] | null
}>()
const emit = defineEmits<{ form: [] }>()
</script>
