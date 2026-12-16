<template>
  <CouplingFrame
    title="Прицепить вагоны"
    :train-name="card.name"
    ok-text="Прицепить"
    hint="Фактом прицепляется вагон, который стоит на станции прицепки (на станции, в её депо или парке отстоя; в пути — на самой станции остановки); другие вагоны — только планом. Вагоны встают подряд с выбранной позиции, вагоны с неё сдвигаются назад. Отмеченный вагон получает номер в поезде по порядку; номер меняется карандашом, номера в поезде не повторяются. Прицепка в рейсе вводит вагон в рейс."
    :running="running"
    :error="error"
    :problems="pickedRows"
    :timeline-wagons="focused === null ? [] : [focused]"
    :candidate="candidate"
    :schedule-wagons="scheduleWagons"
    :schedule-candidate="picked.size > 0 ? candidate : null"
    :schedule-candidate-wagons="[...picked]"
    :schedule-pick="schedulePick"
    :note="responsible.note.value"
    :back="back"
    @ok="save"
  >
    <template #fields>
      <ChangeWhereFields
        ref="fields"
        column
        :card="card"
        :groups="groups"
        :station="station"
        :fact-allowed="factAllowed"
        attach
        :at="at"
        :trip="trip"
      />
      <!-- ответственные - как в передаче вагонов: сотрудники участка станции -->
      <FormField label="Ответственные за вагоны" class="q-mt-sm">
        <ResponsiblePicker
          v-model="responsible.choice.value"
          :section="stationSection(targetStation)"
          :disabled="!!responsible.reason.value"
          :title="responsible.reason.value ? t(responsible.reason.value) : undefined"
        />
      </FormField>
    </template>

    <!-- фильтр и список вагонов — с небольшим отступом, меньше промежутка тела диалога -->
    <template #default="{ view }">
    <div class="attach-wagons__list" :class="{ 'attach-wagons__list--schedule': view.mode === 'schedule' }">
      <!-- переключатель вне GroupTitle: подпись группы задаёт жирный шрифт -->
      <div class="row items-center no-wrap q-mb-sm">
        <GroupTitle class="col">
          <span>{{ t('Выбор вагонов') }}</span>
          <span class="zs-sub text-weight-regular q-ml-auto">{{ t('Отмечено: {n}', { n: picked.size }) }}</span>
        </GroupTitle>
        <CbSegment v-model="view.mode" single required :values="view.modes" class="q-ml-md" />
      </div>
      <FilterBar v-if="view.mode === 'wagons'" class="attach-wagons__filter">
        <TextInput
          ref="searchField"
          v-model="filter.number"
          placeholder="Номер вагона"
          width="8.8rem"
          @keydown.down.prevent="dataTable?.focus()"
          @keydown.esc="searchEsc($event, filter.number, () => (filter.number = ''))"
        />
        <!-- поиск по номеру отменяет фильтры: находит вагон на любой станции -->
        <span v-if="searching" class="attach-wagons__note">{{
          t('При поиске по номеру фильтры не применяются.')
        }}</span>
        <template v-else>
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
            :max-button-count="4"
          />
          <CbButton v-model="filter.classes" label="Класс" :values="dictChoices('WagonClass')" />
          <!-- вагоны, отданные в использование в маршрут выбранного рейса; вне рейса маршрута нет -->
          <CbButton v-model="routeOnly" :values="routeOnlyChoices" />
        </template>
      </FilterBar>

      <DataTable
        v-if="view.mode === 'wagons'"
        ref="dataTable"
        v-model:selected="focused"
        deselect
        space-pick
        :columns="columns"
        :rows="rows"
        :error="loadError"
        :retry="load"
        row-key="id"
        :sort="sort"
        :loading="busy.active.value"
        empty="Нет вагонов по выбранному фильтру"
        class="attach-wagons__table"
        @keydown.esc="searchEsc($event, filter.number, () => (filter.number = ''))"
        @sort="sort = $event"
      />
      <!-- отмеченные вагоны (в том числе скрытые фильтром): что будет мешать их планам, если прицепить -->
      <ErrorBox v-if="pickedError && view.mode === 'wagons'" :error="pickedError" />
    </div>
    </template>
  </CouplingFrame>
</template>

<script setup lang="ts">
import { computed, provide, reactive, ref, shallowRef, useTemplateRef, watch } from 'vue'

import type { TrainCard, WagonProblemQuery } from '@/api/trains'
import { fetchWagonBusy, fetchWagonProblems } from '@/api/trains'
import type { WagonFilter, WagonRow } from '@/api/wagons'
import { fetchWagons, wagonQuery } from '@/api/wagons'
import { isoDateTime } from '@/shared/format'
import type { TimelineCandidate } from '@/api/timeline'
import { TimelineCause } from '@/api/timeline'
import { t } from '@/boot/i18n'
import { provideBusy } from '@/shared/busy'
import CbButton from '@/shared/components/choice/CbButton.vue'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import type { ChoiceItem } from '@/shared/components/choice/choice'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import FilterBar from '@/shared/components/FilterBar.vue'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import TextInput from '@/shared/components/form/TextInput.vue'
import DataTable from '@/shared/components/table/DataTable.vue'
import { useSearchFocus } from '@/shared/composables/searchFocus'
import { searchEsc } from '@/shared/composables/searchEsc'
import type { TableSort } from '@/shared/components/table/types'
import { defineColumns } from '@/shared/components/table/types'
import { WagonStatus } from '@/shared/constants/systemDicts'
import { TrainWagonChangeType } from '@/shared/constants/TrainWagonChange'
import { dictChoices } from '@/shared/dict/dictChoices'
import { dictManager } from '@/shared/dict/DictManager'
import type { ShownError } from '@/shared/errors'
import { formError, shownError } from '@/shared/errors'
import { useWagonProblems } from '@/shared/trains/useWagonProblems'
import { currentComposition, expectedAt } from '@/shared/trains/trainJournal'
import { attachNums } from '@/shared/trains/wagonNums'
import type { Phrase } from '@/shared/trains/phrase'
import { planProblemPhrase } from '@/shared/trains/wagonProblemText'
import CellWagonLocationAt from '../wagons/cells/CellWagonLocationAt.vue'
import {
  locationAtColumn,
  locationColumn,
  pickColumn,
  stateAtColumn,
  stateColumn,
  wagonColumn,
} from '../wagons/compositionColumns'
import type { AttachFit } from './attachPick'
import { ATTACH_PICK } from './attachPick'
import CellAttachPick from './cells/CellAttachPick.vue'
import CellAttachWagon from './cells/CellAttachWagon.vue'
import CellAttachStateAt from './cells/CellAttachStateAt.vue'
import type { AttachChoice, StopGroup } from './attach'
import ChangeWhereFields from './ChangeWhereFields.vue'
import CouplingFrame from './CouplingFrame.vue'
import type { TimelinePick } from './timelineLayout'
import FormField from '@/shared/components/form/FormField.vue'
import ResponsiblePicker from '@/shared/wagons/ResponsiblePicker.vue'
import { useCouplingResponsible } from './couplingResponsible'
import { stationSection } from '@/shared/section'

/**
 * Экран «Прицепить вагоны» (Ф-ПОЕ-02, Ф-РЕЙ-02), слева — ответственные за вагоны, как в передаче вагонов: как, где и на какую позицию — по тому, где поезд и вагоны (ChangeWhereFields), и список вагонов как основной (GET /wagons):
 * вагоны станции прицепки (станция выбирается одна — в полях экрана), фильтр по расположению и состоянию; состояние «Отставлен» не
 * подбирается. Кроме текущих расположения и состояния — они же на момент прицепки. Вагон, который
 * уже в этом поезде, не выбирается: вместо отметки — замок. Остальные вагоны выбираются; под номером — предупреждения:
 * что будет мешать будущим планам вагона, если прицепить; у отмеченных вагонов они списком под таблицей. Можно ли
 * прицепить, проверяет сервер при сохранении.
 * Отмеченному вагону Система предлагает номер в поезде по порядку; номер меняется карандашом, стёртый заменяется
 * номером по порядку; занятые номера проверяются при сохранении.
 * Поиск по номеру находит вагон на любой станции. Показывает TrainCouplingPage; после прицепки — событие done с поездом.
 *
 * @prop card        поезд: состав для выбора позиции
 * @prop groups      рейсы поезда с остановками (loadStopGroups)
 * @prop station     станция вагонов поезда — id справочника Station; null — не задана
 * @prop at          плановое время по умолчанию и момент для расположения вагонов, ISO
 * @prop factAllowed прицепка фактом возможна
 * @prop trip        рейс, остановки которого предлагаются для плана первыми; null — вне рейса
 * @prop number      номер вагона, введённый в поиск при открытии; null — поиск пуст
 * @prop submit      прицепить по выбору окна: поезд после прицепки; ошибку экран показывает у себя
 */
const props = withDefaults(
  defineProps<{
    card: TrainCard
    groups: StopGroup[]
    station: number | null
    at: string
    factAllowed?: boolean
    trip?: number | null
    /** номер вагона, уже введённый в поиск */
    number?: string | null
    submit: (choice: AttachChoice) => Promise<TrainCard>
    back: () => void
  }>(),
  { factAllowed: true, trip: null, number: null },
)

const dataTable = useTemplateRef<{ focus: () => void }>('dataTable')
const searchField = useTemplateRef<InstanceType<typeof TextInput>>('searchField')
useSearchFocus(searchField)
// ожидание диалога: спиннер на таблице — на всю цепочку загрузок
const busy = provideBusy()
const emit = defineEmits<{ done: [card: TrainCard] }>()

const fields = useTemplateRef<InstanceType<typeof ChangeWhereFields>>('fields')
const mode = computed(() => fields.value?.state.mode ?? 'fact')
const responsible = useCouplingResponsible(() => fields.value, true)
/** Станция прицепки: факт — станция поезда или остановки в пути, план — станция остановки или выбранная. */
const targetStation = computed<number | null>(() => fields.value?.targetStation ?? props.station)
/** Момент прицепки: от него считается занятость вагонов. */
const moment = computed<string>(() => fields.value?.moment ?? props.at)
/** Прицепка, которую готовит окно: на таймлайне она встаёт в полосы, как записанный план. */
const candidate = computed<TimelineCandidate | null>(() =>
  targetStation.value === null
    ? null
    : {
        cause: TimelineCause.ATTACH,
        dt: isoDateTime(new Date(moment.value)),
        train: props.card.id,
        station: targetStation.value,
      },
)

// станция или участок станции — станция прицепки из полей экрана (выбор станции один); состояние — выбранные в
// фильтре, ничего не выбрано — все, кроме «Отставлен»
const filter = reactive<WagonFilter>({
  number: props.number ?? '',
  station: null,
  section: null,
  trip: null,
  locationKinds: [],
  states: [],
  classes: [],
  at: props.at,
})
/** Состояния вагонов для подбора: ничего не выбрано — все, кроме «Отставлен». */
const ATTACH_STATES = [WagonStatus.IN_IDLE, WagonStatus.IN_TRIP, WagonStatus.IN_REPAIR, WagonStatus.RESERVE]
// подбор по участку: у станции в участке отбираются вагоны всего участка, иначе - станции
function setPlace(station: number | null) {
  const section = stationSection(station)
  filter.section = section
  filter.station = section === null ? station : null
}
setPlace(props.station)
watch(targetStation, setPlace)
/** Маршрут рейса, который выбран в полях экрана: факт - рейс, в котором поезд едет, план - выбранный рейс; null - вне рейса. */
const routeId = computed<number | null>(() => {
  const f = fields.value
  if (!f) return null
  const tripId = mode.value === 'fact' ? (f.live?.trip.id ?? null) : f.state.trip
  return props.groups.find((g) => g.trip.id === tripId)?.option?.route ?? null
})
/** Фильтр «Назначенные на маршрут»: [1] - включён. */
const routeOnly = ref<number[]>([])
const routeOnlyChoices = computed<ChoiceItem[]>(() => [
  { id: 1, text: 'Назначенные на маршрут', disabled: routeId.value === null },
])
const searching = computed(() => filter.number.trim() !== '')
const sort = ref<TableSort | null>(null)

const rows = shallowRef<WagonRow[]>([])
/** Вагоны списка, которые уже в этом поезде на момент прицепки, — по номеру. */
const inTrain = shallowRef(new Set<string>())
/** Предупреждения вагонов списка — по id вагона. */
const notesOf = shallowRef(new Map<number, Phrase[]>())
const loadError = ref<ShownError | null>(null)
const error = ref<ShownError | null>(null)
const running = ref(false)
// отмеченные вагоны — по id: отметка сохраняется при смене фильтра
const picked = ref(new Set<number>())
// вагон, выделенный в списке строкой: его таймлайн под списком; повторный щелчок снимает выделение
const focused = ref<number | null>(null)
// вагоны расписания: все вагоны списка, не только отмеченные
const scheduleWagons = computed(() => rows.value.map((r) => r.id))
// отметка вагонов в расписании - тот же выбор, что в списке
const schedulePick: TimelinePick = {
  checked: (id) => picked.value.has(id),
  block: (id) => {
    const w = rows.value.find((r) => r.id === id)
    return w ? fit(w).block : ''
  },
  toggle: (id) => {
    const w = rows.value.find((r) => r.id === id)
    if (w) toggle(w)
  },
}

// колонки и их ширины — общие с составом поезда (compositionColumns); под вагоном предупреждения, поэтому «Вагон» шире
const columns = defineColumns<WagonRow>([
  pickColumn<WagonRow>(CellAttachPick),
  wagonColumn<WagonRow>({ width: 'minmax(16rem, 0.9fr)', cell: CellAttachWagon, sortable: true }),
  locationColumn<WagonRow>({ sortable: true }),
  stateColumn<WagonRow>({ sortable: true }),
  locationAtColumn<WagonRow>(CellWagonLocationAt),
  stateAtColumn<WagonRow>(CellAttachStateAt),
])

/**
 * Подходит ли вагон. Уже в этом поезде — замок вместо отметки. Остальные вагоны выбираются; под номером —
 * предупреждения: что будет мешать планам вагона, если прицепить.
 */
function fit(w: WagonRow): AttachFit {
  if (inTrain.value.has(w.number)) {
    const busy = t('Уже в поезде')
    return { block: busy, warn: '', busy, notes: [] }
  }
  return { block: '', warn: '', busy: '', notes: notesOf.value.get(w.id) ?? [] }
}

/** Запрос предупреждений о прицепке вагонов по выбору окна. */
function problemQuery(wagons: number[]): WagonProblemQuery {
  return {
    train: props.card.id,
    wagons,
    changeType: TrainWagonChangeType.ATTACH,
    fact: mode.value === 'fact',
    time: moment.value,
    station: targetStation.value,
    routeStation: fields.value?.routeStation ?? null,
    plan: null,
  }
}

const { rows: pickedRows, error: pickedError } = useWagonProblems(() => problemQuery([...picked.value]))

function toggle(w: WagonRow) {
  if (fit(w).block) return
  const next = new Set(picked.value)
  if (next.has(w.id)) next.delete(w.id)
  else next.add(w.id)
  picked.value = next
  // отметка вагона — ввод: убирает ошибку диалога
  error.value = null
}

/** Номера состава на момент прицепки: факт — текущего, план — ожидаемого. */
const compositionNums = computed(() =>
  (mode.value === 'fact' ? currentComposition(props.card) : expectedAt(props.card, moment.value)).map(
    (m) => m.state.num,
  ),
)
/** Номера, заданные карандашом, по id вагона. */
const chosenNums = shallowRef(new Map<number, number>())
/** Номера отмеченных вагонов — по порядку отметки, как их прицепят. */
const pickedNums = computed(() => {
  const size = compositionNums.value.length
  const pos = Math.min(fields.value?.state.seq ?? Number.MAX_SAFE_INTEGER, size + 1)
  const chosen = new Map([...chosenNums.value].filter(([id]) => picked.value.has(id)))
  return attachNums(compositionNums.value, [...picked.value], chosen, pos)
})
/** Занятые номера: в поезде или у двух отмеченных вагонов. */
const busyNums = computed(() => {
  const used = new Set(compositionNums.value)
  const res = new Set<number>()
  for (const num of pickedNums.value.values()) {
    if (used.has(num)) res.add(num)
    used.add(num)
  }
  return res
})
function setNum(w: Pick<WagonRow, 'id'>, num: number | null) {
  const next = new Map(chosenNums.value)
  if (num === null) next.delete(w.id)
  else next.set(w.id, num)
  chosenNums.value = next
  error.value = null
}

provide(ATTACH_PICK, {
  isPicked: (w) => picked.value.has(w.id),
  toggle,
  fit,
  numOf: (w) => pickedNums.value.get(w.id),
  setNum,
  isBusyNum: (w) => busyNums.value.has(pickedNums.value.get(w.id)!),
})

async function load() {
  loadError.value = null
  try {
    await busy.run(async () => {
      const list = await fetchWagons(
        wagonQuery({
          ...filter,
          states: filter.states.length > 0 ? filter.states : ATTACH_STATES,
          at: moment.value,
          plan: mode.value === 'plan',
          route: routeOnly.value.length > 0 ? routeId.value : null,
        }),
        sort.value,
      )
      const ids = list.map((w) => w.id)
      const [busyList, problems] = await Promise.all([
        fetchWagonBusy(ids, moment.value),
        fetchWagonProblems(problemQuery(ids)),
      ])
      rows.value = list
      inTrain.value = new Set(busyList.filter((b) => b.train.id === props.card.id).map((b) => b.number))
      const byWagon = new Map<number, Phrase[]>()
      for (const row of problems)
        for (const p of row.problems)
          byWagon.set(p.wagon.id, [...(byWagon.get(p.wagon.id) ?? []), planProblemPhrase(row, p)])
      notesOf.value = byWagon
    })
  } catch (e) {
    rows.value = []
    loadError.value = shownError(e)
  }
}

watch([filter, sort, moment, mode, targetStation, routeId, routeOnly, () => fields.value?.routeStation], load, {
  deep: true,
})

// отмеченный вагон, который при смене вида или времени перестал подходить, снимается
watch([mode, moment, inTrain], () => {
  picked.value = new Set(
    [...picked.value].filter((id) => {
      const row = rows.value.find((w) => w.id === id)
      return !row || !fit(row).block
    }),
  )
})

async function init() {
  try {
    await busy.run(
      dictManager.prepareDicts(
        'Station',
        'Section',
        'Branch',
        'Organization',
        'Depot',
        'Yard',
        'Role',
        'WagonType',
        'WagonModel',
        'LocationKind',
        'WagonState',
      ),
    )
  } catch (e) {
    loadError.value = shownError(e)
  }
  await load()
}
void init()

async function save() {
  if (picked.value.size === 0) {
    error.value = formError(t('Отметьте вагоны'))
    return
  }
  const choice = fields.value!.build()
  if (typeof choice === 'string') {
    error.value = formError(choice)
    return
  }
  error.value = null
  running.value = true
  try {
    const wagons = [...picked.value]
    const nums = wagons.map((id) => pickedNums.value.get(id)!)
    emit('done', await props.submit({ ...choice, wagons, nums, responsibleUsrs: responsible.usrs() }))
  } catch (e) {
    error.value = shownError(e)
  } finally {
    running.value = false
  }
}
</script>

<style scoped lang="scss">
// фильтр и список вагонов — одним блоком на свободную высоту экрана, между ними — небольшой отступ
.attach-wagons__list {
  display: flex;
  flex: 1 1 0;
  flex-direction: column;
  min-height: 0;

  // расписание: от списка остался один заголовок, всё место отдано таймлайну под ним
  &--schedule {
    flex: none;
  }
}

.attach-wagons__filter {
  margin-bottom: 0.4rem;
}

.attach-wagons__note {
  color: $zs-text-muted;
  font-size: 0.8rem;
}

// таблица занимает свободную высоту экрана
.attach-wagons__table {
  flex: 1 1 0;
  min-height: 0;
}
</style>
