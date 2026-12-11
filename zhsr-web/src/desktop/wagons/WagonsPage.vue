<template>
  <DesktopFrame v-model:floating="panel.floating.value" :right-open="panel.open.value">
    <template #header>
      <h1 class="desktop-frame__title">{{ t('Вагоны') }}</h1>
      <div class="desktop-frame__actions">
        <q-btn
          unelevated
          no-caps
          color="primary"
          :disable="!!addReason"
          :title="addReason || undefined"
          @click="addWagon"
        >
          {{ t('Ввести вагон') }}
        </q-btn>
      </div>
    </template>

    <FilterBar>
      <TextInput
        ref="searchField"
        v-model="filter.number"
        placeholder="Номер вагона"
        width="8.8rem"
        @keydown.down.prevent="dataTable?.focus()"
        @keydown.esc="searchEsc($event, filter.number, () => (filter.number = ''))"
      />
      <!-- поиск по номеру отменяет фильтры: они скрыты и не применяются, но не очищаются -->
      <span v-if="searching" class="wagons__search-note">{{ t('При поиске по номеру фильтры не применяются.') }}</span>
      <template v-else>
        <CbList
          v-model="filter.station"
          single
          placeholder="Станция"
          :values="dictChoices('Station')"
          :source="dictSource('Station')"
          style="width: 11.9rem"
        />
        <TripCbList
          v-model="filter.trip"
          placeholder="Рейс"
          :values="tripChoices"
          :source="tripLoad"
          style="width: 26.6rem"
        />
        <CbButton
          v-model="filter.locationKinds"
          label="Расположение"
          :values="dictChoices('LocationKind')"
          :max-button-count="4"
        />
        <CbButton
          v-model="filter.states"
          label="Состояние"
          :values="dictChoices('WagonState')"
          :hidden="[WagonStatus.OUT_OF_SERVICE]"
          :max-button-count="5"
        />
        <CbButton v-model="filter.classes" label="Класс" :values="dictChoices('WagonClass')" />
      </template>
      <template #right>{{ t('{n} вагонов', rows.length) }}</template>
    </FilterBar>

    <DataTable
      ref="dataTable"
      v-model:selected="selectedId"
      :columns="columns"
      :rows="rows"
      :error="loadError"
      :retry="init"
      row-key="id"
      :sort="sort"
      :loading="busy.active.value"
      :row-menu="rowMenu"
      empty="Нет вагонов по выбранному фильтру"
      @row-dblclick="openJournal($event as WagonRow)"
      @sort="sort = $event"
    />

    <template #right>
      <WagonPanel :wagon="selected" @close="panel.close" @changed="replaceRow" />
    </template>
  </DesktopFrame>
</template>

<script setup lang="ts">
import { computed, reactive, ref, shallowRef, useTemplateRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import type { TripOption } from '@/api/trips'
import { fetchTripOptions } from '@/api/trips'
import type { WagonRow, WagonFilter } from '@/api/wagons'
import { deleteWagon, fetchWagons, wagonQuery } from '@/api/wagons'
import { t } from '@/boot/i18n'
import CbButton from '@/shared/components/choice/CbButton.vue'
import CbList from '@/shared/components/choice/CbList.vue'
import type { Column, RowMenuItem, TableSort } from '@/shared/components/table/types'
import DataTable from '@/shared/components/table/DataTable.vue'
import { useSearchFocus } from '@/shared/composables/searchFocus'
import { searchEsc, usePageSearchEsc } from '@/shared/composables/searchEsc'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import { TripStatus, WagonStatus } from '@/shared/constants/systemDicts'
import FilterBar from '@/shared/components/FilterBar.vue'
import TextInput from '@/shared/components/form/TextInput.vue'
import { openDialog } from '@/shared/components/dialog/openDialog'
import { confirmDelete } from '@/shared/components/dialog/confirmDelete'
import { roleReason } from '@/shared/roleReason'
import { dictChoices, dictSource } from '@/shared/dict/dictChoices'
import { provideBusy } from '@/shared/busy'
import { dictManager } from '@/shared/dict/DictManager'
import { useLoad } from '@/shared/loadable'
import TripCbList from '@/shared/trips/TripCbList.vue'
import { tripOptionItem } from '@/shared/trips/tripOptionItem'
import DesktopFrame from '../frame/DesktopFrame.vue'
import { useSidePanel } from '../frame/useSidePanel'
import WagonPanel from './WagonPanel.vue'
import WagonNewDialog from './WagonNewDialog.vue'
import { addWagonReason, TRANSFER_TARGETS, wagonTransfers } from './wagonActions'
import { wagonsColumns } from './wagonsColumns'
import CellWagonsModel from './cells/CellWagonsModel.vue'
import CellWagonsNumber from './cells/CellWagonsNumber.vue'
import { useKeptSelection, useKeptState } from '../frame/keptSelection'

/** Список вагонов: фильтры и таблица. */

const dataTable = useTemplateRef<{ focus: () => void }>('dataTable')
const searchField = useTemplateRef<InstanceType<typeof TextInput>>('searchField')
useSearchFocus(searchField)
// «Номер» (с типом вагона под ним) и «Тип» (модель и класс) — постоянной ширины, не тянутся; общие колонки
// (wagonsColumns) других таблиц не меняются
const COLUMN_WIDTH: Record<string, string> = { number: '9rem', wagonType: '10rem' }
const COLUMN_CELL: Record<string, Pick<Column<WagonRow>, 'cell' | 'cellClass'>> = {
  number: { cell: CellWagonsNumber, cellClass: '' },
  wagonType: { cell: CellWagonsModel },
}
const columns = wagonsColumns.map((c): Column<WagonRow> => {
  const width = COLUMN_WIDTH[c.field]
  return { ...c, ...(width ? { width } : {}), ...COLUMN_CELL[c.field] }
})

const router = useRouter()

// вагон вводит администратор (Ф-ВАГ-01)
const addReason = computed(() => addWagonReason())

/**
 * Меню строки (три точки и правая кнопка): те же действия и пояснения, что у кнопок панели вагона и страницы —
 * журнал, передачи вагона, затем действие со списком «Ввести вагон».
 */
const transferItems: RowMenuItem<WagonRow>[] = TRANSFER_TARGETS.map((target, i) => ({
  label: target.label,
  separator: i === 0,
  disabled: (w: WagonRow) => wagonTransfers(w)[i]!.reason,
  run: (w: WagonRow) => {
    const query = wagonTransfers(w)[i]!.query
    if (query) void router.push({ name: 'transfer', query })
  },
}))
// двойной клик по строке — журнал вагона
function openJournal(w: WagonRow) {
  void router.push({ name: 'wagon-journal', params: { number: w.number } })
}

const rowMenu: RowMenuItem<WagonRow>[] = [
  {
    label: 'Журнал вагона',
    run: openJournal,
  },
  ...transferItems,
  {
    label: 'Исправить данные вагона',
    separator: true,
    disabled: () => roleReason([], 'Данные вагона исправляет администратор'),
    run: (w: WagonRow) => void editWagon(w),
  },
  // удалить можно вагон, на который ничего не ссылается: иначе причина от сервера в окне
  {
    label: 'Удалить',
    separator: true,
    disabled: () => roleReason([], 'Вагон удаляет администратор'),
    run: (w: WagonRow) =>
      void confirmDelete('Удаление вагона', 'Удалить вагон {number}?', { number: w.number }, () =>
        deleteWagon(w.id),
      ).then((ok) => {
        if (ok) void load()
      }),
  },
  { label: 'Ввести вагон', separator: true, disabled: () => addReason.value, run: () => void addWagon() },
]

const route = useRoute()
const filter = reactive<WagonFilter>({ number: '', station: null, trip: null, locationKinds: [], states: [], classes: [] })
// фильтр остаётся при возврате на страницу
useKeptState('filter', filter)
// ?number= — поиск по номеру (переход из чек-листа или описи), остальные фильтры сброшены; из адреса параметр убирается
if (typeof route.query.number === 'string') {
  Object.assign(filter, { number: route.query.number, station: null, trip: null, locationKinds: [], states: [], classes: [] })
}
if (route.query.number !== undefined) void router.replace({ name: 'wagons' })
// вагон, который выбрать после первой загрузки: переход по номеру — строка с этим номером выделяется
let pickNumber = typeof route.query.number === 'string' ? route.query.number.trim() : ''
// поиск по номеру: фильтры скрыты, сервер их не применяет (Ф-ВАГ-04)
const searching = computed(() => filter.number.trim() !== '')

const rows = shallowRef<WagonRow[]>([])
// общее ожидание страницы: спиннер на таблице — на всю цепочку загрузок (справочники, фильтры, список)
const busy = provideBusy()
// выбранная строка остаётся при возврате на страницу
const selectedId = useKeptSelection()
usePageSearchEsc(
  () => filter.number,
  () => (filter.number = ''),
  selectedId,
)
// правая панель: рядом со списком на широком окне, поверх него — на узком
const panel = useSidePanel(selectedId)
const sort = ref<TableSort | null>(null)
useKeptState('sort', sort)
const selected = computed(() => rows.value.find((row) => row.id === selectedId.value) ?? null)
// фильтр «Рейс»: все рейсы, у каждого — его маршрут (остановки, длина и вид маршрута в строке рейса)
const trips = shallowRef<TripOption[]>([])
// у выбранного рейса — ещё плановое отправление: регулярный рейс отличается от других только им
const tripChoices = computed(() => trips.value.map(tripOptionItem))

// ошибка загрузки показывается на месте строк таблицы
const loadError = ref<ShownError | null>(null)

/** Вагон после правки в панели — на место прежней строки. */
function replaceRow(w: WagonRow) {
  rows.value = rows.value.map((r) => (r.id === w.id ? w : r))
}

async function load() {
  loadError.value = null
  try {
    rows.value = await busy.run(fetchWagons(wagonQuery(filter), sort.value))
    if (pickNumber) {
      const row = rows.value.find((r) => r.number === pickNumber)
      if (row) selectedId.value = row.id
      pickNumber = ''
    }
  } catch (e) {
    rows.value = []
    loadError.value = shownError(e)
  }
}

// фильтр или сортировка изменились — данные загружаются заново
watch([filter, sort], load, { deep: true })

// новый вагон введён — список загружается заново, вагон становится выбранным
async function addWagon() {
  const wagon = await openDialog<WagonRow>(WagonNewDialog)
  if (!wagon) return
  await load()
  selectedId.value = wagon.id
}

// данные вагона исправлены (Ф-ВАГ-08) — список загружается заново, вагон становится выбранным
async function editWagon(w: WagonRow) {
  const wagon = await openDialog<WagonRow>(WagonNewDialog, { wagon: w })
  if (!wagon) return
  await load()
  selectedId.value = wagon.id
}

// рейсы и маршруты — варианты фильтра «Рейс»: список вагонов их не ждёт; ошибка — в выпадающем списке «Рейс»
// варианты «Рейса»: рейсы и станции для строк вариантов (остановки) — параллельно, всё — загрузка выпадающего списка
const tripLoad = useLoad(async () => {
  const [, list] = await Promise.all([
    dictManager.prepareDict('Station'),
    fetchTripOptions({
      route: null,
      station: null,
      from: null,
      to: null,
      states: [TripStatus.PLANNED, TripStatus.IN_PROGRESS],
    }),
  ])
  trips.value = list
})

// цепочка загрузок — сразу в setup: спиннер виден с первой отрисовки; она же — повтор по клику на ошибку в таблице
async function init() {
  // справочники для строк (место, депо, тип и модель) и сами строки — независимо, параллельно
  await Promise.all([loadDicts(), load()])
}

async function loadDicts() {
  try {
    await busy.run(
      dictManager.prepareDicts('Station', 'Yard', 'WagonType', 'WagonModel', 'Depot', 'Section', 'TripState', 'LocationKind'),
    )
  } catch (e) {
    loadError.value = shownError(e)
  }
}
void init()
// варианты фильтра «Рейс» — своя загрузка, список её не ждёт; ошибка — в выпадающем списке «Рейс»
void tripLoad.run()
</script>

<style scoped lang="scss">
.wagons__search-note {
  color: $zs-text-muted;
  font-size: 0.8rem;
}
</style>
