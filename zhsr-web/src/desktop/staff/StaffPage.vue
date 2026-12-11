<template>
  <DesktopFrame>
    <template #header>
      <h1 class="desktop-frame__title">{{ t('Пользователи') }}</h1>
      <div class="desktop-frame__actions">
        <q-btn
          unelevated
          no-caps
          color="primary"
          :disable="!!adminReason"
          :title="adminReason || undefined"
          @click="edit(null)"
        >
          {{ t('Новый пользователь') }}
        </q-btn>
      </div>
    </template>

    <FilterBar>
      <TextInput
        ref="searchField"
        v-model="filter.search"
        placeholder="Поиск: ФИО, логин, телефон"
        width="16rem"
        @keydown.down.prevent="dataTable?.focus()"
        @keydown.esc="searchEsc($event, filter.search, () => (filter.search = ''))"
      />
      <!-- двухуровневый: организация и её филиалы (депо), участки -->
      <CbList
        :model-value="staffPlaceId(filter)"
        single
        placeholder="Организация / участок"
        :values="placeChoices"
        :source="staffPlaceSource"
        style="width: 14rem"
        @update:model-value="onPlace($event as string | null)"
      />
      <TripCbList
        v-model="filter.trip"
        placeholder="Рейс"
        :values="tripChoices"
        :source="tripLoad"
        style="width: 26.6rem"
      />
      <CbList
        v-model="filter.train"
        single
        placeholder="Поезд"
        :values="trainChoices"
        :source="trainLoad"
        style="width: 11.9rem"
      />
      <!-- только администратору: включённые пользователи, добавленные за период; период — рядом, когда включено -->
      <CbButton v-if="!adminReason" v-model="recentModel" :values="recentChoices" />
      <PeriodPicker
        v-if="filter.recent && !adminReason"
        v-model:start-date="filter.createdFrom"
        v-model:end-date="filter.createdTo"
        label="Период:"
      />
      <template #right>{{ t('{n} сотрудников', rows.length) }}</template>
    </FilterBar>

    <DataTable
      ref="dataTable"
      v-model:selected="selectedId"
      deselect
      :columns="columns"
      :rows="rows"
      :error="loadError"
      :retry="init"
      row-key="id"
      :sort="sort"
      :struck="(row: StaffRow) => row.disabled"
      :loading="busy.active.value"
      :row-menu="rowMenu"
      empty="Нет сотрудников по выбранному фильтру"
      @row-dblclick="onDblclick($event as StaffRow)"
      @sort="sort = $event"
    />
  </DesktopFrame>
</template>

<script setup lang="ts">
import { date } from 'quasar'
import { computed, reactive, ref, shallowRef, useTemplateRef, watch } from 'vue'

import type { AdminUser } from '@/api/admin'
import { fetchAdminUser } from '@/api/admin'
import type { StaffFilter, StaffRow } from '@/api/staff'
import { fetchStaff } from '@/api/staff'
import type { TrainRow } from '@/api/trains'
import { fetchTrains } from '@/api/trains'
import type { TripOption } from '@/api/trips'
import { fetchTripOptions } from '@/api/trips'
import { t } from '@/boot/i18n'
import AdminUserDialog from '@/admin/users/AdminUserDialog.vue'
import { ActiveState } from '@/shared/constants/ActiveState'
import { provideBusy } from '@/shared/busy'
import CbButton from '@/shared/components/choice/CbButton.vue'
import CbList from '@/shared/components/choice/CbList.vue'
import { openDialog } from '@/shared/components/dialog/openDialog'
import FilterBar from '@/shared/components/FilterBar.vue'
import TextInput from '@/shared/components/form/TextInput.vue'
import PeriodPicker from '@/shared/components/period/PeriodPicker.vue'
import DataTable from '@/shared/components/table/DataTable.vue'
import { useSearchFocus } from '@/shared/composables/searchFocus'
import { searchEsc, usePageSearchEsc } from '@/shared/composables/searchEsc'
import type { RowMenuItem, TableSort } from '@/shared/components/table/types'
import { RoleType, TripStatus } from '@/shared/constants/systemDicts'
import { dictManager } from '@/shared/dict/DictManager'
import type { ShownError } from '@/shared/errors'
import { notifyError, shownError } from '@/shared/errors'
import { useLoad } from '@/shared/loadable'
import TripCbList from '@/shared/trips/TripCbList.vue'
import { tripOptionItem } from '@/shared/trips/tripOptionItem'
import { roleReason } from '@/shared/roleReason'
import { loadCurrentUser } from '@/shared/user'
import DesktopFrame from '../frame/DesktopFrame.vue'
import { staffColumns } from './staffColumns'
import { staffPlaceChoices, staffPlaceId, staffPlaceOf, staffPlaceSource } from './staffPlace'
import StaffPeriodDialog from './StaffPeriodDialog.vue'
import { useKeptSelection, useKeptState } from '../frame/keptSelection'

/**
 * Сотрудники: фильтры (поиск по ФИО, логину и телефону, организация, филиал или участок, рейс, поезд) и таблица — ФИО, роли,
 * категория, статус («Свободен» или «В рейсе»), где сотрудник сейчас (факт) и на какой ближайший рейс назначен (план).
 * Доступно планировщикам и администратору. Меню строки: «Переместить» (сотрудника не в рейсе — в другое депо),
 * «Сменить категорию»; администратору — «Редактировать» (карточка пользователя, она же по двойному клику) и «Новый
 * пользователь». Отключённых сотрудников видит только администратор, строки зачёркнуты.
 */

const dataTable = useTemplateRef<{ focus: () => void }>('dataTable')
const searchField = useTemplateRef<InstanceType<typeof TextInput>>('searchField')
useSearchFocus(searchField)
const PLANNER_REASON = 'Сотрудников перемещает планировщик'

// новый пользователь и карточка пользователя — администратору
const adminReason = computed(() => roleReason([], 'Пользователей заводит и правит администратор'))
const plannerReason = () => roleReason([RoleType.WAGON_PLANNER, RoleType.CREW_PLANNER], PLANNER_REASON)

const columns = staffColumns()

// фильтр «Организация / участок»: варианты из справочников; загрузка и ошибка — состояние справочников
const placeChoices = computed(() => staffPlaceChoices())

function onPlace(id: string | null) {
  Object.assign(filter, staffPlaceOf(id))
}

/** Меню строки: недоступное — с причиной. */
const rowMenu: RowMenuItem<StaffRow>[] = [
  {
    label: 'Переместить',
    disabled: (row: StaffRow) =>
      plannerReason() || (row.factTrip ? t('Сотрудник в рейсе: переместить его можно после прибытия') : ''),
    run: (row: StaffRow) => void changePeriod(row, 'depot'),
  },
  {
    label: 'Сменить категорию',
    disabled: () => plannerReason(),
    run: (row: StaffRow) => void changePeriod(row, 'category'),
  },
  {
    label: 'Сменить категорию ЛНП',
    disabled: () => plannerReason(),
    run: (row: StaffRow) => void changePeriod(row, 'lnpCategory'),
  },
  {
    label: 'Редактировать',
    separator: true,
    disabled: () => adminReason.value,
    run: (row: StaffRow) => void edit(row),
  },
  { label: 'Новый пользователь', disabled: () => adminReason.value, run: () => void edit(null) },
]

const filter = reactive<StaffFilter>({
  search: '',
  organization: null,
  branch: null,
  section: null,
  trip: null,
  train: null,
  recent: false,
  createdFrom: null,
  createdTo: null,
})
// фильтр и сортировка остаются при возврате на страницу
useKeptState('filter', filter)
const rows = shallowRef<StaffRow[]>([])
// общее ожидание страницы: спиннер на таблице — на всю цепочку загрузок (справочники, список)
const busy = provideBusy()
// выбранная строка остаётся при возврате на страницу
const selectedId = useKeptSelection()
usePageSearchEsc(
  () => filter.search,
  () => (filter.search = ''),
  selectedId,
)
const sort = ref<TableSort | null>(null)
useKeptState('sort', sort)
// ошибка загрузки показывается на месте строк таблицы
const loadError = ref<ShownError | null>(null)

async function load() {
  loadError.value = null
  try {
    rows.value = await busy.run(fetchStaff(filter, sort.value))
  } catch (e) {
    rows.value = []
    loadError.value = shownError(e)
  }
}

// фильтр или сортировка изменились — данные загружаются заново
watch([filter, sort], load, { deep: true })

/** Сотрудник после изменения — на место прежней строки. */
function replaceRow(row: StaffRow) {
  rows.value = rows.value.map((r) => (r.id === row.id ? row : r))
}

async function changePeriod(row: StaffRow, kind: 'depot' | 'category' | 'lnpCategory') {
  const saved = await openDialog<StaffRow>(StaffPeriodDialog, { row, kind })
  if (saved) replaceRow(saved)
}

// «Недавно добавленные пользователи»: одна опция; включена - появляется период (по умолчанию последние семь дней)
const RECENT = 'recent'
const recentChoices = [{ id: RECENT, text: 'Недавно добавленные пользователи' }]
const DAY = 24 * 60 * 60 * 1000
const recentModel = computed({
  get: () => (filter.recent ? [RECENT] : []),
  set: (value: (string | number)[]) => {
    filter.recent = value.includes(RECENT)
    if (filter.recent && !filter.createdFrom && !filter.createdTo) {
      filter.createdFrom = date.formatDate(Date.now() - 6 * DAY, 'YYYY-MM-DD')
      filter.createdTo = date.formatDate(Date.now(), 'YYYY-MM-DD')
    }
    if (!filter.recent) {
      filter.createdFrom = null
      filter.createdTo = null
    }
  },
})

// двойной клик — карточка пользователя (администратору)
function onDblclick(row: StaffRow) {
  if (!adminReason.value) void edit(row)
}

/** Карточка пользователя: row = null — новый пользователь. Сохранили — список загружается заново. */
async function edit(row: StaffRow | null) {
  let user: AdminUser | null = null
  if (row) {
    try {
      user = await fetchAdminUser(row.id)
    } catch (e) {
      notifyError(e)
      return
    }
  }
  const saved = await openDialog<AdminUser>(AdminUserDialog, { user })
  if (!saved) return
  await load()
  selectedId.value = saved.id
}

// фильтр «Рейс»: рейсы в статусе «план» и «выполняется», у каждого — его маршрут
const trips = shallowRef<TripOption[]>([])
const tripChoices = computed(() => trips.value.map(tripOptionItem))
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

// фильтр «Поезд»: действующие поезда
const trains = shallowRef<TrainRow[]>([])
const trainChoices = computed(() => trains.value.map((tr) => ({ id: tr.id, text: tr.name })))
const trainLoad = useLoad(async () => {
  trains.value = await fetchTrains({ states: [ActiveState.ACTIVE], search: '' })
})

// цепочка загрузок — сразу в setup: спиннер виден с первой отрисовки; она же — повтор по клику на ошибку в таблице
async function init() {
  await Promise.all([loadDicts(), load()])
}

async function loadDicts() {
  try {
    await busy.run(Promise.all([dictManager.prepareDicts('Station', 'Section', 'Depot', 'Organization', 'Branch', 'Category'), loadCurrentUser()]))
  } catch (e) {
    loadError.value = shownError(e)
  }
}
void init()
// варианты фильтров — свои загрузки, список их не ждёт; ошибка — в выпадающем списке
void tripLoad.run()
void trainLoad.run()
</script>
