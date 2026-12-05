<template>
  <div class="trip-card" :class="{ 'trip-card--fixed': fixed }">
    <div v-if="showHead" class="trip-card__head q-pb-sm">
      <b>{{ trip.routeName }}</b>
      <div class="trip-card__sub">{{ subtitle }}</div>
    </div>

    <!-- рейс отменён -->
    <div v-if="trip.cancelled" class="trip-card__block trip-card__block--cancel">
      <div class="trip-card__title">{{ t('Рейс отменён') }}</div>
      <div>
        {{
          t('Отправление было назначено на {time}, {day}', { time: fmtTime(trip.planned), day: fmtDay(trip.planned) })
        }}
      </div>
    </div>

    <template v-else-if="mine">
      <!-- «Отправление» / «Прибытие» / «Приедем в»: время, под ним состояние, станция, справа через сколько -->
      <div class="trip-card__block">
        <div class="trip-card__title">{{ heroTitle }}</div>
        <div class="trip-card__line">
          <div class="trip-card__time">
            <b v-if="heroLate" class="trip-card__plan">{{ fmtTime(heroPlan!) }}</b>
            <b :class="{ 'trip-card__late': heroLate }">{{ fmtTime(heroTime) }}</b>
            <span v-if="heroDay" class="trip-card__day">{{ heroDay }}</span>
          </div>
          <div class="trip-card__station">
            <CbList
              class="trip-card__select"
              single
              no-clear
              no-search
              :values="stopChoices"
              :model-value="mine.seq"
              @update:model-value="onPick"
            />
          </div>
          <div class="trip-card__left" :class="{ 'trip-card__left--late': heroLate }">{{ heroLeft }}</div>
          <!-- состояние — отдельной строкой на всю ширину: длинное «позже на …» не растягивает колонку времени -->
          <span class="trip-card__word trip-card__word--row" :class="heroLate ? 'trip-card__late' : 'trip-card__ok'">
            {{ heroLate ? fmtDelay(heroDelay) : t('Вовремя') }}
          </span>
        </div>
      </div>

      <!-- «Ближайшая остановка»: пока поезд в пути -->
      <div v-if="showNext && next && next.seq !== seq" class="trip-card__block">
        <div class="trip-card__title">{{ t('Ближайшая остановка') }}</div>
        <div class="trip-card__line">
          <div class="trip-card__time">
            <b v-if="nextLate" class="trip-card__plan">{{ fmtTime(next.arrival!) }}</b>
            <b :class="{ 'trip-card__late': nextLate }">{{ fmtTime(next.forecastArrival!) }}</b>
          </div>
          <div class="trip-card__station trip-card__station--name">{{ next.station.name }}</div>
          <div class="trip-card__left" :class="{ 'trip-card__left--late': nextLate }">
            {{ wrapped(t('через {time}', { time: fmtDuration(new Date(next.forecastArrival!).getTime() - now) })) }}
          </div>
          <span class="trip-card__word trip-card__word--row" :class="nextLate ? 'trip-card__late' : 'trip-card__ok'">
            {{ nextLate ? fmtDelay(nextDelay) : t('Вовремя') }}
          </span>
        </div>
      </div>
    </template>

    <!-- остановки шкалой: пройденные закрашены, своя станция отмечена; нажатие выбирает станцию -->
    <slot v-if="tabs && tab === 'map'" name="map" />
    <div v-else class="trip-card__stops" :class="{ 'trip-card__stops--late': isLate(trip.delayMin) }">
      <template v-for="stop in trip.stops" :key="stop.seq">
        <!-- поезд между пройденной и ближайшей остановкой -->
        <div
          v-if="hereBefore === stop.seq"
          class="trip-stop trip-stop--here"
          :class="`trip-stop--${trainTone(stopTrainStatus(trip, seq, now))}`"
        >
          <div />
          <div class="trip-stop__rail">
            <i><q-icon name="train" size="1rem" /></i>
          </div>
          <div class="trip-stop__name">
            <b>{{ t('Поезд здесь') }}</b>
          </div>
          <div class="trip-stop__km">{{ t('{km} км', { km: Math.round(trip.positionKm!) }) }}</div>
        </div>
        <div
          class="trip-stop"
          :class="{ 'trip-stop--passed': stop.passed, 'trip-stop--mine': stop.seq === seq }"
          @click="onStop(stop.seq)"
        >
          <div class="trip-stop__time" :class="{ 'trip-stop__time--late': stopLate(stop) }">
            <s v-if="stopLate(stop)">{{ fmtTime(stopPlan(stop)!) }}</s>
            <b>{{ fmtTime(stopForecast(stop)!) }}</b>
          </div>
          <div class="trip-stop__rail"><i /></div>
          <div class="trip-stop__name">
            <b
              >{{ stop.station.name }}<span v-if="stop.seq === seq" class="trip-stop__me">{{ t('моя') }}</span></b
            >
            <small>{{ stopInfo(stop) }}</small>
          </div>
          <div class="trip-stop__km">{{ t('{km} км', { km: stop.km }) }}</div>
        </div>
      </template>
    </div>

    <!-- переключатель вида внизу карточки, мягкой ссылкой: показывает, куда можно перейти -->
    <div v-if="tabs" class="trip-card__switch q-px-md q-py-sm">
      <SoftLink v-if="tab === 'stops'" text="На карте" @click="emit('update:tab', 'map')" />
      <SoftLink v-else text="Станции списком" @click="emit('update:tab', 'stops')" />
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'

import type { BoardStop, BoardTrip } from '@/api/board'
import { t } from '@/boot/i18n'
import type { ChoiceItem } from '@/shared/components/choice/choice'
import CbList from '@/shared/components/choice/CbList.vue'
import SoftLink from '@/shared/components/form/SoftLink.vue'
import { dayKey, fmtDay, fmtDelay, fmtDuration, fmtTime, isLate, stopTrainStatus, trainTone } from './boardText'

/**
 * Карточка поезда для станции seq: ответ «когда» (для отправления, прибытия или, в режиме «Я в поезде», «Приедем
 * в …»), ближайшая остановка в пути и остановки рейса. Станцию можно сменить: из списка в ответе или нажатием на
 * остановку — событие stop.
 *
 * В режиме «Я в поезде» (ride) станция — та, куда едет пассажир. Режим включает владелец: поезд уже ушёл со станции
 * табло отправления или пассажир открыл рейс по вагону.
 */
const props = withDefaults(
  defineProps<{
    trip: BoardTrip
    /** станция карточки: номер остановки в маршруте */
    seq: number
    /** режим «Я в поезде» */
    ride: boolean
    /** момент показа, мс */
    now: number
    /** название маршрута и отправление над ответом; false — их показывает владелец */
    showHead?: boolean
    /** ответ и ближайшая остановка стоят на месте, прокручиваются только остановки: владелец задаёт высоту */
    fixed?: boolean
    /** переключатель «Станции / На карте» над станциями; карта — в слоте map */
    tabs?: boolean
    /** выбранная вкладка: хранит владелец, чтобы она не сбрасывалась при смене рейса */
    tab?: 'stops' | 'map'
  }>(),
  { showHead: true, fixed: false, tabs: false, tab: 'stops' },
)

const emit = defineEmits<{ stop: [seq: number]; 'update:tab': [tab: 'stops' | 'map'] }>()
const subtitle = computed(
  () =>
    `№ ${props.trip.trainNumber} • ${t('отправление {day} в {time}', { day: fmtDay(props.trip.planned), time: fmtTime(props.trip.planned) })}`,
)
// день ответа, если он не сегодня
const heroDay = computed(() => (dayKey(heroTime.value) !== dayKey(props.now) ? fmtDay(heroTime.value) : ''))

const mine = computed(() => props.trip.stops.find((s) => s.seq === props.seq) ?? null)
const first = computed(() => props.trip.stops[0])
const last = computed(() => props.trip.stops[props.trip.stops.length - 1])

// отправление — только на станции отправления; на остальных станциях поезд ждут как прибывающий
const departure = computed(() => !props.ride && mine.value === first.value)

const heroTitle = computed(() => {
  const m = mine.value!
  if (props.ride)
    return m.passed
      ? t('Приехали в {station}', { station: m.station.name })
      : t('Приедем в {station}', { station: m.station.name })
  if (departure.value) return m.passed ? t('Отправился') : t('Отправление')
  return m.passed ? t('Прибыл') : t('Прибытие')
})

const heroPlan = computed(() => (departure.value ? mine.value!.departure : mine.value!.arrival))
const heroForecast = computed(() => (departure.value ? mine.value!.forecastDeparture : mine.value!.forecastArrival))
// у начальной станции прибытия нет: ответ — отправление
const heroTime = computed(() => heroForecast.value ?? mine.value!.forecastDeparture ?? props.trip.planned)
const heroDelay = computed(() =>
  heroForecast.value && heroPlan.value
    ? Math.round((new Date(heroForecast.value).getTime() - new Date(heroPlan.value).getTime()) / 60_000)
    : 0,
)
const heroLate = computed(() => isLate(heroDelay.value))
const heroLeft = computed(() => {
  const ms = new Date(heroTime.value).getTime() - props.now
  return ms < 0 ? t('{time} назад', { time: fmtDuration(-ms) }) : wrapped(t('через {time}', { time: fmtDuration(ms) }))
})

// ближайшая остановка в пути: первая не пройденная; если это станция пассажира, блок не показывается
const next = computed(() => props.trip.stops.find((s) => !s.passed && s.forecastArrival) ?? null)

const stopChoices = computed<ChoiceItem[]>(() =>
  props.trip.stops.map((s) => ({
    id: s.seq,
    text: s.station.name,
  })),
)

const nextDelay = computed(() => {
  const s = next.value
  if (!s?.arrival || !s.forecastArrival) return 0
  return Math.round((new Date(s.forecastArrival).getTime() - new Date(s.arrival).getTime()) / 60_000)
})
const nextLate = computed(() => isLate(nextDelay.value))

// «Ближайшая остановка» видна, пока поезд в пути: отправился и ещё не прибыл на конечную
const showNext = computed(() => !!props.trip.departed && !last.value?.passed)

// остановка, перед которой стоит поезд: первая не пройденная, когда часть остановок пройдена и положение известно
const hereBefore = computed(() => {
  const stops = props.trip.stops
  if (props.trip.positionKm == null || !stops.some((s) => s.passed)) return null
  return stops.find((s) => !s.passed)?.seq ?? null
})

/** «через 13 ч 50 мин» в две строки: правая колонка узкая, станции остаётся место. */
function wrapped(text: string): string {
  return text.replace(/^(\D+?) (?=\d)/, '$1\n')
}

function onStop(seq: number) {
  emit('stop', seq)
}

function onPick(value: unknown) {
  if (typeof value === 'number') emit('stop', value)
}

// время остановки в списке: у начальной — отправление, у остальных — прибытие
const stopPlan = (s: BoardStop) => (s === first.value ? s.departure : s.arrival)
const stopForecast = (s: BoardStop) => (s === first.value ? s.forecastDeparture : s.forecastArrival)
function stopLate(s: BoardStop): boolean {
  const plan = stopPlan(s)
  const forecast = stopForecast(s)
  if (!plan || !forecast) return false
  return isLate(Math.round((new Date(forecast).getTime() - new Date(plan).getTime()) / 60_000))
}
function stopInfo(s: BoardStop): string {
  if (s === first.value) return t('отправление')
  if (s === last.value) return t('прибытие')
  const stay = Math.round((new Date(s.departure!).getTime() - new Date(s.arrival!).getTime()) / 60_000)
  return t('стоянка {n} мин', { n: stay })
}
</script>

<style scoped lang="scss">
.trip-card {
  font-size: 1rem;
}

.trip-card__select {
  max-width: 100%;
  font-size: 1.2rem;
  font-weight: 800;
  line-height: 1.15;

  // без рамки и фокусной рамки: станция выбирается, как текст
  :deep(.cb-list__field) {
    min-height: 0;
    padding-right: 0;
    font-size: inherit;
    box-shadow: none;
  }

  :deep(.cb-list__text) {
    overflow: visible;
    white-space: normal;
  }
}

.trip-card :deep(:focus),
.trip-card :deep(:focus-visible) {
  outline: none;
}

.trip-card--fixed {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;

  .trip-card__block {
    flex: none;
  }

  .trip-card__stops {
    flex: 1;
    min-height: 0;
    overflow-y: auto;
    scrollbar-width: none;

    &::-webkit-scrollbar {
      display: none;
    }
  }
}

.trip-card__head b {
  display: block;
  overflow: hidden;
  font-size: 1.2rem;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.trip-card__sub {
  color: var(--board-muted);
}

.trip-card__block {
  padding: 0.9rem 1.1rem 1rem;
  border-bottom: 0.1rem solid var(--board-line);
  background: #fff;

  &--cancel {
    background: var(--board-red-soft);
    color: var(--board-red);
  }
}

.trip-card__title {
  margin-bottom: 0.4rem;
  font-size: 1rem;
  font-weight: 800;
}

.trip-card__line {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr) auto;
  column-gap: 0.8rem;
  align-items: baseline;
}

.trip-card__time b {
  display: block;
  font-size: 1.6rem;
  font-weight: 800;
  line-height: 1.1;
}

.trip-card__plan {
  color: var(--board-muted);
  text-decoration: line-through;
}

.trip-card__day {
  display: block;
  margin-top: 0.1rem;
  font-size: 0.95rem;
}

.trip-card__word--row {
  // под временем и станцией; правая колонка («через …») от неё не зависит
  grid-column: 1 / 3;
}

.trip-stop--here {
  min-height: 2.7rem;
  cursor: default;

  .trip-stop__name {
    padding-top: 0.45rem;
    color: var(--board-blue);
    font-size: 0.85rem;
  }

  // поезд: так же, как на карте (BoardMap): белый кружок, цветной ободок и значок, вокруг — полупрозрачный круг
  .trip-stop__rail > i {
    z-index: 1;
    display: grid;
    flex: none;
    place-items: center;
    box-sizing: border-box;
    width: 1.8rem;
    height: 1.8rem;
    margin-top: 0.15rem;
    border: 0.2rem solid var(--board-blue);
    background: #fff;
    box-shadow: 0 0 0 0.3rem var(--board-blue-soft);
    color: var(--board-blue);
  }

  &.trip-stop--ok {
    .trip-stop__name {
      color: var(--board-green);
    }

    .trip-stop__rail > i {
      border-color: var(--board-green);
      box-shadow: 0 0 0 0.3rem color-mix(in srgb, var(--board-green) 22%, transparent);
      color: var(--board-green);
    }
  }

  &.trip-stop--late {
    .trip-stop__name {
      color: var(--board-late);
    }

    .trip-stop__rail > i {
      border-color: var(--board-late);
      box-shadow: 0 0 0 0.3rem color-mix(in srgb, var(--board-late) 22%, transparent);
      color: var(--board-late);
    }
  }
}

.trip-card__word.trip-card__ok {
  color: var(--board-fg);
}

.trip-card__word {
  display: block;
  margin-top: 0.1rem;
  font-size: 0.95rem;
}

.trip-card__ok {
  color: var(--board-green);
}

.trip-card__late,
.trip-card__left--late,
.trip-stop__time--late b {
  color: var(--board-amber);
}

.trip-card__station {
  min-width: 0;
  font-size: 1.2rem;
  font-weight: 800;

  &--name {
    line-height: 1.15;
  }
}

.trip-card__left {
  // правая колонка стоит рядом с временем и состоянием: её две строки не раздвигают время и «Вовремя»
  grid-column: 3;
  grid-row: 1 / span 2;
  align-self: start;
  white-space: pre-line;
  color: var(--board-green);
  font-size: 0.95rem;
  text-align: right;
}

.trip-card__switch {
  display: flex;
  justify-content: flex-end;
}

.trip-card__stops {
  padding: 0.6rem 1.1rem;
  background: #fff;
}

// шкала остановок: время, точка на линии, название и километр
.trip-stop {
  display: grid;
  line-height: 1.25;
  grid-template-columns: 3.1rem 1.2rem minmax(0, 1fr) auto;
  gap: 0.5rem;
  min-height: 3rem;
  border-radius: 0.5rem;
  cursor: pointer;

  &--passed {
    color: var(--board-muted);
  }
}

.trip-stop__time {
  font-size: 0.9rem;
  font-weight: 700;
  text-align: right;

  b,
  s {
    display: block;
  }

  s {
    color: var(--board-muted);
  }
}

.trip-stop__rail {
  position: relative;
  display: flex;
  justify-content: center;

  &::before {
    content: '';
    position: absolute;
    top: 0;
    bottom: 0;
    width: 0.25rem;
    background: var(--board-route);
  }

  > i {
    position: relative;
    width: 0.85rem;
    height: 0.85rem;
    margin-top: 0.15rem;
    border: 0.2rem solid var(--board-stop);
    border-radius: 50%;
    background: #fff;
  }
}

.trip-stop:first-child .trip-stop__rail::before {
  top: 0.45rem;
}

.trip-stop:last-child .trip-stop__rail::before {
  bottom: auto;
  height: 0.45rem;
}

.trip-stop--passed .trip-stop__rail {
  // пройденная часть: цвет линии как на карте — светло-синий, у опаздывающего рейса светло-оранжевый
  &::before {
    width: 0.4rem;
    background: color-mix(in srgb, var(--board-blue) 45%, #fff);
  }

  > i {
    border-color: var(--board-blue);
    background: var(--board-blue);
  }
}

.trip-stop--here .trip-stop__rail {
  // линия через кружок поезда: до центра — пройденная часть (цвет и толщина как у пройденных станций), ниже — серая
  &::before {
    bottom: auto;
    width: 0.4rem;
    height: 1.05rem;
    background: color-mix(in srgb, var(--board-blue) 45%, #fff);
  }

  &::after {
    content: '';
    position: absolute;
    top: 1.05rem;
    bottom: 0;
    width: 0.25rem;
    background: var(--board-route);
  }
}

.trip-card__stops--late .trip-stop--here .trip-stop__rail::before {
  background: color-mix(in srgb, var(--board-late) 45%, #fff);
}

.trip-card__stops--late .trip-stop--passed .trip-stop__rail {
  &::before {
    background: color-mix(in srgb, var(--board-late) 45%, #fff);
  }

  > i {
    border-color: var(--board-late);
    background: var(--board-late);
  }
}

.trip-stop--mine .trip-stop__rail > i {
  width: 1.05rem;
  height: 1.05rem;
  margin-top: 0.05rem;
  border-color: var(--board-mine);
  background: var(--board-mine);
}

.trip-stop__name {
  b {
    display: block;
    font-weight: 600;
  }

  small {
    display: block;
    color: var(--board-muted);
    font-size: 0.75rem;
  }
}

.trip-stop__me {
  margin-left: 0.4rem;
  padding: 0 0.4rem;
  border-radius: 0.3rem;
  background: var(--board-fg);
  color: #fff;
  font-size: 0.7rem;
}

.trip-stop__km {
  padding-top: 0.15rem;
  color: var(--board-muted);
  font-size: 0.75rem;
}
</style>
