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
      <span v-if="filter.trip" class="list-wagon q-py-xs q-pl-sm q-pr-xs">
        {{ t('Проверки рейса') }}
        <button
          type="button"
          class="list-wagon__clear q-pa-none"
          :title="t('Снять фильтр')"
          @click="filter.trip = null"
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
import { useRoute, useRouter } from 'vue-router'

import type { CheckListFilter, CheckListRow, CheckTemplate } from '@/api/checks'
import { fetchCheckLists, fetchCheckTemplates } from '@/api/checks'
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
import { loadCurrentUser } from '@/shared/user'
import DesktopFrame from '../frame/DesktopFrame.vue'
import { useSidePanel } from '../frame/useSidePanel'
import CheckListPanel from './CheckListPanel.vue'
import { checksColumns } from './checksColumns'
import { useKeptSelection } from '../frame/keptSelection'

/**
 * Список чек-листов и описей (Ф-ЧЕК-04): поиск по номеру вагона, шаблон, период начала (по умолчанию — месяц).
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
  wagons: [],
  query: '',
  ...wagonRequestsPeriod(),
})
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

async function load() {
  loadError.value = null
  try {
    const [list] = await busy.run(Promise.all([fetchCheckLists(filter, sort.value), loadCurrentUser()]))
    rows.value = list
  } catch (e) {
    rows.value = []
    loadError.value = shownError(e)
  }
}
/** Фильтр по вагону — переход из панели вагона (?wagon=id&number=номер); снимается крестиком. */
const wagonFilter = ref<{ id: number; number: string } | null>(null)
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

/** Переход из панели рейса: проверки вида по рейсу (?trip=id&code=пометка), без периода. */
function applyTripQuery() {
  const { trip, code } = route.query
  if (typeof trip !== 'string') return
  Object.assign(filter, {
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
