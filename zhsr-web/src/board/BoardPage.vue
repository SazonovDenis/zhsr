<template>
  <div v-if="isMobile" class="board-page board-page--mobile">
    <BoardMobile
      :station-choices="stationChoices"
      :stations-load="stationsLoad"
      :code="code"
      :kind="kind"
      :kind-choices="kindChoices"
      :board="board"
      :board-error="boardError"
      :loading-board="loadingBoard"
      :sel="sel"
      :trip="trip"
      :trip-error="tripError"
      :loading-trip="loadingTrip"
      :ride="ride"
      :now="now"
      :clock="clock"
      :geo-reason="geoReason"
      :geo-kind="geoKind"
      :locating="locating"
      :telegram-url="telegramUrl"
      :bot-load="botLoad"
      @station="onStation"
      @kind="onKind"
      @pick="onPick"
      @stop="onStop"
      @close="onClose"
      @retry-board="loadBoard"
      @retry-trip="loadTrip"
      @locate="onLocate"
    />
  </div>
  <div v-else class="board-page">
    <header class="board-page__header q-px-lg q-py-sm">
      <div class="board-page__station">
        <CbList
          single
          no-clear
          :values="stationChoices"
          :model-value="code"
          :source="stationsLoad"
          placeholder="Выберите станцию"
          @update:model-value="onStation"
        />
      </div>
      <CbSegment single required :values="kindChoices" :model-value="kind" @update:model-value="onKind" />
      <!-- язык рядом с часами -->
      <div class="board-page__right">
        <LanguageSwitcher
          class="board-page__lang"
          icon-size="1.3rem"
          menu-anchor="bottom right"
          menu-self="top right"
        />
        <q-separator vertical inset class="q-mx-sm" />
        <div class="board-page__clock">
          <b>{{ fmtTime(clock) }}</b>
          <span>{{ fmtDate(clock) }}</span>
        </div>
      </div>
      <SoftRouteLink text="Войти" :to="{ name: 'login' }" />
    </header>

    <main class="board-page__main">
      <!-- табло; на узком экране переключается с картой -->
      <section class="board-page__board">
        <ErrorBox v-if="boardError" class="q-ma-md" :error="boardError" :retry="() => void loadBoard()" />
        <LoadSpinner v-if="loadingBoard && !board" />
        <GeoHint
          v-else-if="!code"
          class="q-pa-lg"
          :reason="geoReason"
          :kind="geoKind"
          :locating="locating"
          @locate="onLocate"
        />
        <BoardRows
          v-else-if="board"
          :rows="board.rows"
          :kind="kind"
          :selected="sel?.trip ?? null"
          :now="now"
          @pick="onPick"
        />
      </section>

      <!-- справа от списка: слева карта, справа карточка поезда; поезд не выбран — подсказка на месте карточки -->
      <aside class="board-page__aside" :class="{ 'board-page__aside--narrow': narrow }">
        <div v-if="!narrow" class="board-page__map">
          <BoardMap
            :trip="sel ? trip : null"
            :trains="mapTrains"
            :station="mapStation"
            :seq="sel?.seq ?? null"
            :now="now"
          />
        </div>
        <div class="board-page__side">
          <template v-if="!sel">
            <!-- широкий экран: подсказка на месте карточки -->
            <div v-if="!narrow" class="q-pa-lg">
              <h2 class="board-page__title">{{ t('Выберите поезд в табло') }}</h2>
              <p class="board-page__hint">
                {{ t('Покажем, когда он будет на станции с учётом опоздания, что изменилось и где он сейчас.') }}
              </p>
            </div>
            <!-- узкий экран: карты рядом нет — она под подсказкой -->
            <div v-if="narrow" class="board-page__map board-page__map--below">
              <BoardMap :trip="null" :trains="mapTrains" :station="mapStation" :seq="null" :now="now" />
            </div>
          </template>
          <template v-else>
            <div class="board-page__card q-px-md q-pt-sm">
              <ErrorBox v-if="tripError" class="q-mb-md" :error="tripError" :retry="loadTrip" />
              <LoadSpinner v-if="loadingTrip && !trip" />
              <TripCard
                v-else-if="trip"
                :trip="trip"
                :seq="sel.seq"
                :ride="ride"
                :now="now"
                :tabs="narrow"
                :tab="cardTab"
                @update:tab="cardTab = $event"
                @stop="onStop"
              >
                <!-- узкий экран: карта вместо станций рейса, по переключателю над ними -->
                <template #map>
                  <div class="board-page__tab-map">
                    <BoardMap :trip="trip" :trains="mapTrains" :station="mapStation" :seq="sel.seq" :now="now" />
                  </div>
                </template>
              </TripCard>
            </div>
            <!-- подписка на уведомления о рейсе в Telegram -->
            <div class="board-page__tg q-pa-md">
              <ErrorBox v-if="botLoad.error" :error="botLoad.error" :retry="() => botLoad.run()" />
              <TelegramButton v-else :url="telegramUrl" />
            </div>
          </template>
        </div>
      </aside>
    </main>
  </div>
</template>

<script setup lang="ts">
import { useQuasar } from 'quasar'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import type { Board, BoardRow, BoardStation, BoardTrain, BoardTrip } from '@/api/board'
import {
  BoardKind,
  fetchBoard,
  fetchBoardStations,
  fetchBoardTrains,
  fetchBoardTelegramBot,
  fetchBoardTrip,
  fetchBoardWagonTrip,
  fetchNearestStation,
} from '@/api/board'
import { ApiError } from '@/api/http'
import { tripBotUrl, wagonBotUrl } from '@/api/telegram'
import { t } from '@/boot/i18n'
import type { ChoiceItem } from '@/shared/components/choice/choice'
import CbList from '@/shared/components/choice/CbList.vue'
import SoftRouteLink from '@/shared/components/form/SoftRouteLink.vue'
import LanguageSwitcher from '@/shared/components/LanguageSwitcher.vue'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import LoadSpinner from '@/shared/components/LoadSpinner.vue'
import { isMobile } from '@/shared/device'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import { useLoad } from '@/shared/loadable'
import { fmtDate, fmtTime } from './boardText'
import BoardMap from './BoardMap.vue'
import BoardMobile from './BoardMobile.vue'
import { GeoKind } from './geo'
import GeoHint from './GeoHint.vue'
import TelegramButton from './TelegramButton.vue'
import BoardRows from './BoardRows.vue'
import TripCard from './TripCard.vue'

/**
 * Онлайн-табло поездов: страница /time-table, открыта без входа. Станция — из адреса /time-table?station=код, из рейса
 * вагона /time-table?vagon=номер либо по геолокации; не определилась — выбор станции в шапке.
 *
 * Десктоп: табло слева, справа — карточка выбранного поезда с картой или, пока поезд не выбран, карта поездов в пути.
 * Телефон: табло, а по нажатию на строку — карточка поезда на весь экран.
 *
 * Табло и открытая карточка обновляются раз в REFRESH_MS.
 */
const REFRESH_MS = 30_000

const route = useRoute()
const router = useRouter()

const stations = ref<BoardStation[]>([])
const stationsLoad = useLoad(async () => {
  stations.value = await fetchBoardStations()
})
const stationChoices = computed<ChoiceItem[]>(() => stations.value.map((s) => ({ id: s.code, text: s.name })))
// экран уже этого: карта не рядом со списком, а на вкладке «На карте»
const NARROW_WIDTH = 1540
const $q = useQuasar()
const narrow = computed(() => $q.screen.width < NARROW_WIDTH)
/** вкладка карточки рейса «Станции / На карте»: при смене рейса не меняется */
const cardTab = ref<'stops' | 'map'>('stops')

const kindChoices: ChoiceItem[] = [
  { id: BoardKind.DEPARTURE, text: 'Отправление' },
  { id: BoardKind.ARRIVAL, text: 'Прибытие' },
]

/** код станции табло; null — станция не определена */
const code = ref<string | null>(null)
const kind = ref<number>(BoardKind.DEPARTURE)
const board = ref<Board | null>(null)
const boardError = ref<ShownError | null>(null)
const loadingBoard = ref(false)

/** открытый поезд: рейс и остановка станции пассажира */
const sel = ref<{ trip: number; seq: number } | null>(null)
const trip = ref<BoardTrip | null>(null)
const tripError = ref<ShownError | null>(null)
const loadingTrip = ref(false)
/** поезд открыт по вагону: режим «Я в поезде» с самого начала */
const byWagon = ref(false)
/** номер вагона из адреса (?vagon=); пусто — табло открыто не по вагону */
const wagonNumber = ref('')
/** имя бота уведомлений; null — бот не настроен или имя ещё не загружено */
const bot = ref<string | null>(null)
/** загрузка имени бота: ошибка показывается на месте кнопки Telegram (ErrorBox с повтором) */
const botLoad = useLoad(async () => {
  bot.value = await fetchBoardTelegramBot()
})
/**
 * Ссылка «Получать уведомления в Telegram» для открытого поезда: открыт по вагону — подписка по вагону (вагон будет
 * в сообщении), иначе — на рейс. Бота нет — null.
 */
const telegramUrl = computed(() => {
  if (!bot.value || !sel.value) return null
  return byWagon.value && wagonNumber.value
    ? wagonBotUrl(bot.value, wagonNumber.value)
    : tripBotUrl(bot.value, sel.value.trip)
})
const trains = ref<BoardTrain[]>([])
/** поезда карты: со станцией — рейсы списка этого вида табло, без станции — все в пути */
const mapTrains = computed(() => board.value?.trains ?? trains.value)

const clock = ref(Date.now())
const now = ref(Date.now())
let clockTimer = 0
let refreshTimer = 0

// «Я в поезде»: открыт по вагону либо поезд уже ушёл со станции табло отправления
const ride = computed(() => {
  if (byWagon.value) return true
  const stop = trip.value?.stops.find((s) => s.seq === sel.value?.seq)
  return kind.value === BoardKind.DEPARTURE && !!stop?.passed
})

// станция на карте: пассажира, когда открыт поезд, иначе табло
const mapStation = computed(() => {
  if (sel.value && trip.value) return trip.value.stops.find((s) => s.seq === sel.value!.seq)?.station ?? null
  return board.value?.station ?? null
})

/** Загрузить табло; возвращает ошибку загрузки, если она была. */
async function loadBoard(): Promise<unknown> {
  if (!code.value) return null
  loadingBoard.value = true
  try {
    board.value = await fetchBoard(code.value, kind.value)
    boardError.value = null
    return null
  } catch (e) {
    boardError.value = shownError(e)
    return e
  } finally {
    loadingBoard.value = false
  }
}

async function loadTrip() {
  if (!sel.value) return
  loadingTrip.value = true
  try {
    trip.value = await fetchBoardTrip(sel.value.trip)
    tripError.value = null
  } catch (e) {
    tripError.value = shownError(e)
  } finally {
    loadingTrip.value = false
  }
}

async function loadTrains() {
  try {
    trains.value = await fetchBoardTrains()
  } catch (e) {
    boardError.value = shownError(e)
  }
}

async function refresh() {
  now.value = Date.now()
  await Promise.all([loadBoard(), sel.value ? loadTrip() : loadTrains()])
}

function onStation(value: unknown) {
  if (typeof value !== 'string' || value === code.value) return
  code.value = value
  closeTrip()
  board.value = null
  void loadBoard()
}

function onKind(value: unknown) {
  if (typeof value !== 'number' || value === kind.value) return
  kind.value = value
  closeTrip()
  board.value = null
  void loadBoard()
}

function onPick(row: BoardRow) {
  if (sel.value?.trip === row.trip) {
    onClose()
    return
  }
  byWagon.value = false
  sel.value = { trip: row.trip, seq: row.seq }
  trip.value = null
  void loadTrip()
}

function onStop(seq: number) {
  if (sel.value) sel.value = { trip: sel.value.trip, seq }
}

function closeTrip() {
  sel.value = null
  trip.value = null
  tripError.value = null
  byWagon.value = false
  void loadTrains()
}

const onClose = closeTrip

/** причина, по которой место не определилось; null — определилось или ещё не просили */
const geoReason = ref<string | null>(null)
/** вид причины: GeoKind */
const geoKind = ref<number | null>(null)
const locating = ref(false)

/** Станция по геолокации. Не вышло — причина в geoReason, станцию пассажир выбирает сам или нажимает «Определить место». */
async function locate() {
  geoReason.value = null
  geoKind.value = null
  if (!window.isSecureContext) {
    fail(GeoKind.INSECURE, t('Геолокация работает только на защищённом адресе (https).'))
    return
  }
  if (!navigator.geolocation) {
    fail(GeoKind.UNSUPPORTED, t('Браузер не поддерживает геолокацию.'))
    return
  }
  locating.value = true
  try {
    const result = await new Promise<GeolocationPosition | GeolocationPositionError>((resolve) =>
      navigator.geolocation.getCurrentPosition(resolve, resolve, { timeout: 15_000 }),
    )
    if ('coords' in result) {
      code.value = (await fetchNearestStation(result.coords.longitude, result.coords.latitude)).code
    } else {
      if (result.code === result.PERMISSION_DENIED) {
        fail(GeoKind.DENIED, t('Определение места запрещено: разрешите его для этого сайта в настройках браузера.'))
      } else if (result.code === result.TIMEOUT) {
        fail(GeoKind.TIMEOUT, t('Место не определилось за отведённое время.'))
      } else {
        fail(GeoKind.UNAVAILABLE, t('Место не определилось: нет сигнала.'))
      }
    }
  } catch (e) {
    boardError.value = shownError(e)
  } finally {
    locating.value = false
  }
}

function fail(kind: number, reason: string) {
  geoKind.value = kind
  geoReason.value = reason
}

/** Нажатие «Определить место»: запрос по действию пользователя; станция определилась — табло загружается. */
async function onLocate() {
  await locate()
  if (code.value) await loadBoard()
}

onMounted(async () => {
  clockTimer = window.setInterval(() => (clock.value = Date.now()), 1000)
  void stationsLoad.run()
  void loadTrains()
  const stationParam = typeof route.query.station === 'string' ? route.query.station : ''
  void botLoad.run()
  const wagon = typeof route.query.vagon === 'string' ? route.query.vagon : ''
  wagonNumber.value = wagon
  // вагон по адресу найден — станция известна, место не нужно; вагона нет в рейсе — как адрес без параметров
  let wagonMissing = false
  if (wagon) {
    // рейс вагона: табло — станция назначения, поезд открыт в режиме «Я в поезде»; вагона нет в рейсе (404) — как без адреса
    try {
      const own = await fetchBoardTrip(await fetchBoardWagonTrip(wagon))
      const last = own.stops[own.stops.length - 1]!
      trip.value = own
      code.value = last.station.code
      kind.value = BoardKind.ARRIVAL
      byWagon.value = true
      sel.value = { trip: own.id, seq: last.seq }
    } catch (e) {
      if (e instanceof ApiError && e.status === 404) {
        wagonMissing = true
        void router.replace({ name: 'time-table' })
      } else tripError.value = shownError(e)
    }
  } else if (stationParam) {
    code.value = stationParam
  }
  if (!code.value && (!wagon || wagonMissing)) await locate()
  const failed = await loadBoard()
  // станции из адреса нет: адрес без параметров, место определяем по геолокации
  if (stationParam && failed instanceof ApiError && failed.status === 404) {
    void router.replace({ name: 'time-table' })
    boardError.value = null
    code.value = null
    await locate()
    await loadBoard()
  }
  refreshTimer = window.setInterval(() => void refresh(), REFRESH_MS)
})

onBeforeUnmount(() => {
  window.clearInterval(clockTimer)
  window.clearInterval(refreshTimer)
})
</script>

<style scoped lang="scss">
.board-page {
  // палитра макета табло
  --board-fg: #101828;
  --board-fg2: #344054;
  --board-muted: #667085;
  --board-line: #e4e7ec;
  --board-soft: #f2f4f7;
  --board-page: #f5f6f8;
  --board-blue: #1f4fd1;
  --board-blue-soft: #e8eefc;
  --board-green: #067647;
  --board-amber: #b54708;
  --board-red: #c01048;
  --board-red-soft: #fde4ec;
  --board-late: var(--board-amber);
  // остановки на шкале и на карте: кольцо будущей станции и шарик выбранной (чуть светлее прежнего чёрного)
  // серая линия маршрута: на карте и в шкале остановок
  --board-route: #8f99aa;
  --board-stop: #7d8798;
  --board-mine: #2a3245;

  display: grid;
  grid-template-rows: auto minmax(0, 1fr);
  height: 100vh;
  overflow: hidden;
  background: $zs-bg-panel;
}

.board-page__header {
  display: flex;
  align-items: center;
  gap: 1.6rem;
  border-bottom: 0.1rem solid $zs-border;
  background: #fff;
}

.board-page__station {
  min-width: 14rem;
  font-size: 1.4rem;
}

.board-page__right {
  display: flex;
  align-items: center;
  gap: 0.2rem;
  margin-left: auto;
}

.board-page__lang :deep(.language-switcher__short) {
  font-size: 1rem;
}

.board-page__clock {
  display: flex;
  align-items: baseline;
  gap: 0.8rem;
  white-space: nowrap;

  // время и дата — одним шрифтом, дата чуть меньше
  b {
    font-size: 1.6rem;
    line-height: 1;
  }

  span {
    font-size: 1.2rem;
    font-weight: 700;
  }
}

.board-page__main {
  display: grid;
  // список сжат: основное место занимают карта и карточка
  grid-template-columns: minmax(30rem, 37rem) minmax(0, 1fr);
  min-height: 0;
}

.board-page__board {
  display: flex;
  flex-direction: column;
  min-height: 0;
  overflow-y: auto;
}

.board-page__aside {
  display: grid;
  // слева карта, справа карточка рейса
  grid-template-columns: minmax(0, 1fr) 28rem;
  min-height: 0;
  border-left: 0.1rem solid $zs-border;
  background: $zs-bg-header;
}

// узкий экран: карты рядом нет, карточка рейса занимает всю панель
.board-page__aside--narrow {
  grid-template-columns: minmax(0, 1fr);
}

.board-page__map {
  position: relative;
  min-height: 0;
  margin: 0.8rem;
}

.board-page__title {
  margin: 0 0 0.3rem;
  font-size: 1.2rem;
}

.board-page__hint {
  margin: 0;
  color: $zs-text-muted;
}

.board-page__map--below {
  flex: 1;
  min-height: 15rem;
}

// карта на вкладке карточки рейса
.board-page__tab-map {
  height: 24rem;
  margin: 0.2rem 0 0;
}

.board-page__side {
  display: flex;
  flex-direction: column;
  min-height: 0;
  overflow-y: auto;
  border-left: 0.1rem solid $zs-border;
}

.board-page__tg {
  // прижата к низу панели, если карточка короткая
  margin-top: auto;
  position: sticky;
  bottom: 0;
  border-top: 0.1rem solid $zs-border;
  background: $zs-bg-header;

  // кнопка по размеру надписи и справа, а не на всю ширину
  display: flex;
  justify-content: flex-end;

  :deep(.telegram-button) {
    width: auto;
    padding: 0 1.4rem;
  }
}

// телефон: страница на весь экран, вид — в BoardMobile
.board-page--mobile {
  display: block;
  height: 100dvh;
}
</style>
