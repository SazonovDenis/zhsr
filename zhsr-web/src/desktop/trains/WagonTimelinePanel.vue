<template>
  <div class="wt-panel column no-wrap">
    <!-- период: по умолчанию тот, что посчитал сервер; пользователь выбирает свой -->
    <div v-if="period" class="wt-panel__period q-mb-sm">
      <PeriodPicker
        v-model:start-date="startDate"
        v-model:end-date="endDate"
        label="Период:"
        :presets="presets"
        :periods="SHORT"
      />
    </div>
    <ErrorBox v-if="error" :error="error" :retry="load" />
    <LoadSpinner v-else-if="!data" />
    <WagonTimeline
      v-else
      :timeline="data"
      :reserve="reserve"
      :pick="wagonPick"
      :hide-wagon="hideWagon"
      :current-trip-route="currentTripRoute"
      :operation-at="operationAt"
      :arrival-at="arrivalAt"
      class="wt-panel__view"
      :class="{ 'wt-panel__view--busy': busy }"
    >
      <template #wagon="slot"><slot name="wagon" v-bind="slot" /></template>
    </WagonTimeline>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'

import type { TimelineQuery, WagonTimeline as Timeline } from '@/api/timeline'
import { fetchWagonTimeline } from '@/api/timeline'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import LoadSpinner from '@/shared/components/LoadSpinner.vue'
import type { PeriodPreset } from '@/shared/components/period/period'
import PeriodPicker from '@/shared/components/period/PeriodPicker.vue'
import { dictManager } from '@/shared/dict/DictManager'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import { dayStart } from '@/shared/format'
import type { TimelinePick } from './timelineLayout'
import WagonTimeline from './WagonTimeline.vue'

/**
 * Таймлайн вагонов с загрузкой (GET /wagon-timeline): выбранные вагоны, вагоны рейса или вагоны поезда сейчас. Запрос
 * изменился — загружается заново. С period над таймлайном выбор периода: пока не выбран, действует период сервера
 * («Ближайшие события», с датами), выбранный пользователем сбрасывается со сменой запроса. Ошибку загрузки панель показывает у себя.
 *
 * @prop query  что показать; период в нём не задаётся
 * @prop period  показывать выбор периода
 * @prop wagonPick отметка вагонов в колонке «Вагон»; не задана — отметок нет. Слот wagon (wagon — id вагона): свой контрол в колонке «Вагон»
 * @prop reserve операция, которой в данных ещё нет, но окно её готовит: тексты блока и подписи, под них резервируется место
 * @prop hideWagon без колонки вагона (номер, тип, модель)
 */
const props = defineProps<{
  query: TimelineQuery
  period?: boolean
  reserve?: { segment: string; caption: string; at?: string } | undefined
  wagonPick?: TimelinePick | undefined
  hideWagon?: boolean
  /** маршрут рейса окна: в расписании обведён рамкой цвета рейса */
  currentTripRoute?: number | null | undefined
  /** время операции окна, ISO: выноска «Время операции» в таймлайне */
  operationAt?: string | null | undefined
  /** прибытие маршрута рейса на станцию операции, ISO: выноска «Время рейса на станции» в таймлайне */
  arrivalAt?: string | null | undefined
}>()

const data = shallowRef<Timeline | null>(null)
const error = ref<ShownError | null>(null)
const busy = ref(false)
// период, выбранный пользователем: ISO-даты; null — по правилу сервера
const custom = ref<{ from: string; to: string } | null>(null)
// ответ на прежний запрос не должен заменить ответ на новый
let last = 0

const isoDay = (iso: string) => {
  const d = new Date(iso)
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}

// ближайшие события или выбранный рейс: период по правилу сервера, его даты (последний день включительно); обновляются, пока период не выбран.
// У выбранного рейса период сервера точен до секунды: в запросе своих границ нет, на контроле даты не показываются
const auto = ref<{ from: string; to: string } | null>(null)

// сколько дней от сегодняшнего: период сервера как готовый период панели
function dayOffset(isoDate: string): number {
  const now = new Date()
  const today = new Date(now.getFullYear(), now.getMonth(), now.getDate())
  const [y = 0, m = 1, d = 1] = isoDate.split('-').map(Number)
  return Math.round((new Date(y, m - 1, d).getTime() - today.getTime()) / 86_400_000)
}

/** Готовые периоды панели: «Ближайшие события» (не исчезает; период сервера) и интервалы от сегодняшней даты в обе стороны. */
const presets = computed<PeriodPreset[]>(() => [
  {
    value: 'nearest',
    // выбраны ближайшие события - подписаны датами периода, иначе названием
    label: props.query.tripRoute
      ? 'Выбранный маршрут'
      : !custom.value && auto.value
        ? `${dayText(auto.value.from)} – ${dayText(auto.value.to)}`
        : 'Ближайшие события',
    from: auto.value ? dayOffset(auto.value.from) : 0,
    to: auto.value ? dayOffset(auto.value.to) : 0,
  },
  { value: 'around3', label: '±3 дня', from: -3, to: 3 },
  { value: 'around7', label: '±7 дней', from: -7, to: 7 },
  { value: 'around30', label: '±30 дней', from: -30, to: 30 },
])
// в коротком ряду: «Ближайшие события» всегда на месте; остальные - в «...»
const SHORT = ['nearest', 'around3', 'around7']

// даты выбора периода: выбранные или ближайших событий
const startDate = computed<string | null>({
  get: () => custom.value?.from ?? auto.value?.from ?? null,
  set: (v) => pick(v, endDate.value),
})
const endDate = computed<string | null>({
  get: () => custom.value?.to ?? auto.value?.to ?? null,
  set: (v) => pick(startDate.value, v),
})

function pick(from: string | null, to: string | null) {
  if (!from || !to) return
  // даты ближайших событий - это период сервера: без своих границ в запросе
  custom.value = auto.value && from === auto.value.from && to === auto.value.to ? null : { from, to }
}

const dayText = (isoDate: string) => isoDate.slice(8, 10) + '.' + isoDate.slice(5, 7)

async function load() {
  const current = ++last
  busy.value = true
  error.value = null
  try {
    const period = custom.value
    const [res] = await Promise.all([
      fetchWagonTimeline({
        ...props.query,
        from: period ? dayStart(period.from) : null,
        to: period ? dayStart(period.to, 1) : null,
      }),
      dictManager.prepareDicts('Station', 'Depot', 'Yard', 'WagonType', 'WagonModel'),
    ])
    if (current === last) {
      data.value = res
      if (!period) auto.value = { from: isoDay(res.from), to: isoDay(res.to) }
    }
  } catch (e) {
    if (current !== last) return
    data.value = null
    error.value = shownError(e)
  } finally {
    if (current === last) busy.value = false
  }
}

// другой запрос — период по правилу сервера
watch(
  () => JSON.stringify(props.query),
  () => {
    auto.value = null
    if (custom.value) custom.value = null
    else void load()
  },
  { immediate: true },
)
watch(custom, () => void load())
</script>

<style scoped lang="scss">
.wt-panel {
  min-width: 0;
  min-height: 0;
}

// по высоте содержимого; не помещается в место панели - сжимается и прокручивается
.wt-panel__view {
  flex: 1 1 auto;
  min-height: 0;

  &--busy {
    opacity: 0.6;
  }
}
</style>
