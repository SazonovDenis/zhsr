<template>
  <DesktopFrame v-model:floating="floating" :back="back" :right-open="true">
    <template #header>
      <h1 class="desktop-frame__title">{{ card ? t('Поезд – {name}', { name: card.name }) : t('Поезд') }}</h1>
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
          outline
          no-caps
          color="primary"
          class="zs-soft-border"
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
        v-model:side="side"
        v-model:past-from="pastFrom"
        :card="card"
        :selected="selected"
        :disable="actions.running.value"
        :only="tripChanges"
        :selected-mark="selectedMark?.key ?? null"
        :only-trip="tripMoment?.id ?? null"
        :now-selected="nowSelected"
        @select="onSelect"
        @select-mark="onSelectMark"
        @select-now="onSelectNow"
        @clear-trip="pickTrip(null)"
        @pick-trip="pickTrip"
        @mark="actions.mark"
        @cancel="actions.cancel"
        @undo="actions.undo"
        @edit="actions.edit"
      />
      <div class="train-form__moment">
        <!-- рейс поезда: состав на отправление рейса, журнал — записи рейса; не выбран — состав сейчас -->
        <div class="row items-center no-wrap q-gutter-x-md">
          <FieldLabel>{{ t('Рейс') }}</FieldLabel>
          <TripCbList
            :model-value="tripId"
            placeholder="Рейс не выбран"
            :values="tripChoices"
            :source="tripLoad"
            class="train-form__trip"
            @update:model-value="pickTrip($event as number | null)"
          />
          <!-- «Только настоящее / С прошлым и будущим» скрыт: переключатель не работает; код оставлен -->
          <span
            v-if="SHOW_COMPOSITION_MODE"
            class="train-form__mode"
            :title="tripMoment ? undefined : t('Доступно при выбранном рейсе')"
          >
            <CbSegment v-model="compositionMode" single required :values="compositionModes" />
          </span>
          <span class="train-form__mode">
            <CbSegment v-model="viewMode" single required :values="viewModes" />
          </span>
        </div>
        <!-- расписание: таймлайн вагонов рейса (всех, кто в нём будет) или вагонов поезда сейчас -->
        <WagonTimelinePanel
          v-if="viewMode === 'schedule'"
          :query="{ train: card.id, trip: tripId }"
          period
          class="train-form__view"
        />
        <TrainMomentView
          v-else
          :card="card"
          :selected="selected"
          :future="side === 'future' || !!tripMoment"
          :couple-reason="detachReason"
          :trip="tripMoment"
          :now="nowSelected"
          :mode="compositionMode"
          :mark="selectedMark"
          class="train-form__view"
          @detach="(w, fact, plan, at) => void actions.detach(w, fact, plan, at)"
          @select="onSelect"
          @pick-trip="pickTrip"
          @crew-changed="changed(null)"
          @details="wagonDetails = $event"
          @mark="actions.mark"
          @cancel="actions.cancel"
          @edit="actions.edit"
        />
      </div>
    </div>

    <template #right>
      <TrainPanel
        :train="card"
        form-page
        :past-trips="past"
        :closable="false"
        :edit-reason="card && !card.canEdit ? t('Поезд меняет планировщик вагонов') : ''"
        @edit="rename"
      >
        <!-- условие — внутри слота: с v-if на самом слоте панель успевает отрисовать его уже без вагона -->
        <template #details>
          <TrainWagonDetails v-if="wagonDetails" :details="wagonDetails" @select="onSelect" @pick-trip="pickTrip" />
        </template>
        <template #bottom>
          <TrainMap v-if="card" :card="card" :view="mapView" :plan="mapPlan" />
        </template>
      </TrainPanel>
    </template>
  </DesktopFrame>
</template>

<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import type { TrainCard, TrainRow } from '@/api/trains'
import { fetchTrain } from '@/api/trains'
import type { TripCrew, TripOption } from '@/api/trips'
import { fetchTripCrew, fetchTripOptions } from '@/api/trips'
import { t } from '@/boot/i18n'
import { provideBusy } from '@/shared/busy'
import type { ChoiceItem } from '@/shared/components/choice/choice'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import { openDialog } from '@/shared/components/dialog/openDialog'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import LoadSpinner from '@/shared/components/LoadSpinner.vue'
import FieldLabel from '@/shared/components/form/FieldLabel.vue'
import { dictManager } from '@/shared/dict/DictManager'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import { isoDateTime } from '@/shared/format'
import { useLoad } from '@/shared/loadable'
import type { JournalMark } from '@/shared/trains/trainJournal'
import { changeKey, isFact, isWaiting, planMoment } from '@/shared/trains/trainJournal'
import TripCbList from '@/shared/trips/TripCbList.vue'
import { tripOptionItem } from '@/shared/trips/tripOptionItem'
import { tripRefDatedText } from '@/shared/trips/tripRefText'
import { pastTrips } from './pastTrips'
import DesktopFrame from '../frame/DesktopFrame.vue'
import type { JournalSide } from './journalSide'
import TrainJournalList from './TrainJournalList.vue'
import TrainMap from './TrainMap.vue'
import type { TrainMapView } from './trainMapView'
import TrainMomentView from './TrainMomentView.vue'
import TrainNameDialog from './TrainNameDialog.vue'
import TrainPanel from './TrainPanel.vue'
import TrainWagonDetails from './TrainWagonDetails.vue'
import WagonTimelinePanel from './WagonTimelinePanel.vue'
import type { MomentWagonDetails, TripMoment } from './tripMoment'
import { useTrainActions } from './useTrainActions'

/**
 * Состав поезда (Ф-ПОЕ-02) по технике «журнал и состояние»: в середине — состав на момент (по умолчанию — сейчас, по
 * факту); слева — журнал прицепок и отцепок (виден всегда): прошлое —
 * факты, настоящее — текущее состояние и ожидающие планы. Выбор записи журнала показывает состав на её время: у факта — по факту, у плана —
 * ожидаемый. Смена порядка вагонов, прицепка и отцепка нескольких вагонов — кнопками в шапке, отцепка вагона — меню вагона, отметка и отмена
 * плана, удаление ошибочного факта — меню записи журнала. Справа — панель поезда с кнопкой «Редактировать»
 * (обозначение); под рейсами панели — готовность и планы выделенного вагона. Над составом — выбор рейса поезда (Ф-РЕЙ-02, адрес ?trip=): состав на отправление рейса (до
 * отправления — ожидаемый, у вагона не на станции отправления — «Оформить передачу»), журнал — записи рейса и записи
 * вне рейса за период от конца предыдущего рейса до начала следующего, план по умолчанию — к отправлению рейса. Проверки — на сервере; здесь только
 * доступность кнопок.
 */
const props = withDefaults(defineProps<{ id: string; trip?: string }>(), { trip: '' })

const router = useRouter()
const route = useRoute()
const busy = provideBusy()
const trainId = computed(() => Number(props.id))
const floating = ref(false)

const card = shallowRef<TrainCard | null>(null)
const error = ref<ShownError | null>(null)
// выбранная запись журнала (changeKey) — момент состава; null — сейчас
const selected = ref<string | null>(null)
// выбранная отметка рейса в журнале — момент состава; выбор записи её снимает, и наоборот
const selectedMark = shallowRef<JournalMark | null>(null)

// выбран рейс и строка «Текущее состояние»: справа — текущий состав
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
// журнал по умолчанию — настоящее: текущее состояние и ожидающие планы
const side = ref<JournalSide>('future')
// начало периода прошлого журнала: прошлые рейсы в панели и в выборе рейса — за тот же период
const pastFrom = ref<number | null>(null)
/** Прошлые рейсы за период журнала; режим не «Прошлое» — null (панель показывает текущий и будущие). */
const past = computed(() => (side.value === 'past' ? pastTrips(card.value, pastFrom.value) : null))

// что показывать в составе при выбранном рейсе
const compositionMode = ref<'moment' | 'all'>('moment')
/** Переключатель состава «Только настоящее / С прошлым и будущим» скрыт. */
const SHOW_COMPOSITION_MODE = false
// как показаны вагоны: список состава или расписание — таймлайн
const viewMode = ref<'wagons' | 'schedule'>('wagons')
const viewModes: ChoiceItem[] = [
  { id: 'wagons', text: 'Вагоны' },
  { id: 'schedule', text: 'Расписание' },
]
const compositionModes = computed<ChoiceItem[]>(() => [
  { id: 'moment', text: 'Только настоящее', disabled: !tripMoment.value },
  { id: 'all', text: 'С прошлым и будущим', disabled: !tripMoment.value },
])

// выделенный вагон состава — для панели; null — показывать нечего
const wagonDetails = shallowRef<MomentWagonDetails | null>(null)

const back = () => void router.push({ name: 'trains' })

// --- рейс поезда ---

const tripId = computed(() => (props.trip ? Number(props.trip) : null))
const tripCrew = shallowRef<TripCrew | null>(null)

/** Выбрать рейс: адрес страницы — с рейсом, выбор записи журнала снимается. */
function pickTrip(id: number | null) {
  selected.value = null
  selectedMark.value = null
  nowSelected.value = false
  const wagon = route.query.wagon
  void router.replace({
    name: 'train-form',
    params: { id: props.id },
    query: { ...(id === null ? {} : { trip: String(id) }), ...(typeof wagon === 'string' ? { wagon } : {}) },
  })
}

async function loadTrip() {
  const id = tripId.value
  if (id === null) {
    tripCrew.value = null
    return
  }
  try {
    const crew = await fetchTripCrew(id)
    if (tripId.value === id) tripCrew.value = crew
  } catch (e) {
    error.value = shownError(e)
  }
}
watch(tripId, () => {
  selected.value = null
  selectedMark.value = null
  nowSelected.value = false
  void loadTrip()
})

/** Выбранный рейс для состава; рейс ещё грузится — null. */
const tripMoment = computed<TripMoment | null>(() => {
  const c = tripCrew.value
  if (!c || c.trip.id !== tripId.value) return null
  return {
    id: c.trip.id,
    text: tripRefDatedText(c.trip),
    number: c.trip.trainNumber,
    at: c.trip.departedDt ?? c.trip.plannedDt,
    fact: c.trip.departedDt !== null,
    tripStatusType: c.trip.tripStatusType,
    plannedDt: c.trip.plannedDt,
    departureRouteStation: c.trip.routeStations[0] ?? null,
    departureStation: c.trip.departureStation,
    problems: c.problems,
    crew: c.crew,
  }
})

/**
 * Записи журнала рейса: все записи рейса (факты и действующие планы) и записи вне рейса за период рейса — от конца
 * предыдущего рейса поезда (фактическое прибытие, иначе плановое) до начала следующего (фактическое отправление, иначе
 * плановое); нет предыдущего или следующего — без границы с этой стороны. Факт, который отработал план, попадает в
 * период по времени плана. Рейс не выбран — null.
 */
const tripChanges = computed<Set<string> | null>(() => {
  const c = card.value
  const id = tripMoment.value?.id
  if (!c || id === undefined) return null
  const trips = [...c.tripMarks].sort((a, b) => new Date(a.plannedDt).getTime() - new Date(b.plannedDt).getTime())
  const i = trips.findIndex((m) => m.trip.id === id)
  const prev = i > 0 ? trips[i - 1]! : null
  const next = i >= 0 && i < trips.length - 1 ? trips[i + 1]! : null
  const from = prev ? new Date(prev.arrivedDt ?? prev.arrival).getTime() : -Infinity
  const to = next ? new Date(next.departedDt ?? next.plannedDt).getTime() : Infinity
  return new Set(
    c.changes
      .filter((x) => {
        if (x.trip) return x.trip.id === id
        // факт, который отработал план, — по времени плана: отмеченный раньше срока план не пропадает из рейса
        const at = new Date(x.planDt ?? x.dt).getTime()
        return i >= 0 && at >= from && at < to
      })
      .map(changeKey),
  )
})

/** Выбранная запись журнала. */
const selectedChange = computed(() => card.value?.changes.find((c) => changeKey(c) === selected.value) ?? null)

/** На карте ожидаемое по плану — когда и состав ожидаемый по плану. */
const mapPlan = computed(() => {
  if (selectedChange.value) return isWaiting(selectedChange.value)
  if (selectedMark.value) return !selectedMark.value.fact
  return !nowSelected.value && !!tripMoment.value && !tripMoment.value.fact
})

/** Что показывает карта — то же, что состав: отметка рейса, запись журнала, выбранный рейс или «сейчас». */
const mapView = computed<TrainMapView>(() => {
  const mark = selectedMark.value
  if (mark) return { kind: 'trip', trip: mark.trip.id, end: mark.kind === 'arrival', at: mark.dt }
  const c = selectedChange.value
  if (c) return { kind: 'change', change: c, at: isFact(c) ? c.dt : planMoment(card.value!, c) }
  const trip = tripMoment.value
  return trip && !nowSelected.value ? { kind: 'trip', trip: trip.id, end: false, at: trip.at } : { kind: 'now' }
})

/** Варианты рейса: рейсы поезда в статусе «план» и «выполняется»; выбранный другой рейс — тоже. */
/** Рейсы для выбора: в режиме «Прошлое» — прошлые (выполненные, сначала последний), иначе текущий и будущие. */
const tripChoices = computed(() => {
  const list = past.value ? [...past.value] : [...(card.value?.trips ?? [])]
  const c = tripCrew.value
  if (c && !list.some((x) => x.id === c.trip.id)) list.unshift(c.trip)
  return list.map((x) => {
    const option = tripOptions.value.get(x.id)
    return option ? tripOptionItem(option) : { id: x.id, text: tripRefDatedText(x) }
  })
})

// рейсы как варианты выбора — по id: строке рейса нужны длина, время в пути, вид и остановки маршрута
const tripOptions = shallowRef(new Map<number, TripOption>())
const tripLoad = useLoad(async () => {
  const [, list] = await Promise.all([
    dictManager.prepareDict('Station'),
    fetchTripOptions({ train: card.value!.id, route: null, station: null, from: null, to: null, states: [] }),
  ])
  tripOptions.value = new Map(list.map((o) => [o.id, o]))
})
// карточка загружена заново — рейсы поезда могли измениться
watch(card, () => void tripLoad.run())

/** Почему не прицепить: нет прав; пусто — можно. Прицепка к расформированному поезду снова открывает его. */
const attachReason = computed(() => {
  const c = card.value
  if (!c || c.canCouple) return ''
  return c.dend
    ? t('Прицепляет вагоны к расформированному поезду планировщик вагонов')
    : t('Прицепляет и отцепляет планировщик вагонов, у поезда в рейсе — ещё ЛНП рейса и мастер депо')
})

/** Почему не отцепить: поезд расформирован (вагонов нет) или нет прав; пусто — можно. */
const detachReason = computed(() =>
  card.value?.dend ? t('Поезд расформирован: в нём нет вагонов') : attachReason.value,
)

async function load() {
  error.value = null
  try {
    await busy.run(async () => {
      const [data] = await Promise.all([
        fetchTrain(trainId.value),
        dictManager.prepareDicts('Station', 'Depot', 'Yard', 'WagonType', 'WagonModel', 'LocationKind', 'TripState'),
      ])
      card.value = data
    })
    await loadTrip()
  } catch (e) {
    error.value = shownError(e)
  }
}
void load()
// другой поезд в том же экране (ссылка на поезд из панели): всё, что относится к прежнему поезду, сбрасывается
watch(
  () => props.id,
  () => {
    card.value = null
    tripCrew.value = null
    wagonDetails.value = null
    selected.value = null
    selectedMark.value = null
    nowSelected.value = false
    pastFrom.value = null
    void load()
  },
)

/** Состав изменился: ответ сервера — поезд после изменения; null — перечитать. Выбранной записи может не стать. */
async function changed(next: TrainCard | null) {
  error.value = null
  if (next) {
    card.value = next
    await loadTrip()
  } else await load()
  if (selected.value !== null && !card.value?.changes.some((c) => changeKey(c) === selected.value))
    selected.value = null
}

const actions = useTrainActions({
  card: () => Promise.resolve(card.value!),
  // выбран рейс до отправления — план по умолчанию к отправлению рейса
  at: () => (tripMoment.value && !tripMoment.value.fact ? tripMoment.value.at : isoDateTime(new Date())),
  trip: () => tripId.value,
  // card.trip — рейс поезда в статусе «выполняется»
  inProgress: (c) => !!c.trip && card.value?.trip?.id === c.trip.id,
  changed,
  failed: (e) => (error.value = shownError(e)),
})

async function rename() {
  const tr = card.value!
  const saved = await openDialog<TrainRow>(TrainNameDialog, { train: { id: tr.id, name: tr.name } })
  if (saved) await load()
}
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

// выбор рейса растягивается на свободную ширину строки, но не шире 40rem
.train-form__trip {
  flex: 1 1 20rem;
  min-width: 0;
  max-width: 40rem;
}
</style>
