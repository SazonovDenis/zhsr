<template>
  <DesktopFrame v-model:floating="panel.floating.value" :right-open="panel.open.value">
    <template #header>
      <h1 class="desktop-frame__title">{{ t('Чек-листы') }}</h1>
      <div class="desktop-frame__actions">
        <q-btn
          unelevated
          no-caps
          color="primary"
          :disable="!!newReason"
          :title="newReason || undefined"
          @click="router.push({ name: 'check-new' })"
        >
          {{ t('Новая проверка') }}
        </q-btn>
      </div>
    </template>

    <FilterBar>
      <TextInput
        ref="searchField"
        v-model="filter.query"
        placeholder="Номер вагона"
        width="12rem"
        @keydown.down.prevent="dataTable?.focus()"
        @keydown.esc="searchEsc($event, filter.query, () => (filter.query = ''))"
      />
      <span v-if="wagonFilter" class="list-wagon q-py-xs q-pl-sm q-pr-xs">
        {{ t('Вагон № {number}', { number: wagonFilter.number }) }}
        <button
          type="button"
          class="list-wagon__clear q-pa-none"
          :title="t('Снять фильтр')"
          @click="wagonFilter = null"
        >
          ✕
        </button>
      </span>
      <span v-if="filter.code" class="list-wagon q-py-xs q-pl-sm q-pr-xs">
        {{ t(CODE_FILTER_LABELS[filter.code] ?? 'Только этот вид') }}
        <button
          type="button"
          class="list-wagon__clear q-pa-none"
          :title="t('Снять фильтр')"
          @click="filter.code = null"
        >
          ✕
        </button>
      </span>
      <span v-if="filter.wagons?.length" class="list-wagon q-py-xs q-pl-sm q-pr-xs">
        {{ t('Группа: вагонов {n}', { n: filter.wagons?.length }) }}
        <button
          type="button"
          class="list-wagon__clear q-pa-none"
          :title="t('Снять фильтр')"
          @click="filter.wagons = []"
        >
          ✕
        </button>
      </span>
      <CbList
        v-model="templateChoice"
        single
        placeholder="Чек-лист"
        :values="templateChoices"
        :source="templateLoad"
        style="width: 16rem"
      />
      <TripCbList
        v-model="tripChoice"
        placeholder="Рейс"
        :values="tripChoices"
        :source="tripLoad"
      />
      <CbList
        v-model="usrChoice"
        single
        placeholder="Сотрудник"
        :values="usrChoices"
        :source="usrLoad"
        style="width: 16rem"
      />
      <PeriodPicker v-model:start-date="filter.from" v-model:end-date="filter.to" label="Период:" clearable />
      <template #right>{{ t('{n} проверок', rows.length) }}</template>
    </FilterBar>

    <DataTable
      ref="dataTable"
      v-model:selected="selectedId"
      :columns="checksColumns"
      :rows="rows"
      row-key="id"
      :loading="busy.active.value"
      :error="loadError"
      :retry="load"
      :sort="sort"
      empty="Проверок по выбранному фильтру нет"
      @sort="sort = $event"
    />

    <template #right>
      <CheckListPanel :check-list-id="selectedId === null ? null : Number(selectedId)" @close="panel.close" />
    </template>
  </DesktopFrame>
</template>

<script setup lang="ts">
import { computed, reactive, ref, shallowRef, useTemplateRef, watch } from 'vue'
import { date } from 'quasar'
import { useRoute, useRouter } from 'vue-router'

import type { CheckListFilter, CheckListRow, CheckTemplate } from '@/api/checks'
import type { UserRef } from '@/api/requests'
import { fetchCheckList, fetchCheckLists, fetchCheckTemplates, fetchCheckTrips, fetchCheckUsrs } from '@/api/checks'
import type { TripOption } from '@/api/trips'
import { t } from '@/boot/i18n'
import { provideBusy } from '@/shared/busy'
import { CODE_FILTER_LABELS } from '@/shared/checks/labels'
import { anyCheckReason } from '@/shared/checks/rights'
import { textOf } from '@/shared/checks/texts'
import CbList from '@/shared/components/choice/CbList.vue'
import type { ChoiceItem, ChoiceModel } from '@/shared/components/choice/choice'
import FilterBar from '@/shared/components/FilterBar.vue'
import TextInput from '@/shared/components/form/TextInput.vue'
import PeriodPicker from '@/shared/components/period/PeriodPicker.vue'
import DataTable from '@/shared/components/table/DataTable.vue'
import { useSearchFocus } from '@/shared/composables/searchFocus'
import { searchEsc, usePageSearchEsc } from '@/shared/composables/searchEsc'
import type { TableSort } from '@/shared/components/table/types'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import { useLoad } from '@/shared/loadable'
import { wagonRequestsPeriod } from '@/shared/requests/requestView'
import { dictManager } from '@/shared/dict/DictManager'
import TripCbList from '@/shared/trips/TripCbList.vue'
import { tripOptionItem } from '@/shared/trips/tripOptionItem'
import { loadCurrentUser, userName } from '@/shared/user'
import DesktopFrame from '../frame/DesktopFrame.vue'
import { useSidePanel } from '../frame/useSidePanel'
import CheckListPanel from './CheckListPanel.vue'
import { checksColumns } from './checksColumns'
import { useKeptSelection, useKeptState } from '../frame/keptSelection'

/**
 * Список чек-листов и описей (Ф-ЧЕК-04): поиск по номеру вагона, шаблон, проверяемый сотрудник, период начала (по
 * умолчанию — месяц).
 * Пользователь видит свои проверки; администратор, руководитель, инструктор, мастер депо и приёмщик — все. Справа —
 * карточка проверки. «Новая проверка» — проведение проверки (Ф-ЧЕК-03).
 */

const dataTable = useTemplateRef<{ focus: () => void }>('dataTable')
const searchField = useTemplateRef<InstanceType<typeof TextInput>>('searchField')
useSearchFocus(searchField)
const router = useRouter()
const route = useRoute()
const busy = provideBusy()
const filter = reactive<CheckListFilter>({
  template: null,
  wagon: null,
  trip: null,
  usr: null,
  wagons: [],
  query: '',
  ...wagonRequestsPeriod(),
})
// фильтр, вагон фильтра и сортировка остаются при возврате на страницу; переходы из адреса (apply…Query) их заменяют
useKeptState('filter', filter)
const rows = shallowRef<CheckListRow[]>([])
// выбранная строка остаётся при возврате на страницу
const selectedId = useKeptSelection(route.query.id ? Number(route.query.id) : null)
usePageSearchEsc(
  () => filter.query,
  () => (filter.query = ''),
  selectedId,
)
const panel = useSidePanel(selectedId)
// сортировка по колонке; null — сначала новые
const sort = ref<TableSort | null>(null)
useKeptState('sort', sort)
const loadError = ref<ShownError | null>(null)
const newReason = computed(() => anyCheckReason())

// шаблоны — варианты фильтра «Чек-лист»: своя загрузка, список её не ждёт
const templates = shallowRef<CheckTemplate[]>([])
const templateLoad = useLoad(async () => {
  templates.value = await fetchCheckTemplates()
})
void templateLoad.run()
const templateChoices = computed<ChoiceItem[]>(() => templates.value.map((x) => ({ id: x.id, text: textOf(x) })))
const templateChoice = computed({
  get: () => filter.template,
  set: (v: ChoiceModel) => (filter.template = typeof v === 'number' ? v : null),
})

// рейсы проверок — варианты фильтра «Рейс»: своя загрузка, список её не ждёт. Выбранный переходом рейс без
// чек-листов тоже вариант: иначе поле его не покажет — варианты загружаются заново
const trips = shallowRef<TripOption[]>([])
const tripLoad = useLoad(async () => {
  const trip = filter.trip ?? null
  const [, list] = await Promise.all([dictManager.prepareDicts('Station', 'TripState'), fetchCheckTrips(trip)])
  // ответ загрузки, начатой до смены рейса, без нового рейса — не показывается
  if (trip === (filter.trip ?? null) || list.some((x) => x.id === filter.trip)) trips.value = list
})
void tripLoad.run()
watch(
  () => filter.trip,
  (id) => {
    if (id && !trips.value.some((x) => x.id === id)) void tripLoad.run()
  },
)
const tripChoices = computed(() => trips.value.map(tripOptionItem))
const tripChoice = computed({
  get: () => filter.trip ?? null,
  set: (v: ChoiceModel) => (filter.trip = typeof v === 'number' ? v : null),
})

// проверяемые сотрудники — варианты фильтра «Сотрудник»: своя загрузка, список её не ждёт
const usrs = shallowRef<UserRef[]>([])
const usrLoad = useLoad(async () => {
  usrs.value = await fetchCheckUsrs()
})
void usrLoad.run()
const usrChoices = computed<ChoiceItem[]>(() => usrs.value.map((u) => ({ id: u.id, text: userName(u) })))
const usrChoice = computed({
  get: () => filter.usr ?? null,
  set: (v: ChoiceModel) => (filter.usr = typeof v === 'number' ? v : null),
})

// номер последней загрузки: ответ более ранней загрузки (фильтр успел смениться, например переходом) не показывается
let loadSeq = 0

async function load() {
  const seq = ++loadSeq
  loadError.value = null
  try {
    const [list] = await busy.run(Promise.all([fetchCheckLists(filter, sort.value), loadCurrentUser()]))
    if (seq === loadSeq) rows.value = list
  } catch (e) {
    if (seq !== loadSeq) return
    rows.value = []
    loadError.value = shownError(e)
  }
}
/** Фильтр по вагону — переход из панели вагона (?wagon=id&number=номер); снимается крестиком. */
const wagonFilter = ref<{ id: number; number: string } | null>(null)
useKeptState('wagon', wagonFilter)
function applyRouteQuery() {
  const id = Number(route.query.wagon)
  const number = route.query.number
  if (!id || typeof number !== 'string') return
  wagonFilter.value = { id, number }
  void router.replace({ name: 'checks' })
}
applyRouteQuery()

/** Переход из диаграммы: номер вагона в поиске (?query=номер) или группа вагонов (?wagons=id,id), период (&from=дата&to=дата). */
function applySearchQuery() {
  const { query, from, to, wagons, code } = route.query
  if (typeof from !== 'string' || typeof to !== 'string') return
  // пометка шаблонов (?code=): диаграмма «Опись экипировки» открывает только описи
  filter.code = typeof code === 'string' ? code : null
  if (typeof wagons === 'string') {
    // переход из диаграммы по группе вагонов: ?wagons=id,id&from=дата&to=дата
    Object.assign(filter, { query: '', wagons: wagons.split(',').map(Number), from, to })
  } else if (typeof query === 'string') {
    Object.assign(filter, { query, wagons: [], from, to })
  } else return
  void router.replace({ name: 'checks' })
}
applySearchQuery()

/** Переход «Просмотреть» проверок бригады: все проверки рейса (?trip=id; &code=пометка — только этого вида), без периода. */
function applyTripQuery() {
  const { trip, code } = route.query
  if (typeof trip !== 'string') return
  wagonFilter.value = null
  Object.assign(filter, {
    template: null,
    usr: null,
    trip: Number(trip),
    code: typeof code === 'string' ? code : null,
    query: '',
    wagons: [],
    from: null,
    to: null,
  })
  void router.replace({ name: 'checks' })
}
applyTripQuery()

/**
 * Переход к проверке члена бригады из панели рейса (?check=id): фильтры — чек-лист, проверяемый сотрудник и день
 * проверки, остальные сброшены; проверка выделена.
 */
async function applyCheckQuery() {
  const id = Number(route.query.check)
  if (!id) return
  void router.replace({ name: 'checks' })
  try {
    const c = await busy.run(fetchCheckList(id))
    const day = date.formatDate(new Date(c.createdDt), 'YYYY-MM-DD')
    wagonFilter.value = null
    Object.assign(filter, {
      template: c.checkListTemplate.id,
      usr: c.usr?.id ?? null,
      code: null,
      trip: null,
      wagons: [],
      query: '',
      from: day,
      to: day,
    })
    selectedId.value = id
  } catch (e) {
    loadError.value = shownError(e)
  }
}
void applyCheckQuery()
watch(() => route.query.check, applyCheckQuery)
watch(() => route.query.trip, applyTripQuery)
watch(() => route.query.query, applySearchQuery)
watch(() => route.query.wagons, applySearchQuery)
watch(() => route.query.wagon, applyRouteQuery)
watch(wagonFilter, (w) => (filter.wagon = w?.id ?? null), { immediate: true })

// фильтр или сортировка изменились — данные загружаются заново
watch([filter, sort], load, { deep: true })
void load()
</script>

<style scoped lang="scss">
.list-wagon {
  display: inline-flex;
  align-items: center;
  gap: 0.3rem;
  border: 0.0625rem solid $primary;
  border-radius: 1rem;
  background: $zs-selected-bg;
  font-size: 0.8rem;
}

.list-wagon__clear {
  border: 0;
  background: none;
  color: $zs-text-muted;
  font: inherit;
  cursor: pointer;
}
</style>
