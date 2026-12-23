<template>
  <FormDialog
    v-model:show="show"
    min-height="sm"
    :title="tripRoute === null ? 'Отмена рейса' : 'Отмена маршрута рейса'"
    :ok-text="tripRoute === null ? 'Отменить рейс' : 'Отменить маршрут'"
    cancel-text="Не отменять"
    :running="running"
    :error="error"
    @ok="save"
  >
    <div>
      {{
        tripRoute === null
          ? t('Рейс {trip} перейдёт в статус «Отменён». Расположение вагонов не меняется.', { trip: tripName })
          : t('Маршрут {trip} перейдёт в статус «Отменён». Расположение вагонов не меняется.', { trip: tripName })
      }}
    </div>

    <template v-if="plans">
      <div v-if="filled.length === 0" class="q-mt-md">{{ t('Планов, которые будут отменены, нет') }}</div>
      <div v-for="p in filled" :key="p.tripRoute.id" class="q-mt-md">
        <div class="trip-cancel__title">
          {{ t('Будут отменены планы маршрута {number}:', { number: p.tripRoute.routeNumber }) }}
        </div>
        <ul v-if="p.changes.length > 0" class="q-my-xs q-pl-lg">
          <li v-for="c in p.changes" :key="changeKey(c)">
            <ChangeTitle :change="c" />{{ ' • ' + formatDateTime(c.dt) }}
          </li>
        </ul>
        <template v-if="p.responsibles.length > 0">
          <div class="q-mt-sm">{{ t('Ответственные за вагоны') }}</div>
          <ul class="q-my-xs q-pl-lg">
            <li v-for="r in p.responsibles" :key="r.id">{{ responsiblePlanText(r) }}</li>
          </ul>
        </template>
      </div>
    </template>
  </FormDialog>
</template>

<script setup lang="ts">
import { computed, ref, shallowRef } from 'vue'

import type { TripRouteCancelPlans } from '@/api/trips'
import { cancelTrip, cancelTripRoute, previewTripCancel, previewTripRouteCancel } from '@/api/trips'
import { t } from '@/boot/i18n'
import { provideBusy } from '@/shared/busy'
import FormDialog from '@/shared/components/dialog/FormDialog.vue'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import { formatDateTime } from '@/shared/format'
import ChangeTitle from '@/shared/trains/ChangeTitle.vue'
import { changeKey } from '@/shared/trains/trainJournal'
import { responsiblePlanText } from './responsiblePlanText'

/**
 * Подтверждение отмены рейса или одного его маршрута (задан tripRoute, Ф-РЕЙ-05): перечень планов состава и
 * ответственных, которые отменятся. Пока перечень не загружен, отмены нет: основная кнопка загружает его снова. Открывается через openDialog, результат — true.
 */
const props = withDefaults(defineProps<{ tripId: number; tripRoute?: number | null; tripName: string }>(), {
  tripRoute: null,
})

const show = defineModel<boolean>('show', { default: false })
const emit = defineEmits<{ done: [cancelled: boolean] }>()

const busy = provideBusy()
const running = ref(false)
const error = ref<ShownError | null>(null)

/** Планы по маршрутам рейса; null — не загружены. */
const plans = shallowRef<TripRouteCancelPlans[] | null>(null)
const filled = computed(() => (plans.value ?? []).filter((p) => p.changes.length > 0 || p.responsibles.length > 0))

async function load() {
  error.value = null
  try {
    plans.value = await busy.run(async () =>
      props.tripRoute === null
        ? await previewTripCancel(props.tripId)
        : [await previewTripRouteCancel(props.tripRoute)],
    )
  } catch (e) {
    error.value = shownError(e)
  }
}
void load()

async function save() {
  if (busy.active.value) return
  if (!plans.value) {
    await load()
    return
  }
  error.value = null
  running.value = true
  try {
    if (props.tripRoute === null) await cancelTrip(props.tripId)
    else await cancelTripRoute(props.tripRoute)
    emit('done', true)
  } catch (e) {
    error.value = shownError(e)
  } finally {
    running.value = false
  }
}
</script>

<style scoped lang="scss">
.trip-cancel__title {
  font-weight: 600;
}
</style>
