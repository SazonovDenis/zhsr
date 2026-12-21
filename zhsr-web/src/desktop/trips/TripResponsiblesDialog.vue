<template>
  <FormDialog
    v-model:show="show"
    min-height="xl"
    title="Ответственные за вагоны"
    ok-text="Сохранить"
    width="80rem"
    :running="running"
    :error="error"
    @ok="save"
  >
    <!-- маршрут рейса: в рейсе несколько неотменённых маршрутов — выбор; ответственные — у каждого свои -->
    <div v-if="routeItems.length > 1" class="row items-center q-gutter-md q-mb-sm">
      <FieldLabel>{{ t('Маршрут') }}</FieldLabel>
      <CbSegment
        :model-value="current"
        single
        required
        :values="routeItems"
        @update:model-value="setRoute($event as number)"
      />
    </div>
    <!-- план или факт; план — с планового отправления или прибытия (выбор момента), факт — с введённого времени -->
    <div class="row items-center q-gutter-md">
      <CbSegment :model-value="kind" single required :values="kinds" @update:model-value="setKind($event as Kind)" />
      <CbSegment
        v-if="kind === 'plan'"
        :model-value="moment"
        single
        required
        :values="moments"
        @update:model-value="setMoment($event as Moment)"
      />
      <!-- подпись — снаружи поля даты; у плана время подставлено и не правится -->
      <div class="row no-wrap items-center">
        <FieldLabel class="q-mr-sm">{{ t('Назначить с') }}</FieldLabel>
        <fieldset :disabled="kind === 'plan'" class="resp-dialog__time q-pa-none q-ma-none">
          <DatePicker
            :model-value="shownTime"
            with-time
            date-text="Назначить ответственных начиная с"
            @update:model-value="factTime = $event"
          />
        </fieldset>
      </div>
    </div>
    <div v-if="planText" class="zs-sub">{{ planText }}</div>
    <div v-if="data?.readonlyReason" class="zs-sub">{{ data.readonlyReason }}</div>
    <div class="resp-dialog__board column no-wrap">
      <TripResponsiblesBoard
        v-if="data"
        v-model="draft"
        :data="data"
        :wagon="wagon"
        :readonly="!!data.readonlyReason"
      />
    </div>
    <div class="zs-sub">{{ t('Изменено вагонов: {n}', { n: changes.length }) }}</div>
  </FormDialog>
</template>

<script setup lang="ts">
import { date } from 'quasar'
import { computed, ref, shallowRef } from 'vue'

import type { TripCrew, TripResponsibles, TripRouteItem } from '@/api/trips'
import { fetchTripResponsibles, fetchTripRouteCrew, saveTripResponsibles } from '@/api/trips'
import { t } from '@/boot/i18n'
import { provideBusy } from '@/shared/busy'
import type { ChoiceItem } from '@/shared/components/choice/choice'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import FormDialog from '@/shared/components/dialog/FormDialog.vue'
import FieldLabel from '@/shared/components/form/FieldLabel.vue'
import DatePicker from '@/shared/components/period/DatePicker.vue'
import { TripStatus } from '@/shared/constants/systemDicts'
import { TripResponsibleLayer } from '@/shared/constants/TripResponsibleLayer'
import { dictManager } from '@/shared/dict/DictManager'
import type { ShownError } from '@/shared/errors'
import { formError, shownError } from '@/shared/errors'
import { formatDateTime, isoDateTime } from '@/shared/format'
import type { ResponsiblesDraft } from '@/shared/trips/tripResponsibles'
import { currentDraft, draftChanges, factTimeError } from '@/shared/trips/tripResponsibles'
import TripResponsiblesBoard from './TripResponsiblesBoard.vue'

/**
 * Диалог «Ответственные за вагоны» маршрута рейса (Ф-РЕЙ-08). Сверху — выбор маршрута рейса (tripRoutes — маршруты
 * рейса; неотменённых больше одного — выбор), ниже — переключатель «План» / «Факт» и время изменения; у плана между ними
 * — переключатель «На маршрут» / «После маршрута» (как в панели рейса): план на маршрут рейса действует с планового
 * отправления, план после маршрута — с планового прибытия, его время подставлено и не правится. Факт записывается
 * введённым временем (по умолчанию — сейчас): не в будущем и не раньше чем сутки назад — проверка при сохранении.
 * Доступность по статусу маршрута рейса: план на маршрут — до отправления, план после маршрута — до прибытия, факт — в
 * любом статусе. Ниже — ответственные (TripResponsiblesBoard), wagon — вагон (wagon.id), выбранный при открытии;
 * «Сохранить» записывает изменённые вагоны. after — открыть план после маршрута.
 * Нет права — ответственные только для просмотра, причина над ними. Открывается через openDialog, результат — true.
 */
const props = withDefaults(
  defineProps<{ tripRoute: number; tripRoutes?: TripRouteItem[]; after?: boolean; wagon?: number | null }>(),
  { tripRoutes: () => [], after: false, wagon: null },
)

const show = defineModel<boolean>('show', { default: false })
const emit = defineEmits<{ done: [saved: boolean] }>()
// ожидание диалога: спиннер в подвале (FormDialog) — на всю цепочку загрузок
const busy = provideBusy()

type Kind = 'plan' | 'fact'
type Moment = 'departure' | 'arrival' | 'date'

// выбранный маршрут рейса
const current = ref(props.tripRoute)
const routeItems = computed<ChoiceItem[]>(() =>
  [...props.tripRoutes]
    .filter((r) => r.tripStatusType !== TripStatus.CANCELLED)
    .sort((a, b) => a.seq - b.seq)
    .map((r) => ({ id: r.id, text: r.routeNumber })),
)
const crew = shallowRef<TripCrew | null>(null)
const data = shallowRef<TripResponsibles | null>(null)
const draft = ref<ResponsiblesDraft>({})
const kind = ref<Kind>('plan')
const moment = ref<Moment>('departure')
// значение DatePicker — время браузера без пояса, на сервер уходит с поясом
const factTime = ref<string | null>(date.formatDate(new Date(), 'YYYY-MM-DDTHH:mm'))
const running = ref(false)
const error = ref<ShownError | null>(null)

const status = computed(() => crew.value?.tripRoute.tripStatusType)
// план на маршрут рейса правится до отправления, план после него — до прибытия, факт — в любом статусе, кроме «отменён»
const canDeparture = computed(() => status.value === TripStatus.PLANNED)
const canArrival = computed(() => status.value === TripStatus.PLANNED || status.value === TripStatus.IN_PROGRESS)
const canFact = computed(() => status.value !== undefined && status.value !== TripStatus.CANCELLED)

const kinds = computed<ChoiceItem[]>(() => [
  { id: 'plan', text: 'План', disabled: !canDeparture.value && !canArrival.value },
  { id: 'fact', text: 'Факт', disabled: !canFact.value },
])
const moments = computed<ChoiceItem[]>(() => [
  { id: 'departure', text: 'На маршрут', disabled: !canDeparture.value },
  { id: 'arrival', text: 'После маршрута', disabled: !canArrival.value },
])

const LAYERS: Record<Moment, number> = {
  departure: TripResponsibleLayer.TRIP,
  arrival: TripResponsibleLayer.AFTER,
  date: TripResponsibleLayer.FACT,
}
const layer = computed(() => LAYERS[moment.value])
const changes = computed(() => (data.value ? draftChanges(data.value, draft.value) : []))

/** Время в поле: у плана — плановое отправление или прибытие, у факта — введённое. */
const shownTime = computed(() => {
  const trip = crew.value?.tripRoute
  if (kind.value === 'fact' || !trip) return factTime.value
  return date.formatDate(new Date(moment.value === 'arrival' ? trip.arrival : trip.plannedDt), 'YYYY-MM-DDTHH:mm')
})

/** Подпись плана: из кого выбирают ответственных; показан факт — пусто. */
const planText = computed(() => {
  if (kind.value !== 'plan' || !crew.value) return ''
  return moment.value === 'arrival'
    ? t('План после маршрута — с планового прибытия {at}, из бригады и сотрудников станции прибытия', {
        at: formatDateTime(crew.value.tripRoute.arrival),
      })
    : t('План на маршрут — с планового отправления {at}, из бригады рейса', {
        at: formatDateTime(crew.value.tripRoute.plannedDt),
      })
})

function setKind(k: Kind) {
  if (k === kind.value) return
  setMoment(k === 'fact' ? 'date' : canDeparture.value ? 'departure' : 'arrival')
}

/** Смена момента: план или факт — по моменту; другой слой — ответственные загружаются заново. */
function setMoment(m: Moment) {
  if (m === moment.value) return
  const before = layer.value
  moment.value = m
  kind.value = m === 'date' ? 'fact' : 'plan'
  if (layer.value !== before) void loadLayer()
}

async function loadLayer() {
  error.value = null
  data.value = null
  try {
    const d = await busy.run(fetchTripResponsibles(current.value, layer.value))
    data.value = d
    draft.value = currentDraft(d)
  } catch (e) {
    error.value = shownError(e)
  }
}

// маршрут рейса — до выбора момента: от статуса зависит, что доступно
async function loadRoute(after: boolean) {
  try {
    const [c] = await Promise.all([
      fetchTripRouteCrew(current.value),
      dictManager.prepareDicts('WagonType', 'CrewDuty'),
    ])
    crew.value = c
    if (after && canArrival.value) moment.value = 'arrival'
    else if (canDeparture.value) moment.value = 'departure'
    else moment.value = canFact.value ? 'date' : 'arrival'
    kind.value = moment.value === 'date' ? 'fact' : 'plan'
    await loadLayer()
  } catch (e) {
    error.value = shownError(e)
  }
}
void busy.run(loadRoute(props.after))

/** Другой маршрут рейса: его статус и ответственные загружаются заново, несохранённые правки теряются. */
function setRoute(id: number) {
  if (id === current.value) return
  current.value = id
  crew.value = null
  data.value = null
  void busy.run(loadRoute(moment.value === 'arrival'))
}

async function save() {
  const d = data.value
  if (!d) return
  if (d.readonlyReason) {
    error.value = formError(d.readonlyReason)
    return
  }
  if (changes.value.length === 0) {
    error.value = formError(t('Ответственные не изменены'))
    return
  }
  const timeError = d.plan ? '' : factTimeError(factTime.value)
  if (timeError) {
    error.value = formError(timeError)
    return
  }
  running.value = true
  error.value = null
  try {
    const at = d.plan || !factTime.value ? null : isoDateTime(new Date(factTime.value))
    await saveTripResponsibles(current.value, at, changes.value, layer.value)
    emit('done', true)
  } catch (e) {
    error.value = shownError(e)
  } finally {
    running.value = false
  }
}
</script>

<style scoped lang="scss">
// свои рамка и поля fieldset убраны
.resp-dialog__time {
  min-width: 0;
  border: 0;

  &:disabled {
    opacity: 0.6;
  }
}

// таблицы прокручиваются внутри своей высоты
// таблицы занимают всё свободное место тела диалога: ошибка и подписи над ними сжимают таблицы, а не диалог
.resp-dialog__board {
  flex: 1 1 0;
  min-height: 0;
}
</style>
