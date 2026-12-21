<template>
  <DesktopFrame v-model:floating="panel.floating.value" :right-open="panel.open.value">
    <template #header>
      <h1 class="desktop-frame__title">{{ t('Рейсы') }}</h1>
      <div class="desktop-frame__actions">
        <q-btn
          unelevated
          no-caps
          color="primary"
          :disable="!!createReason"
          :title="createReason || undefined"
          @click="addTrip"
        >
          {{ t('Создать рейс') }}
        </q-btn>
      </div>
    </template>

    <FilterBar>
      <RouteSelect v-model="filter.route" placeholder="Маршрут" compact style="width: 17.7rem" />
      <!-- номер вагона: рейсы, в составе которых вагон; остальные фильтры не отменяет -->
      <TextInput
        ref="searchField"
        v-model="filter.wagon"
        placeholder="Номер вагона"
        width="8.8rem"
        @keydown.down.prevent="dataTable?.focus()"
        @keydown.esc="searchEsc($event, filter.wagon, () => (filter.wagon = ''))"
      />
      <CbList
        v-model="filter.station"
        single
        placeholder="Станция следования"
        :values="dictChoices('Station')"
        :source="dictSource('Station')"
        style="width: 14rem"
      />
      <PeriodPicker
        v-model:start-date="filter.from"
        v-model:end-date="filter.to"
        label="Период:"
        clearable
        :presets="presets"
      />
      <CbButton
        :model-value="filter.states"
        label="Состояние"
        :values="dictChoices('TripState')"
        :max-button-count="4"
        @update:model-value="onStates($event as number[])"
      />
      <!-- рейсы, которые ждут отметки готовности пользователя; фильтрует загруженный список; таких нет — не виден -->
      <CbButton v-if="awaitingRows.length > 0" v-model="attention" :values="attentionChoices" />
      <template #right>{{ t('{n} рейсов', shownRows.length) }}</template>
    </FilterBar>

    <DataTable
      ref="dataTable"
      v-model:selected="selectedId"
      :columns="tripsColumns"
      :rows="shownRows"
      :error="loadError"
      :retry="init"
      row-key="id"
      :sort="sort"
      :loading="busy.active.value"
      :row-menu="rowMenu"
      empty="Рейсов по выбранному фильтру нет"
      @sort="sort = $event"
      @row-dblclick="openForm"
    />

    <template #right>
      <TripPanel :trip="selected" @close="panel.close" @changed="load" />
    </template>
  </DesktopFrame>
</template>

<script setup lang="ts">
import { computed, reactive, ref, shallowRef, useTemplateRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import type { TripRow, TripFilter } from '@/api/trips'
import { deleteTrip, fetchTrips } from '@/api/trips'
import { t } from '@/boot/i18n'
import CbButton from '@/shared/components/choice/CbButton.vue'
import CbList from '@/shared/components/choice/CbList.vue'
import PeriodPicker from '@/shared/components/period/PeriodPicker.vue'
import { actionsMenu } from '@/shared/components/table/rowMenu'
import { confirmDelete } from '@/shared/components/dialog/confirmDelete'
import { tripRefDatedText } from '@/shared/trips/tripRefText'
import type { RowMenuItem, TableSort } from '@/shared/components/table/types'
import DataTable from '@/shared/components/table/DataTable.vue'
import { useSearchFocus } from '@/shared/composables/searchFocus'
import { searchEsc, usePageSearchEsc } from '@/shared/composables/searchEsc'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import { openDialog } from '@/shared/components/dialog/openDialog'
import FilterBar from '@/shared/components/FilterBar.vue'
import TextInput from '@/shared/components/form/TextInput.vue'
import { dictChoices, dictSource } from '@/shared/dict/dictChoices'
import { dictManager } from '@/shared/dict/DictManager'
import { provideBusy } from '@/shared/busy'
import { currentUser, loadCurrentUser } from '@/shared/user'
import type { ChoiceId, ChoiceItem } from '@/shared/components/choice/choice'
import { tripAwaitsMe } from '@/shared/trips/tripReady'
import { TripStatus } from '@/shared/constants/systemDicts'
import RouteSelect from '../routes/RouteSelect.vue'
import DesktopFrame from '../frame/DesktopFrame.vue'
import { useSidePanel } from '../frame/useSidePanel'
import TripPanel from './TripPanel.vue'
import TripNewDialog from './TripNewDialog.vue'
import { openTripComposition } from './openTripComposition'
import { useTripDialogReturn } from './useTripDialogReturn'
import { FUTURE_STATES, sidePeriod, sidePresets, statesForPeriod, statesSide } from './tripPeriod'
import { createTripReason, TRIP_ACTION_LABELS, useTripActions } from './tripActions'
import { tripsColumns } from './tripsColumns'
import { useKeptSelection, useKeptState } from '../frame/keptSelection'

/** Список рейсов: фильтры и таблица. */

// по умолчанию — план и выполняется, период не задан
const router = useRouter()
const route = useRoute()
const dataTable = useTemplateRef<{ focus: () => void }>('dataTable')
const searchField = useTemplateRef<InstanceType<typeof TextInput>>('searchField')
useSearchFocus(searchField)
const filter = reactive<TripFilter & { wagon: string }>({
  route: null,
  station: null,
  from: null,
  to: null,
  states: [...FUTURE_STATES],
  wagon: '',
})
// фильтр остаётся при возврате на страницу; переход из адреса (applyRouteQuery) его заменяет
useKeptState('filter', filter)

/** Рейс из перехода, который надо выбрать после загрузки списка; null — нет. */
let tripToSelect: number | null = null

/**
 * Переход «Рейсы вагона» с панели вагона (?wagon=номер): рейсы вагона в состояниях «план» и «выполняется» за всё
 * время — период сброшен, остальные фильтры тоже.
 */
function applyRouteQuery() {
  // переход с карты «Текущие рейсы» (?route=id&state=id&from=дата&to=дата&trip=id): рейсы маршрута в состоянии и за
  // период кликнутого рейса, остальные фильтры сброшены; рейс выбирается, когда список загружен. Переход открывает
  // страницу заново: правило «период в прошлом меняет состояния» (watch ниже) к фильтрам перехода не применяется —
  // у рейса в пути период кончается сегодня, а состояние остаётся «выполняется»
  const routeId = Number(route.query.route)
  const trip = Number(route.query.trip)
  const state = Number(route.query.state)
  const { from, to } = route.query
  if (routeId && state && trip && typeof from === 'string' && typeof to === 'string') {
    Object.assign(filter, { route: routeId, station: null, from, to, states: [state], wagon: '' })
    tripToSelect = trip
    void router.replace({ name: 'trips' })
    return
  }
  // переход с расписания вагонов (?trip=id&day=дата): рейсы в любом состоянии за день планового отправления маршрута
  // рейса — рейс в этот день идёт или отправляется; остальные фильтры сброшены, рейс выбирается после загрузки списка
  const { day } = route.query
  if (trip && typeof day === 'string') {
    Object.assign(filter, {
      route: null,
      station: null,
      from: day,
      to: day,
      states: [TripStatus.PLANNED, TripStatus.IN_PROGRESS, TripStatus.DONE, TripStatus.CANCELLED],
      wagon: '',
    })
    tripToSelect = trip
    void router.replace({ name: 'trips' })
    return
  }
  const wagon = route.query.wagon
  if (typeof wagon !== 'string' || !wagon) return
  Object.assign(filter, { route: null, station: null, from: null, to: null, states: [...FUTURE_STATES], wagon })
  void router.replace({ name: 'trips' })
}
applyRouteQuery()
watch(() => [route.query.wagon, route.query.trip], applyRouteQuery)

// варианты периода зависят от выбранных состояний
const presets = computed(() => sidePresets(statesSide(filter.states)))

// другая сторона времени — период по умолчанию для неё
function onStates(states: number[]) {
  const side = statesSide(states)
  const changed = side !== statesSide(filter.states)
  filter.states = states
  if (changed) Object.assign(filter, sidePeriod(side))
}

// период целиком в другой стороне времени меняет состояния
watch(
  () => [filter.from, filter.to],
  () => {
    const states = statesForPeriod(filter.from, filter.to, filter.states)
    if (states) filter.states = states
  },
)

// двойной клик — экран состава рейса
function openForm(row: unknown) {
  const trip = row as TripRow
  void openTripComposition(router, trip.id)
}

// рейс создаёт планировщик вагонов (Ф-РЕЙ-01)
const createReason = computed(() => createTripReason())

// меню строки: те же действия и пояснения, что у кнопок панели рейса, затем действие со списком «Создать рейс»
const { actionsOf } = useTripActions(() => void load())
const rowMenu: RowMenuItem<TripRow>[] = [
  ...actionsMenu(TRIP_ACTION_LABELS, actionsOf),
  // удалить можно рейс, на который ничего не ссылается (вагоны, заявки, чек-листы...): иначе причина от сервера в окне
  {
    label: 'Удалить',
    separator: true,
    disabled: () => createReason.value,
    run: (trip: TripRow) =>
      void confirmDelete('Удаление рейса', 'Удалить рейс {trip}?', { trip: tripRefDatedText(trip) }, () =>
        deleteTrip(trip.id),
      ).then((ok) => {
        if (ok) void load()
      }),
  },
  { label: 'Создать рейс', separator: true, disabled: () => createReason.value, run: () => void addTrip() },
]

const rows = shallowRef<TripRow[]>([])

// «Требует вашей отметки готовности»: только рейсы, которые ждут отметки готовности пользователя (как счётчик пункта меню «Рейсы»)
const ATTENTION = 1
const attentionChoices: ChoiceItem[] = [{ id: ATTENTION, text: 'Требует вашей отметки готовности' }]
const attention = ref<ChoiceId[]>([])
useKeptState('attention', attention)
const awaitingRows = computed(() =>
  rows.value.filter(
    (row) =>
      row.tripStatusType === TripStatus.PLANNED &&
      !!row.readiness &&
      tripAwaitsMe(currentUser.value, row.readiness.readyRoles, row.myLnp),
  ),
)
const shownRows = computed(() => (attention.value.includes(ATTENTION) ? awaitingRows.value : rows.value))
// таких рейсов в списке нет — переключателя нет, а включённый выключается: иначе список пуст без видимой причины
watch(
  () => awaitingRows.value.length,
  (n) => {
    if (n === 0) attention.value = []
  },
)
// общее ожидание страницы: спиннер на таблице — на всю цепочку загрузок (справочники, фильтры, список)
const busy = provideBusy()
// выбранная строка остаётся при возврате на страницу
const selectedId = useKeptSelection()
usePageSearchEsc(
  () => filter.wagon,
  () => (filter.wagon = ''),
  selectedId,
)
// правая панель: рядом со списком на широком окне, поверх него — на узком
const panel = useSidePanel(selectedId)
// по умолчанию — по плановому отправлению
const sort = ref<TableSort | null>({ field: 'plannedDt', desc: false })
useKeptState('sort', sort)
const selected = computed(() => shownRows.value.find((row) => row.id === selectedId.value) ?? null)

// ошибка загрузки показывается на месте строк таблицы
const loadError = ref<ShownError | null>(null)

async function load() {
  loadError.value = null
  try {
    // справочники — для подсказок неготовности вагонов в колонке «Готовность»
    const [list] = await busy.run(
      Promise.all([
        fetchTrips(filter, sort.value),
        dictManager.prepareDicts('Station', 'Depot', 'Yard', 'LocationKind', 'WagonType', 'TripState'),
      ]),
    )
    rows.value = list
    // выбор — после строк: таблица прокручивается к выбранной, когда та уже в списке
    if (tripToSelect !== null) {
      selectedId.value = list.some((row) => row.id === tripToSelect) ? tripToSelect : null
      tripToSelect = null
    }
  } catch (e) {
    rows.value = []
    loadError.value = shownError(e)
  }
}

// фильтр или сортировка изменились — данные загружаются заново
watch([filter, sort], load, { deep: true })

// окно рейса снова открыто после перехода к новому маршруту или поезду: сохранили — список заново, рейс выбран
useTripDialogReturn((trip) => {
  void load().then(() => (selectedId.value = trip.id))
})

// рейс создан — список загружается заново, рейс становится выбранным
async function addTrip() {
  const trip = await openDialog<TripRow>(TripNewDialog)
  if (!trip) return
  await load()
  selectedId.value = trip.id
}

// цепочка загрузок — сразу в setup: спиннер виден с первой отрисовки; она же — повтор по клику на ошибку в таблице
async function init() {
  // таблице справочники с сервера не нужны: только строки; пользователь — для кнопки создания
  void loadCurrentUser()
  await load()
}
void init()
</script>
