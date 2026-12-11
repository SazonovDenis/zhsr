<template>
  <DesktopFrame :back="back">
    <template #header>
      <h1 class="desktop-frame__title">
        {{ t('Вагоны для маршрута') }}<template v-if="route"> – № {{ route.trainNumber }} {{ route.name }}</template>
      </h1>
    </template>

    <div v-if="route" class="route-wagons column no-wrap">
      <div class="route-wagons__lists">
        <!-- слева: вагоны, которые в маршрут не назначены; фильтры — как у списка вагонов -->
        <RouteWagonList
          v-model:picked="pickedFree"
          title="Не назначенные вагоны"
          action-text="Добавить в маршрут"
          :rows="freeRows"
          :routes="routesOf"
          :loading="busy.active.value"
          :error="loadError"
          :retry="init"
          :sort="sort"
          empty="Нет вагонов по выбранному фильтру"
          @update:sort="sort = $event"
          @action="add"
        >
          <template #filter>
            <TextInput
              v-model="filter.number"
              placeholder="Номер вагона"
              width="8.8rem"
              @keydown.esc="searchEsc($event, filter.number, () => (filter.number = ''))"
            />
            <!-- поиск по номеру отменяет фильтры: они не применяются, но не очищаются -->
            <span v-if="searching" class="route-wagons__note">{{
              t('При поиске по номеру фильтры не применяются.')
            }}</span>
            <template v-else>
              <CbList
                v-model="filter.station"
                single
                placeholder="Станция"
                :values="dictChoices('Station')"
                :source="dictSource('Station')"
                style="width: 11.9rem"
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
          </template>
        </RouteWagonList>

        <!-- справа: вагоны маршрута -->
        <RouteWagonList
          v-model:picked="pickedAssigned"
          title="Вагоны для маршрута"
          action-text="Снять с маршрута"
          :rows="assigned"
          :routes="routesOf"
          :loading="busy.active.value"
          empty="В маршрут вагоны не назначены"
          @action="remove"
        >
          <template #filter>
            <span class="route-wagons__note">{{ assignedText }}</span>
          </template>
        </RouteWagonList>
      </div>

      <ErrorBox v-if="error" :error="error" closable class="q-mt-sm" @close="error = null" />
      <div class="row justify-end q-mt-md">
        <q-btn
          unelevated
          no-caps
          color="primary"
          :label="t('Сохранить')"
          :loading="saving"
          :disable="!!saveReason"
          :title="saveReason || undefined"
          @click="save"
        />
      </div>
    </div>

    <LoadSpinner v-else-if="busy.active.value" />
    <ErrorBox v-else-if="loadError" :error="loadError" :retry="init" class="q-ma-md" />
  </DesktopFrame>
</template>

<script setup lang="ts">
import { computed, reactive, ref, shallowRef, watch } from 'vue'
import { useRouter } from 'vue-router'

import type { Route, WagonRoutes } from '@/api/routes'
import { fetchRoute, fetchWagonRoutes, saveRouteWagons } from '@/api/routes'
import type { WagonFilter, WagonRow } from '@/api/wagons'
import { fetchWagons, wagonQuery } from '@/api/wagons'
import { t } from '@/boot/i18n'
import { provideBusy } from '@/shared/busy'
import CbButton from '@/shared/components/choice/CbButton.vue'
import CbList from '@/shared/components/choice/CbList.vue'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import TextInput from '@/shared/components/form/TextInput.vue'
import LoadSpinner from '@/shared/components/LoadSpinner.vue'
import type { TableSort } from '@/shared/components/table/types'
import { searchEsc } from '@/shared/composables/searchEsc'
import { RoleType, WagonStatus } from '@/shared/constants/systemDicts'
import { dictChoices, dictSource } from '@/shared/dict/dictChoices'
import { dictManager } from '@/shared/dict/DictManager'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import { roleReason } from '@/shared/roleReason'
import { loadCurrentUser } from '@/shared/user'
import DesktopFrame from '../frame/DesktopFrame.vue'
import RouteWagonList from './RouteWagonList.vue'
import { wagonTypesText } from './wagonTypesText'

/**
 * Экран «Вагоны для маршрута»: слева вагоны, не назначенные в маршрут (с фильтрами списка вагонов), справа — вагоны
 * маршрута. «Добавить в маршрут» переносит отмеченные вагоны вправо, «Снять с маршрута» — обратно; на сервер набор
 * уходит кнопкой «Сохранить», после неё экран возвращается к списку маршрутов. У каждого вагона в списках — маршруты,
 * на которые он назначен (сохранённые).
 */
const props = defineProps<{ id: string }>()

const router = useRouter()

// вагоны маршрута правят администратор и планировщик вагонов
const saveReason = computed(() => roleReason([RoleType.WAGON_PLANNER], 'Правит планировщик вагонов'))

const route = shallowRef<Route | null>(null)
const busy = provideBusy()
const loadError = ref<ShownError | null>(null)
const error = ref<ShownError | null>(null)
const saving = ref(false)

const filter = reactive<WagonFilter>({
  number: '',
  station: null,
  trip: null,
  locationKinds: [],
  states: [],
  classes: [],
})
const searching = computed(() => filter.number.trim() !== '')
const sort = ref<TableSort | null>(null)

/** Вагоны левого списка по фильтру; назначенные в правый список из него не показываются. */
const listed = shallowRef<WagonRow[]>([])
/** Вагоны маршрута: исходные с сервера, затем с правками экрана; по номеру. */
const assigned = shallowRef<WagonRow[]>([])
const routesOf = shallowRef(new Map<number, WagonRoutes['routes']>())
const pickedFree = ref(new Set<number>())
const pickedAssigned = ref(new Set<number>())

const assignedIds = computed(() => new Set(assigned.value.map((w) => w.id)))
const freeRows = computed(() => listed.value.filter((w) => !assignedIds.value.has(w.id)))

/** «4 вагона: 2 купейный, 2 плацкартный» — число и разбивка по типам; вагонов нет — только число. */
const assignedText = computed(() => {
  const count = new Map<number, number>()
  for (const w of assigned.value) count.set(w.wagonType, (count.get(w.wagonType) ?? 0) + 1)
  const total = t('{n} вагонов', assigned.value.length)
  return count.size === 0
    ? total
    : `${total}: ${wagonTypesText([...count].map(([wagonType, n]) => ({ wagonType, count: n })))}`
})

const byNumber = (a: WagonRow, b: WagonRow) => a.number.localeCompare(b.number)

function add() {
  const moved = freeRows.value.filter((w) => pickedFree.value.has(w.id))
  assigned.value = [...assigned.value, ...moved].sort(byNumber)
  pickedFree.value = new Set()
  error.value = null
}

function remove() {
  const gone = pickedAssigned.value
  const removed = assigned.value.filter((w) => gone.has(w.id))
  assigned.value = assigned.value.filter((w) => !gone.has(w.id))
  // снятые вагоны возвращаются в левый список, если подходят под фильтр: он загружается заново
  pickedAssigned.value = new Set()
  error.value = null
  if (removed.length > 0) void load()
}

async function loadRoutes() {
  const ids = [...new Set([...listed.value, ...assigned.value].map((w) => w.id))]
  const list = await fetchWagonRoutes(ids)
  routesOf.value = new Map(list.map((r) => [r.wagon, r.routes]))
}

async function load() {
  loadError.value = null
  try {
    await busy.run(async () => {
      listed.value = await fetchWagons(wagonQuery(filter), sort.value)
      await loadRoutes()
    })
  } catch (e) {
    listed.value = []
    loadError.value = shownError(e)
  }
}

watch([filter, sort], load, { deep: true })

function back() {
  void router.push({ name: 'routes' })
}

async function save() {
  error.value = null
  saving.value = true
  try {
    await saveRouteWagons(
      Number(props.id),
      assigned.value.map((w) => w.id),
    )
    back()
  } catch (e) {
    error.value = shownError(e)
  } finally {
    saving.value = false
  }
}

// цепочка загрузок — сразу в setup: спиннер виден с первой отрисовки
async function init() {
  loadError.value = null
  try {
    await busy.run(async () => {
      const id = Number(props.id)
      const [, r, current] = await Promise.all([
        dictManager.prepareDicts(
          'Station',
          'Depot',
          'Yard',
          'Section',
          'WagonType',
          'WagonModel',
          'LocationKind',
          'WagonState',
        ),
        fetchRoute(id),
        fetchWagons(
          { number: '', station: null, trip: null, route: id, locationKinds: [], states: [], classes: [] },
          null,
        ),
        loadCurrentUser(),
      ])
      route.value = r
      assigned.value = current
      listed.value = await fetchWagons(wagonQuery(filter), sort.value)
      await loadRoutes()
    })
  } catch (e) {
    loadError.value = shownError(e)
  }
}
void init()
</script>

<style scoped lang="scss">
.route-wagons {
  flex: 1;
  min-height: 0;
}

// два списка в общей сетке: три строки (заголовок, фильтры, таблица) общие, поэтому уровни совпадают
.route-wagons__lists {
  display: grid;
  flex: 1;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  grid-template-rows: auto auto minmax(0, 1fr);
  gap: 0 1rem;
  min-height: 0;
}

.route-wagons__note {
  color: $zs-text-muted;
  font-size: 0.8rem;
}
</style>
