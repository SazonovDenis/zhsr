<template>
  <DesktopFrame v-model:floating="floating" :back="back" :right-open="viewMode !== 'schedule'">
    <template #header>
      <h1 class="desktop-frame__title">
        {{ card ? t('Состав рейса – {number}', { number: card.trip.routeNumbers }) : t('Состав рейса') }}
      </h1>
      <div v-if="card" class="desktop-frame__actions">
        <q-btn
          unelevated
          outline
          no-caps
          color="primary"
          class="zs-soft-border"
          :disable="!!detachReason || actions.running.value"
          :title="detachReason || undefined"
          :label="t('Порядок и нумерация вагонов')"
          @click="actions.seq"
        />
        <q-btn
          unelevated
          no-caps
          color="primary"
          :disable="!!detachReason || actions.running.value"
          :title="detachReason || undefined"
          :label="t('Отцепить вагоны')"
          @click="actions.detach()"
        />
        <q-btn
          unelevated
          no-caps
          color="primary"
          :disable="!!attachReason || actions.running.value"
          :title="attachReason || undefined"
          :label="t('Прицепить вагоны')"
          @click="actions.attach"
        />
      </div>
    </template>

    <ErrorBox v-if="error" :error="error" :retry="card ? null : load" class="q-mb-md" />
    <LoadSpinner v-if="busy.active.value && !card" />

    <div v-if="card" class="train-form" :class="{ 'q-pb-md': viewMode !== 'schedule' }">
      <TrainJournalList
        :card="card"
        :selected="selected"
        :disable="actions.running.value"
        :selected-mark="selectedMark?.key ?? null"
        :trip-route="tripRouteId"
        :now-selected="nowSelected"
        @select="onSelect"
        @select-mark="onSelectMark"
        @select-now="onSelectNow"
        @pick-route="pickRoute"
        @mark="actions.mark"
        @cancel="actions.cancel"
        @undo="actions.undo"
        @edit="actions.edit"
      />
      <div class="train-form__moment">
        <!-- маршрут рейса: состав на его отправление; журнал — все маршруты рейса -->
        <div class="row items-center no-wrap q-gutter-x-md">
          <FieldLabel>{{ t('Маршрут рейса') }}</FieldLabel>
          <CbList
            :model-value="tripRouteId"
            single
            required
            :values="routeChoices"
            @update:model-value="pickRoute($event as number)"
          />
          <span class="train-form__mode">
            <CbSegment v-model="viewMode" single required :values="viewModes" />
          </span>
        </div>
        <!-- отменённый маршрут рейса: кто и когда отменил; состав ниже — каким он был до отмены -->
        <InfoPanel v-if="cancelledText" kind="warning" class="q-mt-sm">{{ cancelledText }}</InfoPanel>
        <!-- расписание: таймлайн всех вагонов рейса -->
        <WagonTimelinePanel
          v-if="viewMode === 'schedule'"
          :query="{ wagons: tripWagons, tripRoute: tripRouteId }"
          period
          class="train-form__view"
        />
        <template v-else>
          <TrainMomentView
            :card="card"
            :selected="selected"
            future
            :couple-reason="detachReason"
            :trip="tripMoment"
            :now="nowSelected"
            mode="moment"
            :mark="selectedMark"
            class="train-form__view"
            @detach="(w, fact, plan, at) => void actions.detach(w, fact, plan, at)"
            @select="onSelect"
            @pick-trip="pickRoute"
            @crew-changed="changed(null)"
            @details="wagonDetails = $event"
            @mark="actions.mark"
            @cancel="actions.cancel"
            @edit="actions.edit"
          />
          <!-- норма вагонов маршрута: тип и класс, сколько по норме и сколько в составе -->
          <div v-if="normLines.length > 0" class="train-form__norm">
            <GroupTitle>{{ t('Норма вагонов маршрута') }}</GroupTitle>
            <div
              v-for="n in normLines"
              :key="`${n.wagonType}-${n.wagonClass}`"
              :class="{ 'text-negative': n.actual < n.quantity }"
            >
              {{ normText(n) }}
            </div>
          </div>
        </template>
      </div>
    </div>

    <template #right>
      <TripPanel :trip="tripRow" :trip-route="tripRouteId" @pick="pickRoute" @changed="changed(null)">
        <!-- условие — внутри слота: с v-if на самом слоте панель успевает отрисовать его уже без вагона -->
        <template #details>
          <TrainWagonDetails v-if="wagonDetails" :details="wagonDetails" @select="onSelect" @pick-trip="pickRoute" />
        </template>
        <template #bottom>
          <TrainMap
            v-if="card && tripRouteId !== null"
            :card="card"
            :trip-route="tripRouteId"
            :view="mapView"
            :plan="mapPlan"
          />
        </template>
      </TripPanel>
    </template>
  </DesktopFrame>
</template>

<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import type { TripComposition } from '@/api/composition'
import { fetchTripComposition } from '@/api/composition'
import type { Route } from '@/api/routes'
import { fetchRoute } from '@/api/routes'
import type { TripCrew, TripRow } from '@/api/trips'
import { fetchTripRouteCrew, fetchTrips } from '@/api/trips'
import { t } from '@/boot/i18n'
import { provideBusy } from '@/shared/busy'
import type { ChoiceItem } from '@/shared/components/choice/choice'
import CbList from '@/shared/components/choice/CbList.vue'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import LoadSpinner from '@/shared/components/LoadSpinner.vue'
import InfoPanel from '@/shared/components/InfoPanel.vue'
import FieldLabel from '@/shared/components/form/FieldLabel.vue'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import { TripStatus } from '@/shared/constants/systemDicts'
import { dictManager } from '@/shared/dict/DictManager'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import { formatDateTime, isoDateTime } from '@/shared/format'
import type { JournalMark } from '@/shared/trains/trainJournal'
import { changeKey, currentComposition, isFact, isWaiting, planMoment } from '@/shared/trains/trainJournal'
import { tripRouteRefDatedText } from '@/shared/trips/tripRefText'
import type { WagonNormLine } from '@/shared/trips/wagonNorm'
import { normText } from '@/shared/trips/wagonNorm'
import DesktopFrame from '../frame/DesktopFrame.vue'
import TripPanel from '../trips/TripPanel.vue'
import TrainJournalList from './TrainJournalList.vue'
import TrainMap from './TrainMap.vue'
import type { TrainMapView } from './trainMapView'
import TrainMomentView from './TrainMomentView.vue'
import TrainWagonDetails from './TrainWagonDetails.vue'
import WagonTimelinePanel from './WagonTimelinePanel.vue'
import type { MomentWagonDetails, TripMoment } from './tripMoment'
import { useTrainActions } from './useTrainActions'

/**
 * Состав рейса (Ф-ПОЕ-02) по технике «журнал и состояние». Слева — журнал всех маршрутов рейса одной шкалой: факты,
 * ожидающие планы, отметки отправления и прибытия маршрутов и «Текущее состояние». В середине над составом — выбор
 * маршрута рейса (адрес ?tripRoute=; по умолчанию — в пути, иначе следующий, иначе первый) и переключатель «Вагоны» /
 * «Расписание»: состав выбранного маршрута рейса на его отправление (до отправления — ожидаемый по плану, после — по
 * факту), выбор записи журнала — состав на её время, отметки — на её момент; под составом — норма вагонов маршрута.
 * «Расписание» — таймлайн всех вагонов рейса. Справа — панель рейса со схемой и маршрутами (выбор маршрута на схеме
 * выбирает его и здесь), готовность и планы выделенного вагона, карта маршрута рейса. В шапке — «Порядок и нумерация
 * вагонов», «Отцепить вагоны», «Прицепить вагоны» (вагон другого маршрута рейса прицепка сначала отцепляет от него) —
 * к выбранному маршруту рейса; отцепка вагона —
 * меню вагона, отметка и отмена плана, удаление ошибочного факта — меню записи журнала. Проверки — на сервере; здесь
 * только доступность кнопок.
 */
const props = withDefaults(defineProps<{ id: string; tripRoute?: string }>(), { tripRoute: '' })

const router = useRouter()
const route = useRoute()
const busy = provideBusy()
const tripId = computed(() => Number(props.id))
const floating = ref(false)

const card = shallowRef<TripComposition | null>(null)
// строка рейса — для панели рейса
const tripRow = shallowRef<TripRow | null>(null)
const error = ref<ShownError | null>(null)
// выбранная запись журнала (changeKey) — момент состава; null — не выбрана
const selected = ref<string | null>(null)
// выбранная отметка маршрута рейса в журнале — момент состава; выбор записи её снимает, и наоборот
const selectedMark = shallowRef<JournalMark | null>(null)
// выбрана строка «Текущее состояние»: текущий состав выбранного маршрута рейса
const nowSelected = ref(false)

function onSelect(key: string | null) {
  selected.value = key
  selectedMark.value = null
  nowSelected.value = false
}

function onSelectMark(mark: JournalMark) {
  selected.value = null
  selectedMark.value = mark
  nowSelected.value = false
}

function onSelectNow() {
  selected.value = null
  selectedMark.value = null
  nowSelected.value = true
}

// как показаны вагоны: список состава или расписание — таймлайн
const viewMode = ref<'wagons' | 'schedule'>('wagons')
const viewModes: ChoiceItem[] = [
  { id: 'wagons', text: 'Вагоны' },
  { id: 'schedule', text: 'Расписание' },
]

// выделенный вагон состава — для панели; null — показывать нечего
const wagonDetails = shallowRef<MomentWagonDetails | null>(null)

const back = () => void router.push({ name: 'trips' })

// --- маршрут рейса ---

/** Маршрут рейса по умолчанию: в пути, иначе следующий в плане, иначе первый неотменённый, иначе первый. */
const defaultRoute = computed(() => {
  const routes = [...(card.value?.tripRoutes ?? [])].sort((a, b) => a.tripRoute.seq - b.tripRoute.seq)
  return (
    (
      routes.find((r) => r.tripStatusType === TripStatus.IN_PROGRESS) ??
      routes.find((r) => r.tripStatusType === TripStatus.PLANNED) ??
      routes.find((r) => r.tripStatusType !== TripStatus.CANCELLED) ??
      routes[0]
    )?.tripRoute.id ?? null
  )
})

/** Выбранный маршрут рейса: из адреса, если он в этом рейсе, иначе по умолчанию. */
const tripRouteId = computed<number | null>(() => {
  const id = props.tripRoute ? Number(props.tripRoute) : null
  if (id !== null && card.value?.tripRoutes.some((r) => r.tripRoute.id === id)) return id
  return defaultRoute.value
})

/** Варианты выбора маршрута рейса: номер, название, отправление и статус. */
const routeChoices = computed<ChoiceItem[]>(() =>
  [...(card.value?.tripRoutes ?? [])]
    .sort((a, b) => a.tripRoute.seq - b.tripRoute.seq)
    .map((r) => ({
      id: r.tripRoute.id,
      text: `${tripRouteRefDatedText(r.tripRoute)} • ${dictManager.getValue('TripState', r.tripStatusType)}`,
    })),
)

const routeCrew = shallowRef<TripCrew | null>(null)

/** Выбрать маршрут рейса: адрес страницы — с маршрутом, выбор записи журнала снимается. */
function pickRoute(id: number | null) {
  selected.value = null
  selectedMark.value = null
  nowSelected.value = false
  const wagon = route.query.wagon
  void router.replace({
    name: 'trip-composition',
    params: { id: props.id },
    query: { ...(id === null ? {} : { tripRoute: String(id) }), ...(typeof wagon === 'string' ? { wagon } : {}) },
  })
}

async function loadRoute() {
  const id = tripRouteId.value
  if (id === null) {
    routeCrew.value = null
    return
  }
  try {
    const crew = await fetchTripRouteCrew(id)
    if (tripRouteId.value === id) routeCrew.value = crew
  } catch (e) {
    error.value = shownError(e)
  }
}
watch(tripRouteId, () => {
  selected.value = null
  selectedMark.value = null
  nowSelected.value = false
  void loadRoute()
  void loadNorm()
})

/** Выбранный маршрут рейса для состава; ещё грузится — null. */
const tripMoment = computed<TripMoment | null>(() => {
  const c = routeCrew.value
  if (!c || c.tripRoute.id !== tripRouteId.value) return null
  const r = c.tripRoute
  return {
    id: r.id,
    text: `${r.routeNumber} • ${r.name} • ${formatDateTime(r.plannedDt)}`,
    number: r.routeNumber,
    at: r.departedDt ?? r.plannedDt,
    fact: r.departedDt !== null,
    tripStatusType: r.tripStatusType,
    plannedDt: r.plannedDt,
    departureRouteStation: r.routeStations[0] ?? null,
    departureStation: r.departureStation,
    problems: c.problems,
    crew: c.crew,
  }
})

/** Все вагоны рейса — для расписания: кто бывает в составе любого маршрута рейса. */
const tripWagons = computed(() => card.value?.compositionWagons.map((w) => w.wagon) ?? [])

// --- норма вагонов маршрута ---

const routeCard = shallowRef<Route | null>(null)

async function loadNorm() {
  const mark = card.value?.tripRoutes.find((r) => r.tripRoute.id === tripRouteId.value)
  if (!mark) {
    routeCard.value = null
    return
  }
  if (routeCard.value?.id === mark.route) return
  try {
    const r = await fetchRoute(mark.route)
    if (card.value?.tripRoutes.find((x) => x.tripRoute.id === tripRouteId.value)?.route === r.id) routeCard.value = r
  } catch (e) {
    error.value = shownError(e)
  }
}

/** Норма вагонов маршрута с числом вагонов в показанном составе (текущий, а до отправления — ожидаемый). */
const normLines = computed<WagonNormLine[]>(() => {
  const norms = routeCard.value?.wagonNorms ?? []
  const c = routeCrew.value
  // у отменённого маршрута рейса вагоны свободны: норму сравнивать не с чем
  if (!norms.length || !c || c.tripRoute.tripStatusType === TripStatus.CANCELLED) return []
  const wagons = c.wagons.filter((w) => w.riding)
  return norms.map((n) => ({
    wagonType: n.wagonType,
    wagonClass: n.wagonClass,
    quantity: n.quantity,
    actual: wagons.filter((w) => w.wagonType === n.wagonType && w.wagonClass === n.wagonClass).length,
  }))
})

/** Выбранная запись журнала. */
const selectedChange = computed(() => card.value?.changes.find((c) => changeKey(c) === selected.value) ?? null)

/** На карте ожидаемое по плану — когда и состав ожидаемый по плану. */
const mapPlan = computed(() => {
  if (selectedChange.value) return isWaiting(selectedChange.value)
  if (selectedMark.value) return !selectedMark.value.fact
  return !nowSelected.value && !!tripMoment.value && !tripMoment.value.fact
})

/** Что показывает карта — то же, что состав: отметка, запись журнала, выбранный маршрут рейса или «сейчас». */
const mapView = computed<TrainMapView>(() => {
  const mark = selectedMark.value
  if (mark) return { kind: 'trip', trip: mark.tripRoute.id, end: mark.kind === 'arrival', at: mark.dt }
  const c = selectedChange.value
  if (c) return { kind: 'change', change: c, at: isFact(c) ? c.dt : planMoment(card.value!, c) }
  const trip = tripMoment.value
  return trip && !nowSelected.value ? { kind: 'trip', trip: trip.id, end: false, at: trip.at } : { kind: 'now' }
})

/** Выбранный маршрут рейса в составе рейса. */
const routeMark = computed(() => card.value?.tripRoutes.find((r) => r.tripRoute.id === tripRouteId.value) ?? null)

/** Кто и когда отменил выбранный маршрут рейса; не отменён — пусто. */
const cancelledText = computed(() => {
  const r = routeMark.value
  if (r?.tripStatusType !== TripStatus.CANCELLED) return ''
  if (!r.cancelledByUsr || !r.cancelledDt) return t('Маршрут рейса отменён')
  return t('Маршрут рейса отменён: {name}, {time}. Показан состав, который был запланирован до отмены.', {
    name: r.cancelledByUsr.name,
    time: formatDateTime(r.cancelledDt),
  })
})

/** Почему не прицепить к выбранному маршруту рейса: нет прав, маршрут выполнен или отменён; пусто — можно. */
const attachReason = computed(() => {
  const c = card.value
  const r = routeMark.value
  if (!c || !r) return t('Маршрут рейса не выбран')
  if (r.tripStatusType === TripStatus.DONE) return t('Маршрут рейса выполнен')
  if (r.tripStatusType === TripStatus.CANCELLED) return t('Маршрут рейса отменён')
  if (!c.canCouple)
    return t('Прицепляет и отцепляет планировщик вагонов, у маршрута рейса в пути — ещё ЛНП рейса и мастер депо')
  return ''
})

/** Почему не отцепить: в составе нет вагонов или нельзя прицепить; пусто — можно. */
const detachReason = computed(() => {
  if (attachReason.value) return attachReason.value
  const c = card.value
  const r = routeMark.value
  if (
    c &&
    r &&
    !c.changes.some((x) => x.tripRoute?.id === r.tripRoute.id) &&
    currentComposition(c, r.tripRoute.id).length === 0
  )
    return t('В составе маршрута рейса нет вагонов')
  return ''
})

async function loadRow() {
  const [row] = await fetchTrips(
    { id: tripId.value, route: null, station: null, from: null, to: null, states: [] },
    null,
  )
  tripRow.value = row ?? null
}

async function load() {
  error.value = null
  try {
    await busy.run(async () => {
      const [data] = await Promise.all([
        fetchTripComposition(tripId.value),
        loadRow(),
        dictManager.prepareDicts(
          'Station',
          'Depot',
          'Yard',
          'WagonType',
          'WagonModel',
          'WagonClass',
          'LocationKind',
          'TripState',
        ),
      ])
      card.value = data
    })
    await Promise.all([loadRoute(), loadNorm()])
  } catch (e) {
    error.value = shownError(e)
  }
}
void load()
// другой рейс в том же экране: всё, что относится к прежнему рейсу, сбрасывается
watch(
  () => props.id,
  () => {
    card.value = null
    tripRow.value = null
    routeCrew.value = null
    wagonDetails.value = null
    selected.value = null
    selectedMark.value = null
    nowSelected.value = false
    void load()
  },
)

/** Состав изменился: ответ сервера — состав после изменения; null — перечитать. Выбранной записи может не стать. */
async function changed(next: TripComposition | null) {
  error.value = null
  if (next) {
    card.value = next
    try {
      await Promise.all([loadRoute(), loadRow()])
    } catch (e) {
      error.value = shownError(e)
    }
  } else await load()
  if (selected.value !== null && !card.value?.changes.some((c) => changeKey(c) === selected.value))
    selected.value = null
}

const actions = useTrainActions({
  card: () => Promise.resolve(card.value!),
  // маршрут рейса до отправления — план по умолчанию к его отправлению
  at: () => (tripMoment.value && !tripMoment.value.fact ? tripMoment.value.at : isoDateTime(new Date())),
  tripRoute: () => tripRouteId.value,
  // маршрут рейса записи в статусе «выполняется»: отметка спрашивает ответственных
  inProgress: (c) =>
    !!c.tripRoute &&
    card.value?.tripRoutes.find((r) => r.tripRoute.id === c.tripRoute!.id)?.tripStatusType === TripStatus.IN_PROGRESS,
  changed,
  failed: (e) => (error.value = shownError(e)),
})
</script>

<style scoped lang="scss">
.train-form {
  display: grid;
  flex: 1;
  grid-template-columns: 16.8rem minmax(0, 1fr);
  gap: 1rem;
  min-height: 0;
}

.train-form__moment {
  display: flex;
  flex-direction: column;
  gap: 0.6rem;
  min-width: 0;
  min-height: 0;
}

.train-form__view {
  flex: 1;
}

.train-form__mode {
  --zs-control-height: 2.1rem;
  flex: none;
}

.train-form__norm {
  flex: none;
}
</style>
