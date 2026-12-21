<template>
  <FormDialog
    v-model:show="show"
    :title="title"
    :ok-text="fix ? 'Сохранить время' : depart ? 'Отметить отправление' : 'Отметить прибытие'"
    :width="fix ? '35rem' : '80rem'"
    :min-height="fix ? 'sm' : 'xl'"
    :running="running"
    :error="error"
    @ok="save"
  >
    <template v-if="fix" #actions-left>
      <SoftLink :text="depart ? 'Отменить отправление' : 'Отменить прибытие'" :disabled="running" @click="cancel" />
    </template>
    <div v-if="tripName" class="q-mb-md">{{ t('Маршрут {trip}', { trip: tripName }) }}</div>
    <FormSection columns="max-content">
      <FormField :label="depart ? 'Фактическое отправление' : 'Фактическое прибытие'">
        <DatePicker v-model="time" with-time :date-text="depart ? 'Фактическое отправление' : 'Фактическое прибытие'" />
      </FormField>
    </FormSection>
    <!-- ответственные за вагоны (Ф-РЕЙ-08): отправление — план на маршрут рейса, прибытие — план после него (у вагона без плана —
         текущие); правки записываются вместо плана временем отметки. Во всю ширину окна -->
    <div v-if="!fix && responsibles" class="trip-mark__resp q-mt-md">
      <GroupTitle class="q-mb-xs">{{ t('Ответственные за вагоны') }}</GroupTitle>
      <TripResponsiblesBoard v-model="draft" :data="responsibles" />
    </div>
    <!-- прибытие: плановые прицепки и отцепки маршрута рейса отмечаются или отменяются до его прибытия -->
    <div v-if="!depart && !fix && planned.length > 0" class="trip-mark__plans q-mt-md">
      <GroupTitle>{{ t('Не отмечены прицепки и отцепки маршрута рейса') }}</GroupTitle>
      <div v-for="c in planned" :key="changeKey(c)" class="trip-mark__plan">
        <span class="zs-mono">{{ changeNumbers(c) }}</span>
        <ChangeLine :change="c" @mark="markPlan" @cancel="cancelPlan" />
      </div>
    </div>
  </FormDialog>
</template>

<script setup lang="ts">
import { date } from 'quasar'
import { computed, ref, shallowRef } from 'vue'

import type { CompositionChange, TripComposition } from '@/api/composition'
import { cancelChangePlan } from '@/api/composition'
import { confirmCancelByWarnings } from '../trains/confirmByWarnings'
import type { TripCrew, TripResponsibles } from '@/api/trips'
import {
  cancelArrival,
  cancelDeparture,
  fetchTripRouteCrew,
  fetchTripResponsibles,
  markArrival,
  markDeparture,
  retimeArrival,
  retimeDeparture,
} from '@/api/trips'
import { t } from '@/boot/i18n'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import { TripResponsibleLayer } from '@/shared/constants/TripResponsibleLayer'
import FormDialog from '@/shared/components/dialog/FormDialog.vue'
import { openDialog } from '@/shared/components/dialog/openDialog'
import FormField from '@/shared/components/form/FormField.vue'
import SoftLink from '@/shared/components/form/SoftLink.vue'
import FormSection from '@/shared/components/form/FormSection.vue'
import DatePicker from '@/shared/components/period/DatePicker.vue'
import { dictManager } from '@/shared/dict/DictManager'
import { changeKey, changeNumbers, isWaiting } from '@/shared/trains/trainJournal'
import type { ShownError } from '@/shared/errors'
import { formError, shownError } from '@/shared/errors'
import { isoDateTime } from '@/shared/format'
import type { ResponsiblesDraft } from '@/shared/trips/tripResponsibles'
import { currentDraft, draftChanges } from '@/shared/trips/tripResponsibles'
import ChangeLine from '../trains/ChangeLine.vue'
import MarkChangeDialog from '../trains/MarkChangeDialog.vue'
import TripResponsiblesBoard from './TripResponsiblesBoard.vue'

/**
 * Диалог отметки отправления (Ф-РЕЙ-03) или прибытия (Ф-РЕЙ-04) маршрута рейса (tripName — его название над временем):
 * фактическое время, по умолчанию — сейчас. fix —
 * время уже сделанной отметки: тогда диалог исправляет её время, а слева — отмена отметки (10 минут после отметки).
 * Отметка показывает ответственных за вагоны (Ф-РЕЙ-08): отправление — план ответственных на маршрут рейса, прибытие — план
 * после него, а у вагона без плана — текущих. Их можно поправить; отметка отрабатывает план, правки — вместо плана у
 * своих вагонов, временем отметки.
 * Прибытие: плановые прицепки и отцепки маршрута рейса показаны списком — маршрут рейса не прибывает, пока каждую не отметят
 * выполненной или не отменят.
 * Открывается через openDialog, результат — маршрут рейса после действия и сообщение о нём.
 */
const props = withDefaults(
  defineProps<{ tripRoute: number; tripName?: string; depart: boolean; fix?: string | null }>(),
  { tripName: '', fix: null },
)

const show = defineModel<boolean>('show', { default: false })
const emit = defineEmits<{ done: [result: { crew: TripCrew; message: string }] }>()

const title = computed(() => {
  if (props.fix) return props.depart ? 'Исправление отправления' : 'Исправление прибытия'
  return props.depart ? 'Отметка об отправлении' : 'Отметка о прибытии'
})

// значение DatePicker — время браузера без пояса, на сервер уходит с поясом
const time = ref<string | null>(date.formatDate(props.fix ? new Date(props.fix) : new Date(), 'YYYY-MM-DDTHH:mm'))
const running = ref(false)
const error = ref<ShownError | null>(null)

// ответственные за вагоны; не загружены — отметка их не меняет; ошибка — в поле ошибки диалога
const responsibles = shallowRef<TripResponsibles | null>(null)
const draft = ref<ResponsiblesDraft>({})
if (!props.fix) {
  Promise.all([
    fetchTripResponsibles(props.tripRoute, props.depart ? TripResponsibleLayer.TRIP : TripResponsibleLayer.ARRIVAL),
    dictManager.prepareDicts('WagonType', 'CrewDuty'),
  ])
    .then(([d]) => {
      responsibles.value = d
      draft.value = currentDraft(d)
    })
    .catch((e: unknown) => (error.value = shownError(e)))
}

// прибытие: плановые прицепки и отцепки маршрута рейса; список свой, ошибка — в поле ошибки диалога
const changes = shallowRef<CompositionChange[]>([])
const planned = computed(() => changes.value.filter(isWaiting))

async function loadChanges() {
  try {
    changes.value = (await fetchTripRouteCrew(props.tripRoute)).changes
  } catch (e) {
    error.value = shownError(e)
  }
}
if (!props.depart && !props.fix) void loadChanges()

async function markPlan(change: CompositionChange) {
  const done = await openDialog<TripComposition>(MarkChangeDialog, { change, inProgress: true })
  if (done) await loadChanges()
}

async function cancelPlan(change: CompositionChange) {
  error.value = null
  if (!(await confirmCancelByWarnings(change))) return
  try {
    await cancelChangePlan(change)
    await loadChanges()
  } catch (e) {
    error.value = shownError(e)
  }
}

async function save() {
  if (!time.value) {
    error.value = formError(t('Укажите время'))
    return
  }
  if (!props.depart && !props.fix && planned.value.length > 0) {
    error.value = formError(t('Отметьте или отмените плановые прицепки и отцепки маршрута рейса'))
    return
  }
  error.value = null
  running.value = true
  try {
    const value = isoDateTime(new Date(time.value))
    if (props.fix) {
      const retime = props.depart ? retimeDeparture : retimeArrival
      emit('done', { crew: await retime(props.tripRoute, value), message: t('Время исправлено') })
    } else {
      const changes = responsibles.value ? draftChanges(responsibles.value, draft.value) : null
      if (props.depart) {
        emit('done', { crew: await markDeparture(props.tripRoute, value, changes), message: t('Отправление отмечено') })
      } else {
        emit('done', { crew: await markArrival(props.tripRoute, value, changes), message: t('Прибытие отмечено') })
      }
    }
  } catch (e) {
    error.value = shownError(e)
  } finally {
    running.value = false
  }
}

async function cancel() {
  error.value = null
  running.value = true
  try {
    const undo = props.depart ? cancelDeparture : cancelArrival
    const message = props.depart ? t('Отправление отменено') : t('Прибытие отменено')
    emit('done', { crew: await undo(props.tripRoute), message })
  } catch (e) {
    error.value = shownError(e)
  } finally {
    running.value = false
  }
}
</script>

<style scoped lang="scss">
// ответственные занимают свободную высоту окна
.trip-mark__resp {
  display: flex;
  flex: 1 1 0;
  flex-direction: column;
  min-height: 18rem;
}

.trip-mark__plan {
  display: flex;
  align-items: center;
  gap: 0.8rem;
  font-size: 0.8rem;
}
</style>
