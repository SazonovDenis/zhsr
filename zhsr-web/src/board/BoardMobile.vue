<template>
  <div class="bm">
    <!-- табло: тёмная шапка с вокзалом и временем, переключатель «Отправление / Прибытие», строки -->
    <section v-if="!sel" class="bm__screen">
      <div class="bm__top">
        <div class="bm__row1">
          <CbList
            class="bm__select"
            single
            no-clear
            no-search
            :values="stationChoices"
            :model-value="code"
            :source="stationsLoad"
            placeholder="Выберите станцию"
            @update:model-value="(v) => emit('station', v)"
          />
          <div class="bm__right">
            <BoardLanguageMenu />
            <span class="bm__clock">{{ fmtTime(clock) }}</span>
          </div>
        </div>
        <nav class="bm__kind">
          <button
            v-for="item in kindChoices"
            :key="item.id"
            type="button"
            :class="{ 'bm__kind--on': item.id === kind }"
            @click="emit('kind', item.id)"
          >
            {{ t(item.text ?? '') }}
          </button>
        </nav>
      </div>
      <div class="bm__scroll">
        <ErrorBox v-if="stationsLoad.error" class="q-ma-md" :error="stationsLoad.error" :retry="stationsLoad.retry" />
        <ErrorBox v-if="boardError" class="q-ma-md" :error="boardError" :retry="() => emit('retry-board')" />
        <LoadSpinner v-if="loadingBoard && !board" />
        <GeoHint
          v-else-if="!code"
          class="bm__hint q-pa-lg"
          :reason="geoReason"
          :kind="geoKind"
          :locating="locating"
          @locate="emit('locate')"
        />
        <BoardRowsMobile
          v-else-if="board"
          :rows="board.rows"
          :kind="kind"
          :now="now"
          @pick="(row) => emit('pick', row)"
        />
      </div>
    </section>

    <!-- поезд: шапка с «назад» и названием, ответ и остановки, кнопка Telegram внизу -->
    <section v-else class="bm__screen">
      <div class="bm__top bm__top--trip">
        <q-btn round flat dense icon="arrow_back" class="bm__back" :title="t('Табло')" @click="emit('close')" />
        <div v-if="trip" class="bm__trn">
          <b>{{ trip.routeName }}</b>
          <small>{{ subtitle }}</small>
        </div>
      </div>
      <div class="bm__body">
        <ErrorBox v-if="tripError" class="q-ma-md" :error="tripError" :retry="() => emit('retry-trip')" />
        <LoadSpinner v-if="loadingTrip && !trip" />
        <TripCard
          v-else-if="trip"
          :trip="trip"
          :seq="sel.seq"
          :ride="ride"
          :now="now"
          :show-head="false"
          fixed
          @stop="(seq) => emit('stop', seq)"
        />
      </div>
      <!-- на телефоне недоступное не показывается: бот не настроен — кнопки нет; имя бота не загрузилось — ошибка -->
      <div v-if="botLoad.error" class="bm__foot">
        <ErrorBox :error="botLoad.error" :retry="() => botLoad.run()" />
      </div>
      <div v-else-if="telegramUrl" class="bm__foot"><TelegramButton :url="telegramUrl" /></div>
    </section>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'

import type { Board, BoardRow, BoardTrip } from '@/api/board'
import { t } from '@/boot/i18n'
import type { ChoiceItem } from '@/shared/components/choice/choice'
import CbList from '@/shared/components/choice/CbList.vue'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import LoadSpinner from '@/shared/components/LoadSpinner.vue'
import type { Load } from '@/shared/loadable'
import type { ShownError } from '@/shared/errors'
import { fmtDay, fmtTime } from './boardText'
import GeoHint from './GeoHint.vue'
import BoardLanguageMenu from './BoardLanguageMenu.vue'
import BoardRowsMobile from './BoardRowsMobile.vue'
import TelegramButton from './TelegramButton.vue'
import TripCard from './TripCard.vue'

/**
 * Электронное табло на телефоне (макет a-mobile.html): экран табло и экран поезда на весь экран. Данные и загрузку
 * ведёт страница (BoardPage), здесь только вид и события.
 */
const props = defineProps<{
  stationChoices: ChoiceItem[]
  stationsLoad: Load
  /** код станции табло; null — не определена */
  code: string | null
  kind: number
  kindChoices: ChoiceItem[]
  board: Board | null
  boardError: ShownError | null
  loadingBoard: boolean
  /** открытый поезд: рейс и остановка станции пассажира */
  sel: { trip: number; seq: number } | null
  trip: BoardTrip | null
  tripError: ShownError | null
  loadingTrip: boolean
  ride: boolean
  /** момент показа и часы, мс */
  now: number
  clock: number
  /** ссылка «Получать уведомления в Telegram» для открытого поезда; null — бот не настроен */
  telegramUrl: string | null
  /** загрузка имени бота: ошибка — на месте кнопки */
  botLoad: Load
  /** причина, по которой место не определилось */
  geoReason: string | null
  /** вид причины: GeoKind */
  geoKind: number | null
  locating: boolean
}>()

const emit = defineEmits<{
  station: [value: unknown]
  kind: [value: unknown]
  pick: [row: BoardRow]
  stop: [seq: number]
  close: []
  'retry-board': []
  'retry-trip': []
  locate: []
}>()

const subtitle = computed(() =>
  props.trip
    ? `№ ${props.trip.trainNumber} • ${t('отправление {day} в {time}', { day: fmtDay(props.trip.planned), time: fmtTime(props.trip.planned) })}`
    : '',
)
</script>

<style scoped lang="scss">
// размеры и цвета — как в макете a-mobile.html; шрифт страницы — 1rem, как в макете
.bm {
  position: relative;
  height: 100%;
  background: var(--board-page);
  color: var(--board-fg);
  font-size: 1rem;
}

.bm__screen {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
}

.bm__top {
  flex: none;
  padding: 1rem 1.1rem 0.7rem;
  border-bottom: 0.1rem solid var(--board-line);
  background: #fff;
}

// тёмный заголовок: станция и время
.bm__row1 {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 0.6rem;
  margin: -1rem -1.1rem 0;
  padding: 0.55rem 1.1rem;
  background: var(--board-fg);
  color: #fff;
}

.bm__select {
  min-width: 0;
  max-width: 16rem;
  color: #fff;
  font-size: 1.2rem;
  font-weight: 800;
  letter-spacing: -0.02em;

  // станция — белым текстом на тёмной шапке: без рамки, фона и фокусной рамки
  :deep(.cb-list__field) {
    min-height: 0;
    padding-right: 0;
    font-size: inherit;
    box-shadow: none;
  }

  :deep(.cb-list__text--placeholder),
  :deep(.cb-list__arrow) {
    color: #98a2b3;
  }
}

.bm :deep(:focus),
.bm :deep(:focus-visible) {
  outline: none;
}

.bm__right {
  display: flex;
  flex: none;
  align-items: center;
  gap: 0.6rem;
}

.bm__clock {
  display: flex;
  align-items: center;
  height: 2rem;
  line-height: 1;
  font-size: 1.2rem;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}

// «Отправление / Прибытие»: пилюля на всю ширину
.bm__kind {
  display: flex;
  margin-top: 0.7rem;
  padding: 0.2rem;
  border-radius: 0.7rem;
  background: var(--board-soft);

  button {
    flex: 1;
    padding: 0.45rem 0.9rem;
    border: 0;
    border-radius: 0.5rem;
    background: none;
    color: var(--board-muted);
    cursor: pointer;
    font: inherit;
    font-weight: 600;
    white-space: nowrap;
  }

  .bm__kind--on {
    background: #fff;
    box-shadow: 0 0.1rem 0.2rem rgba(16, 24, 40, 0.1);
    color: var(--board-fg);
  }
}

.bm__scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  background: #fff;
}

.bm__hint {
  color: var(--board-muted);
}

.bm__top--trip {
  display: flex;
  align-items: center;
  gap: 0.6rem;
  padding-bottom: 0.7rem;
}

.bm__back {
  flex: none;
  width: 2.2rem;
  height: 2.2rem;
  background: var(--board-soft);
}

.bm__trn {
  min-width: 0;

  b,
  small {
    display: block;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  b {
    font-size: 1rem;
  }

  small {
    color: var(--board-muted);
    font-size: 0.8rem;
  }
}

.bm__body {
  flex: 1;
  min-height: 0;
  overflow: hidden;
  background: #fff;
}

.bm__foot {
  flex: none;
  padding: 0.7rem 0.9rem 0.9rem;
  border-top: 0.1rem solid var(--board-line);
  background: #fff;
}
</style>
