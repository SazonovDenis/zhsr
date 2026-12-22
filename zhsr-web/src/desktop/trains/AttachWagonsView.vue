<template>
  <CouplingFrame
    v-model:focused="focused"
    title="Прицепить вагоны"
    :train-name="tripRouteText"
    :trip-route="tripRoute"
    :operation-at="context.moment"
    :arrival-at="fields?.arrival"
    ok-text="Прицепить"
    hint=""
    :running="running"
    :error="error"
    :problems="pickedNotes"
    :wagon-notes="wagonNotes"
    :schedule-wagons="scheduleWagons"
    :wagon-candidates="pickedCandidates"
    :schedule-wagon-candidates="pickedCandidates"
    :schedule-pick="schedulePick"
    side
    note=""
    :back="back"
    @ok="save"
  >
    <template #fields>
      <ChangeWhereFields
        ref="fields"
        column
        hide-trip-route
        :card="card"
        :groups="groups"
        :trip-route="tripRoute"
        :fact-allowed="factAllowed"
        attach
        :at="at"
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
      <!-- номера отмеченных вагонов в поезде — диалогом -->
      <SoftLink
        v-if="picked.size > 0"
        text="Задать нумерацию прицепленных вагонов"
        class="q-mt-sm self-start"
        @click="editNums"
      />
    </template>

    <!-- фильтр и список вагонов — с небольшим отступом, меньше промежутка тела диалога -->
    <template #default="{ view }">
      <div class="attach-wagons__list" :class="{ 'attach-wagons__list--schedule': view.mode === 'schedule' }">
        <!-- переключатель вне GroupTitle: подпись группы задаёт жирный шрифт -->
        <div class="row items-center no-wrap q-mb-sm">
          <GroupTitle>
            <span>{{ t('Выбор вагонов') }}</span>
            <!-- число отмеченных — только когда отмечен хотя бы один -->
            <span v-if="picked.size > 0" class="zs-sub text-weight-regular q-ml-md">{{
              t('Отмечено: {n}', { n: picked.size })
            }}</span>
          </GroupTitle>
          <!-- переключатель «Вагоны / Расписание» — прижат вправо -->
          <q-space />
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
      </div>
    </template>
  </CouplingFrame>
</template>

<script setup lang="ts">
import { computed, provide, reactive, ref, shallowRef, useTemplateRef, watch } from 'vue'

import type {
  AttachBody,
  WagonCheck,
  AttachDetach,
  AttachPreview,
  TripComposition,
  WagonProblemQuery,
} from '@/api/composition'
import {
  fetchAttachDetaches,
  fetchAttachProblems,
  fetchAttachTransferProblems,
  fetchWagonBusy,
} from '@/api/composition'
import type { WagonFilter, WagonRow } from '@/api/wagons'
import { fetchWagons, wagonQuery } from '@/api/wagons'
import { formatDateTime, isoDateTime } from '@/shared/format'
import { TimelineCause } from '@/api/timeline'
import type { WagonCandidate } from '@/api/timeline'
import { t } from '@/boot/i18n'
import { provideBusy } from '@/shared/busy'
import CbButton from '@/shared/components/choice/CbButton.vue'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import type { ChoiceItem } from '@/shared/components/choice/choice'
import FilterBar from '@/shared/components/FilterBar.vue'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import TextInput from '@/shared/components/form/TextInput.vue'
import SoftLink from '@/shared/components/form/SoftLink.vue'
import DataTable from '@/shared/components/table/DataTable.vue'
import { useSearchFocus } from '@/shared/composables/searchFocus'
import { searchEsc } from '@/shared/composables/searchEsc'
import type { TableSort } from '@/shared/components/table/types'
import { defineColumns } from '@/shared/components/table/types'
import { WagonStatus } from '@/shared/constants/systemDicts'
import { TripRouteWagonChangeType, TripRouteWagonKind } from '@/shared/constants/TripRouteWagonChange'
import { dictChoices } from '@/shared/dict/dictChoices'
import { dictManager } from '@/shared/dict/DictManager'
import type { ShownError } from '@/shared/errors'
import { formError, shownError } from '@/shared/errors'
import { currentComposition, expectedAt, isAttach, isWaiting } from '@/shared/trains/trainJournal'
import { attachNums } from '@/shared/trains/wagonNums'
import type { Phrase } from '@/shared/trains/phrase'
import { phraseText, upperFirst } from '@/shared/trains/phrase'
import { planProblemPhrase } from '@/shared/trains/wagonProblemText'
import { msgPhrase } from '@/shared/trains/msgPhrase'
import { locationAtColumn, pickColumn, wagonColumn } from '../wagons/compositionColumns'
import type { AttachFit } from './attachPick'
import { ATTACH_PICK } from './attachPick'
import AttachNumsDialog from './AttachNumsDialog.vue'
import { openDialog } from '@/shared/components/dialog/openDialog'
import type { AttachContext, AttachPlan } from './attachSteps'
import { attachPlanOf } from './attachSteps'
import type { StepKey } from './attachSteps'
import AttachStepTimesDialog from './AttachStepTimesDialog.vue'
import type { TransferStep, TransferStepValue } from '../acts/transferStep'
import TransferStepDialog from '../acts/TransferStepDialog.vue'
import CellAttachFeasibility from './cells/CellAttachFeasibility.vue'
import CellAttachLocationAt from './cells/CellAttachLocationAt.vue'
import CellAttachPick from './cells/CellAttachPick.vue'
import CellAttachWagon from './cells/CellAttachWagon.vue'
import type { AttachChoice, StopGroup } from './attach'
import { attachBody } from './attach'
import ChangeWhereFields from './ChangeWhereFields.vue'
import CouplingFrame from './CouplingFrame.vue'
import type { WagonNotes } from './couplingPanel'
import type { TimelinePick } from './timelineLayout'
import FormField from '@/shared/components/form/FormField.vue'
import ResponsiblePicker from '@/shared/wagons/ResponsiblePicker.vue'
import { useCouplingResponsible } from './couplingResponsible'
import { stationSection } from '@/shared/section'
import { placeCode } from '@/shared/transferPlace'
import { tripRouteRefDatedText } from '@/shared/trips/tripRefText'

/**
 * Экран «Прицепить вагоны» (Ф-ПОЕ-02, Ф-РЕЙ-02), слева — ответственные за вагоны, как в передаче вагонов: как, где и на какую позицию — по тому, где поезд и вагоны (ChangeWhereFields), и список вагонов как основной (GET /wagons):
 * вагоны станции прицепки (станция выбирается одна — в полях экрана) и вагоны других маршрутов рейса, маршрут которых
 * проходит эту станцию любой станцией, а период пересекается с периодом маршрута рейса (фильтр tripRoute), фильтр по
 * расположению и состоянию; состояние «Отставлен» не подбирается. Колонки — номер в поезде, вагон и расположение на
 * момент прицепки (место, ответственные, с какого времени).
 * Окно само составляет операции каждого вагона (attachSteps): формирующие — отцепка от другого маршрута рейса (данные
 * GET /trip-routes/{id}/attach-detaches), передача из депо или парка отстоя участка на станцию (фактом — с данными
 * акта из диалога TransferStepDialog) — и прицепку. Они
 * видны под номером в поезде и на таймлайне; при сохранении весь список уходит на сервер одной пакетной прицепкой.
 * Проблемы вагона: блокеры (красным; с ними сохранение не выполняется) и предупреждения — что будет мешать будущим
 * планам вагона (POST /trip-routes/{id}/attach-problems по тем же операциям). Панель проблем и расписание вагона — справа
 * от списка. Вагон, который уже в составе этого маршрута рейса, не выбирается: вместо отметки — замок. Можно ли
 * прицепить, окончательно проверяет сервер при сохранении.
 * Отмеченному вагону Система предлагает номер в составе по порядку; номер меняется карандашом, стёртый заменяется
 * номером по порядку; занятые номера проверяются при сохранении.
 * Поиск по номеру находит вагон на любой станции. Показывает TrainCouplingPage; после прицепки — событие done с поездом.
 *
 * @prop card        состав рейса: состав для выбора позиции
 * @prop groups      маршруты рейса с остановками (stopGroups)
 * @prop tripRoute   маршрут рейса, к которому прицепляют
 * @prop at          плановое время по умолчанию и момент для расположения вагонов, ISO
 * @prop factAllowed прицепка фактом возможна
 * @prop number      номер вагона, введённый в поиск при открытии; null — поиск пуст
 * @prop submit      прицепить по выбору окна: состав рейса после прицепки; ошибку экран показывает у себя
 */
const props = withDefaults(
  defineProps<{
    card: TripComposition
    groups: StopGroup[]
    tripRoute: number
    at: string
    factAllowed?: boolean
    /** номер вагона, уже введённый в поиск */
    number?: string | null
    submit: (choice: AttachChoice) => Promise<TripComposition>
    back: () => void
  }>(),
  { factAllowed: true, number: null },
)

const dataTable = useTemplateRef<{ focus: () => void }>('dataTable')
const searchField = useTemplateRef<InstanceType<typeof TextInput>>('searchField')
useSearchFocus(searchField)
// ожидание диалога: спиннер на таблице — на всю цепочку загрузок
const busy = provideBusy()
const emit = defineEmits<{ done: [card: TripComposition] }>()

const fields = useTemplateRef<InstanceType<typeof ChangeWhereFields>>('fields')
const mode = computed(() => fields.value?.state.mode ?? 'fact')
const responsible = useCouplingResponsible(
  () => fields.value,
  true,
  () => props.card.trip.id,
)
/** Маршрут рейса операции в составе рейса. */
const routeMark = computed(() => props.card.tripRoutes.find((r) => r.tripRoute.id === props.tripRoute) ?? null)
/** Маршрут рейса операции словами — в заголовке экрана. */
const tripRouteText = computed(() => (routeMark.value ? tripRouteRefDatedText(routeMark.value.tripRoute) : ''))
/** Станция отправления маршрута рейса. */
const departureStation = routeMark.value?.stops[0] ?? null
/** Станция прицепки: остановка из полей экрана; пока полей нет — станция отправления. */
const targetStation = computed<number | null>(() => fields.value?.targetStation ?? departureStation)
/** Момент прицепки: от него считается занятость вагонов. */
const moment = computed<string>(() => fields.value?.moment ?? props.at)
/** Условия прицепки для операций вагонов (attachSteps). */
const context = computed<AttachContext>(() => ({
  fact: mode.value === 'fact',
  station: targetStation.value,
  moment: isoDateTime(new Date(moment.value)),
  tripRoute: props.tripRoute,
}))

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
/** Состояния вагонов для подбора: все, кроме «Отставлен». */
const ATTACH_STATES = [WagonStatus.IN_IDLE, WagonStatus.IN_TRIP, WagonStatus.IN_REPAIR, WagonStatus.RESERVE]
// подбор по участку: у станции в участке отбираются вагоны всего участка, иначе - станции
function setPlace(station: number | null) {
  const section = stationSection(station)
  filter.section = section
  filter.station = section === null ? station : null
}
setPlace(departureStation)
watch(targetStation, setPlace)
/** Маршрут маршрута рейса операции — для фильтра «Назначенные на маршрут». */
const routeId = computed<number | null>(() => routeMark.value?.route ?? null)
/** Фильтр «Назначенные на маршрут»: [1] - включён. */
const routeOnly = ref<number[]>([])
const routeOnlyChoices = computed<ChoiceItem[]>(() => [
  { id: 1, text: 'Назначенные на маршрут', disabled: routeId.value === null },
])
/** Задан фильтр списка: отмеченные вагоны, которых нет в списке, скрыл он. */
const filtered = computed(
  () =>
    searching.value ||
    routeOnly.value.length > 0 ||
    filter.classes.length > 0 ||
    filter.locationKinds.length > 0 ||
    filter.states.length > 0,
)
const searching = computed(() => filter.number.trim() !== '')
const sort = ref<TableSort | null>(null)

const rows = shallowRef<WagonRow[]>([])
/** Отмеченные вагоны, скрытые фильтром, — загружаются по id: их операции и проблемы считаются, как у строк списка. */
const hiddenRows = shallowRef<WagonRow[]>([])
/** Строки списка и отмеченные вагоны, скрытые фильтром. */
const allRows = computed(() => [...rows.value, ...hiddenRows.value])
/** Вагоны списка, которые уже в составе этого маршрута рейса на момент прицепки, — по номеру. */
const inTrain = shallowRef(new Set<string>())
/** Конфликты планов после прицепки — по id вагона (сервер). */
const notesOf = shallowRef(new Map<number, Phrase[]>())
/** Проверка операций вагонов — блокеры и предупреждения, по id вагона (сервер, те же правила, что у сохранения). */
const checksOf = shallowRef(new Map<number, WagonCheck>())
/** Где вагоны списка и скрытые отмеченные пришлось бы отцепить от других маршрутов рейса — по id вагона. */
const detachOf = shallowRef(new Map<number, AttachDetach>())
/** Время формирующих операций, заданное пользователем («Указать время»), — по id вагона. */
const stepTimes = shallowRef(new Map<number, ReadonlyMap<StepKey, string>>())
/** Передача фактом перед прицепкой, оформленная пользователем («Оформить передачу»), — по id вагона. */
const stepActs = shallowRef(new Map<number, TransferStepValue>())

/** Оформить передачу вагона w фактом перед прицепкой — диалогом; записывает её прицепка. */
async function editTransfer(w: WagonRow) {
  const plan = planOf(w)
  if (!plan.transfer) return
  const step: TransferStep = {
    wagon: w.id,
    number: w.number,
    from: placeCode(plan.transfer.from)!,
    to: placeCode(plan.transfer.to)!,
    dt: plan.transfer.dt,
    value: stepActs.value.get(w.id) ?? null,
    attach: {
      tripRoute: tripRouteText.value,
      station: targetStation.value,
      dt: context.value.moment,
      num: pickedNums.value.get(w.id) ?? null,
    },
    others: (dt) => operationsOf(w, { ...EMPTY_ACT, dt }).candidates.filter((c) => c.cause !== TimelineCause.TRANSFER),
    check: async (value) => {
      const body = batchBody([w])
      const act: TransferStepValue = { ...value, giver: '', receiver: '' }
      const steps = operationsOf(w, act).steps
      const res = await fetchAttachTransferProblems(props.tripRoute, {
        ...body,
        wagons: body.wagons.map((i) => ({ ...i, steps })),
      })
      return { ...res, blocker: null }
    },
  }
  const value = await openDialog<TransferStepValue>(TransferStepDialog, { step })
  if (!value) return
  stepActs.value = new Map(stepActs.value).set(w.id, value)
  error.value = null
}

/** Исправить формирующую операцию key вагона w: передачу фактом — в окне передачи, у остальных — время. */
async function editSteps(w: WagonRow, key: StepKey) {
  if (key === 'transfer' && planOf(w).transfer) {
    await editTransfer(w)
    return
  }
  const step = planOf(w).editable.find((e) => e.key === key)
  if (!step) return
  const withTime = (time: string) => new Map(stepTimes.value.get(w.id)).set(step.key, time)
  const time = await openDialog<string>(AttachStepTimesDialog, {
    number: w.number,
    tripRoute: tripRouteText.value,
    moment: context.value.moment,
    step,
    // проверка сервера до закрытия диалога: причины, которых без этого времени у вагона не было
    check: async (time: string) => {
      const body = batchBody([w])
      const steps = operationsOf(w, stepActs.value.get(w.id), withTime(time)).steps
      const res = await fetchAttachProblems(props.tripRoute, {
        ...body,
        wagons: body.wagons.map((i) => ({ ...i, steps })),
      })
      const text = (check: WagonCheck | undefined) => (check?.blockers ?? []).map((b) => phraseText(msgPhrase(b)))
      const before = new Set(text(checksOf.value.get(w.id)))
      return text(res.wagons.find((c) => c.wagon === w.id)).filter((b) => !before.has(b))
    },
  })
  if (!time) return
  stepTimes.value = new Map(stepTimes.value).set(w.id, withTime(time))
}

/** Передача без данных акта: операции вагона на таймлайне зависят только от её времени. */
const EMPTY_ACT: Omit<TransferStepValue, 'dt'> = {
  withProperty: true,
  transferredByUsr: null,
  receivedByUsr: null,
  giver: '',
  receiver: '',
  comment: '',
  responsibleUsrs: [],
}

/**
 * Записанный план прицепки вагона к этому маршруту рейса, который отметит прицепка фактом, — id: как на сервере, первый
 * ожидающий не позже прицепки. Прицепка планом или такого плана нет — null.
 */
function plannedAttach(wagon: number): number | null {
  if (!context.value.fact) return null
  const at = Date.parse(context.value.moment)
  const plans = props.card.changes.filter(
    (c) =>
      isWaiting(c) &&
      isAttach(c) &&
      c.wagon?.id === wagon &&
      c.tripRoute?.id === props.tripRoute &&
      Date.parse(c.dt) <= at,
  )
  plans.sort((a, b) => Date.parse(a.dt) - Date.parse(b.dt) || a.id - b.id)
  return plans[0]?.id ?? null
}

/** Операции вагона w с оформленной передачей act и временем шагов times. */
function operationsOf(
  w: WagonRow,
  act: TransferStepValue | undefined,
  times: ReadonlyMap<StepKey, string> | undefined = stepTimes.value.get(w.id),
): AttachPlan {
  return attachPlanOf(
    w,
    context.value,
    detachOf.value.get(w.id),
    plannedAttach(w.id),
    // введённое действует у отмеченного вагона; у неотмеченного — хранится до новой отметки
    picked.value.has(w.id) ? times : undefined,
    picked.value.has(w.id) ? act : undefined,
    // шаги задаются только у отмеченного вагона
    picked.value.has(w.id) ? (key) => void editSteps(w, key) : undefined,
  )
}

/** Операции вагонов (формирующие и прицепка), блокеры и предупреждения окна — по id вагона. */
const plans = computed(() => {
  const res = new Map<number, AttachPlan>()
  for (const w of allRows.value) res.set(w.id, operationsOf(w, stepActs.value.get(w.id)))
  return res
})
/** Операции отмеченных вагонов на таймлайне: у неотмеченного вагона операции окна нет. */
const pickedCandidates = computed(() => wagonCandidates.value.filter((c) => picked.value.has(c.wagon)))
/** Операции вагонов на таймлайне: формирующие и прицепка. */
const wagonCandidates = computed<WagonCandidate[]>(() =>
  [...plans.value].flatMap(([wagon, plan]) => plan.candidates.map((candidate) => ({ wagon, candidate }))),
)
const loadError = ref<ShownError | null>(null)
const error = ref<ShownError | null>(null)
const running = ref(false)
// отмеченные вагоны — по id. Фильтр и отказ сервера отметок не снимают: прицепить вагон нельзя — причина в панели
// проблем, сохранение не выполняется
const picked = ref(new Set<number>())
// пользователь сменил вид прицепки или станцию — подбор начинается заново: сбрасываются отметки, номера, время шагов и
// передачи; смена времени сбрасывает только исчезнувшие из списка вагоны (dropGone). undefined — полей экрана ещё не было
watch(
  () => fields.value && `${fields.value.state.mode}|${fields.value.routeStation}`,
  (_, before) => {
    if (!before) return
    picked.value = new Set()
    chosenNums.value = new Map()
    stepTimes.value = new Map()
    stepActs.value = new Map()
    error.value = null
  },
)
// вагон, выделенный в списке строкой; повторный щелчок снимает выделение
const focused = ref<number | null>(null)
// вагоны расписания: все вагоны списка, не только отмеченные
const scheduleWagons = computed(() => rows.value.map((r) => r.id))
// отметка вагонов в расписании - тот же выбор, что в списке
const schedulePick: TimelinePick = {
  // уже в составе — отметка стоит (недоступна)
  checked: (id) => {
    const w = rows.value.find((r) => r.id === id)
    return picked.value.has(id) || (!!w && !!fit(w).busy)
  },
  block: (id) => {
    const w = rows.value.find((r) => r.id === id)
    // отмеченный можно снять всегда
    return w && !picked.value.has(id) ? fit(w).block : ''
  },
  toggle: (id) => {
    const w = rows.value.find((r) => r.id === id)
    if (w) toggle(w)
  },
  // как в списке: невыполнимый (блокеры) — замок; уже в составе — отметка стоит, недоступна
  locked: (id) => {
    const w = rows.value.find((r) => r.id === id)
    if (!w || picked.value.has(id)) return ''
    const f = fit(w)
    return f.busy ? '' : f.locks.map((b) => upperFirst(phraseText(b))).join('\n')
  },
}

// колонки и их ширины — общие с составом поезда (compositionColumns); галочка, номер в поезде и операции перед
// прицепкой — своей колонкой; из расположений — только на момент прицепки
const columns = defineColumns<WagonRow>([
  // галочка, под ней номер в поезде — без заголовка, узкой постоянной ширины
  { ...pickColumn<WagonRow>(CellAttachPick), width: '2rem' },
  wagonColumn<WagonRow>({ cell: CellAttachWagon, sortable: true }),
  { ...locationAtColumn<WagonRow>(CellAttachLocationAt), title: 'Расположение на момент операции' },
  // предварительные шаги и конфликт планов; поле — только ключ колонки
  { field: 'lastFactDt', title: 'Выполнимость', width: 'minmax(7rem, 0.4fr)', cell: CellAttachFeasibility },
])

/** Операции вагона; вагона нет среди загруженных — без операций. */
function planOf(w: WagonRow): AttachPlan {
  return plans.value.get(w.id) ?? attachPlanOf(w, context.value, undefined, null)
}

/**
 * Подходит ли вагон. Уже в этом поезде — замок вместо отметки. Остальные вагоны выбираются; у них блокеры (операции
 * выполнить нельзя) и предупреждения: станция без остановки и что будет мешать планам вагона, если прицепить.
 */
function fit(w: WagonRow): AttachFit {
  if (inTrain.value.has(w.number)) {
    const busy = t('Уже в составе маршрута')
    return { block: busy, warn: '', busy, notes: [], blockers: [], locks: [] }
  }
  const check = checksOf.value.get(w.id)
  const blockers = (check?.blockers ?? []).map(msgPhrase)
  return {
    block: '',
    warn: '',
    busy: '',
    notes: [...(check?.warnings ?? []).map(msgPhrase), ...(notesOf.value.get(w.id) ?? [])],
    blockers,
    locks: blockers,
  }
}

/** Вагону нужна передача фактом, а пользователь её ещё не оформил. */
function transferUnset(w: WagonRow): boolean {
  return planOf(w).transfer !== null && !stepActs.value.has(w.id)
}

/** Проблемы вагона для панели проблем (CouplingFrame). */
function notesOfRow(w: WagonRow): WagonNotes {
  const f = fit(w)
  const plan = planOf(w)
  const res: WagonNotes = {
    wagon: w.id,
    number: w.number,
    // прицепку выполнить нельзя (замок) — конфликтов планов после неё нет: только «Невозможно выполнить»
    notes: f.locks.length > 0 ? [] : f.notes,
    // «Нужны предварительные шаги» — не здесь, а в панели шагов: красной строкой, блокер по-прежнему
    blockers: f.locks,
    // предварительные шаги видны и при блокере: из них понятно, что окно пытается сделать
    steps: plan.lines,
  }
  if (f.busy) res.inTrain = inTrainLines(w)
  // данных шага не хватает — по проверке сервера
  if (checksOf.value.get(w.id)?.stepsUnset)
    res.stepsUnset = transferUnset(w)
      ? 'Оформите передачу: без неё выполнить нельзя'
      : 'Укажите время предварительного шага: без него выполнить нельзя'
  return res
}

/**
 * Вагон уже в составе маршрута рейса окна на момент операции: по участию вагона (факт важнее плана) — с какого времени
 * и до какого, прицепка, которая ввела его в состав (вид, станция, время), и номер в поезде.
 */
function inTrainLines(w: WagonRow): Phrase[] {
  const at = Date.parse(moment.value)
  const covers = (s: { dbeg: string; dend: string | null }) =>
    Date.parse(s.dbeg) <= at && (s.dend === null || Date.parse(s.dend) > at)
  const states = props.card.states.filter((s) => s.wagon === w.id && s.tripRoute === props.tripRoute && covers(s))
  const state = states.find((s) => s.kind === TripRouteWagonKind.FACT) ?? states[0]
  if (!state) return []
  const fact = state.kind === TripRouteWagonKind.FACT
  const lines: Phrase[] = [
    state.dend === null
      ? {
          key: fact ? 'по факту — с {time}' : 'по плану — с {time}',
          params: { time: { bold: formatDateTime(state.dbeg) } },
        }
      : {
          key: fact ? 'по факту — с {time} до {end}' : 'по плану — с {time} до {end}',
          params: { time: { bold: formatDateTime(state.dbeg) }, end: { bold: formatDateTime(state.dend) } },
        },
  ]
  // прицепка, которая ввела вагон в состав: того же слоя, в начале участия
  const attach = props.card.changes.find(
    (c) =>
      c.wagon?.id === w.id &&
      c.tripRoute?.id === props.tripRoute &&
      c.changeType === TripRouteWagonChangeType.ATTACH &&
      c.kind === state.kind &&
      Date.parse(c.dt) === Date.parse(state.dbeg),
  )
  const station = attach?.stopStation ?? attach?.station ?? null
  if (attach && station !== null)
    lines.push({
      key: fact ? 'прицеплен фактом на станции {station} в {time}' : 'прицепка по плану на станции {station} в {time}',
      params: {
        station: { bold: dictManager.getValue('Station', station) },
        time: { bold: formatDateTime(attach.dt) },
      },
    })
  lines.push({ key: 'номер в поезде {num}', params: { num: { bold: String(state.num) } } })
  return lines
}

/** Проблемы вагонов списка — для панели проблем (CouplingFrame). */
const wagonNotes = computed<WagonNotes[]>(() => rows.value.map(notesOfRow))

/** Тело пакетной прицепки по выбору окна для вагонов wagons — для сохранения и проверки проблем. */
function batchBody(wagons: WagonRow[]): AttachBody {
  return attachBody({
    fact: mode.value === 'fact',
    time: moment.value,
    routeStation: fields.value?.routeStation ?? null,
    seq: null,
    comment: '',
    responsibleUsrs: null,
    wagons: wagons.map((w) => w.id),
    steps: wagons.map((w) => planOf(w).steps),
  })
}

/** Запрос мест отцепки вагонов от других маршрутов рейса по выбору окна. */
function problemQuery(wagons: number[]): WagonProblemQuery {
  return {
    tripRoute: props.tripRoute,
    wagons,
    changeType: TripRouteWagonChangeType.ATTACH,
    fact: mode.value === 'fact',
    time: moment.value,
    routeStation: fields.value?.routeStation ?? null,
    plan: null,
  }
}

/** Проблемы отмеченных вагонов, в том числе скрытых фильтром, — для панели проблем. */
const pickedNotes = computed<WagonNotes[]>(() =>
  [...picked.value].map((id) => {
    const row = allRows.value.find((w) => w.id === id)
    return row ? notesOfRow(row) : { wagon: id, number: '', notes: [], blockers: [] }
  }),
)

function toggle(w: WagonRow) {
  // отметить можно только подходящий вагон, снять отметку — всегда
  if (!picked.value.has(w.id) && (fit(w).block || fit(w).locks.length > 0)) return
  const next = new Set(picked.value)
  if (next.has(w.id)) next.delete(w.id)
  else next.add(w.id)
  picked.value = next
  // отметка вагона — ввод: убирает ошибку диалога
  error.value = null
}

/** Номера состава на момент прицепки: факт — текущего, план — ожидаемого. */
const compositionNums = computed(() =>
  (mode.value === 'fact'
    ? currentComposition(props.card, props.tripRoute)
    : expectedAt(props.card, props.tripRoute, moment.value)
  ).map((m) => m.state.num),
)
/** Номера, заданные карандашом, по id вагона. */
const chosenNums = shallowRef(new Map<number, number>())
/** Позиция в составе, с которой встают отмеченные вагоны. */
const attachPos = computed(() =>
  Math.min(fields.value?.state.seq ?? Number.MAX_SAFE_INTEGER, compositionNums.value.length + 1),
)
/** Номера отмеченных вагонов — по порядку отметки, как их прицепят. */
const pickedNums = computed(() => {
  const chosen = new Map([...chosenNums.value].filter(([id]) => picked.value.has(id)))
  return attachNums(compositionNums.value, [...picked.value], chosen, attachPos.value)
})
/** Занятые номера: в составе или у двух отмеченных вагонов. */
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
  planOf,
  numOf: (w) => pickedNums.value.get(w.id),
  setNum,
  isBusyNum: (w) => busyNums.value.has(pickedNums.value.get(w.id)!),
})

/** Номера в поезде всех отмеченных вагонов — диалогом; применённые заменяют заданные. */
async function editNums() {
  const byId = new Map(allRows.value.map((r) => [r.id, r]))
  const rows = [...picked.value].map((id) => byId.get(id)).filter((r): r is WagonRow => r !== undefined)
  const chosen = await openDialog<Map<number, number>>(AttachNumsDialog, {
    rows,
    used: compositionNums.value,
    chosen: new Map([...chosenNums.value].filter(([id]) => picked.value.has(id))),
    pos: attachPos.value,
  })
  if (!chosen) return
  chosenNums.value = new Map(chosen)
  error.value = null
}

/** Вагоны, которые подобрал сервер последней загрузкой, — id. */
let listedIds = new Set<number>()
/** Вагоны подбора до смены времени; null — время не меняли или вместе с ним сменили фильтр. */
let listedBefore: Set<number> | null = null
watch(moment, () => (listedBefore ??= listedIds))
// фильтр сменили раньше, чем загрузился список на новое время: исчезнувшие и скрытые фильтром не различить — остаются
watch([filter, routeOnly], () => (listedBefore = null), { deep: true })

/** Вагоны, которых на новое время в подборе нет: сбросить отметку, номер, время шагов и передачу. */
function dropGone(listed: Set<number>) {
  const before = listedBefore
  listedBefore = null
  listedIds = listed
  if (!before) return
  const gone = (id: number) => before.has(id) && !listed.has(id)
  if (![...picked.value].some(gone)) return
  const rest = <T,>(map: ReadonlyMap<number, T>) => new Map([...map].filter(([id]) => !gone(id)))
  picked.value = new Set([...picked.value].filter((id) => !gone(id)))
  chosenNums.value = rest(chosenNums.value)
  stepTimes.value = rest(stepTimes.value)
  stepActs.value = rest(stepActs.value)
}

let loadSeq = 0
async function load() {
  const seq = ++loadSeq
  loadError.value = null
  try {
    await busy.run(async () => {
      // расположение на момент операции — по планам: у прицепки планом и у факта позже текущего времени (такой факт
      // невозможен, но где вагон будет по планам, видно — и видно, что его не будет на станции)
      const plan = mode.value === 'plan' || Date.parse(moment.value) > Date.now()
      const list = await fetchWagons(
        wagonQuery({
          ...filter,
          states: ATTACH_STATES,
          at: moment.value,
          plan,
          route: routeOnly.value.length > 0 ? routeId.value : null,
          tripRoute: props.tripRoute,
        }),
        sort.value,
      )
      // отмеченные вагоны, скрытые фильтром, — по id: их операции уйдут на сервер вместе с остальными
      const listed = new Set(list.map((w) => w.id))
      if (seq !== loadSeq) return
      dropGone(listed)
      const missing = [...picked.value].filter((id) => !listed.has(id))
      const hidden =
        missing.length === 0
          ? []
          : await fetchWagons(
              {
                number: '',
                ids: missing,
                station: null,
                trip: null,
                locationKinds: [],
                states: [],
                classes: [],
                at: moment.value,
                plan,
              },
              null,
            )
      const ids = [...list, ...hidden].map((w) => w.id)
      const [busyList, detaches] = await Promise.all([
        fetchWagonBusy(ids, moment.value),
        fetchAttachDetaches(problemQuery(ids)),
      ])
      if (seq !== loadSeq) return
      detachOf.value = new Map(detaches.map((d) => [d.wagon.id, d]))
      // фильтр не задан — отмеченные вагоны, которых нет в подборе (найдены поиском), видны в конце списка
      const shown = !filtered.value
      rows.value = shown ? [...list, ...hidden] : list
      hiddenRows.value = shown ? [] : hidden
      inTrain.value = new Set(busyList.filter((b) => b.tripRoute.id === props.tripRoute).map((b) => b.number))
      // проверка сервера — по тем же операциям, что уйдут при сохранении; вагонам уже в составе она не нужна
      const problems = await fetchAttachProblems(
        props.tripRoute,
        batchBody(allRows.value.filter((w) => !inTrain.value.has(w.number))),
      )
      if (seq !== loadSeq) return
      applyPreview(problems)
    })
  } catch (e) {
    if (seq !== loadSeq) return
    rows.value = []
    hiddenRows.value = []
    loadError.value = shownError(e)
  }
}

/** Проверку сервера — в окно: блокеры и предупреждения вагонов, конфликты планов после прицепки. */
function applyPreview(preview: AttachPreview) {
  const byWagon = new Map<number, Phrase[]>()
  for (const row of preview.problems)
    for (const p of row.problems)
      byWagon.set(p.wagon.id, [...(byWagon.get(p.wagon.id) ?? []), planProblemPhrase(row, p, false)])
  notesOf.value = byWagon
  checksOf.value = new Map(preview.wagons.map((c) => [c.wagon, c]))
}

/** Повторить проверку сервера: заданное пользователем время шагов и передачи меняют операции. */
let checkSeq = 0
async function recheck() {
  const seq = ++checkSeq
  try {
    const preview = await fetchAttachProblems(
      props.tripRoute,
      batchBody(allRows.value.filter((w) => !inTrain.value.has(w.number))),
    )
    if (seq === checkSeq) applyPreview(preview)
  } catch (e) {
    if (seq === checkSeq) loadError.value = shownError(e)
  }
}
/** Отмеченные вагоны с введёнными данными шагов: отметка и её снятие меняют операции вагона. */
const pickedInputs = computed(() =>
  [...new Set([...stepTimes.value.keys(), ...stepActs.value.keys()])].filter((id) => picked.value.has(id)).join(),
)
watch([stepTimes, stepActs, pickedInputs], () => void recheck())

watch([filter, sort, moment, mode, targetStation, routeId, routeOnly, () => fields.value?.routeStation], load, {
  deep: true,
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
  // блокер — операцию выполнить нельзя: не отправлять
  for (const id of picked.value) {
    const row = allRows.value.find((w) => w.id === id)
    const first = row ? fit(row).blockers[0] : undefined
    if (row && fit(row).busy) {
      error.value = formError(t('Вагон {number}: {reason}', { number: row.number, reason: fit(row).busy }))
      return
    }
    if (row && checksOf.value.get(id)?.stepsUnset) {
      error.value = formError(
        transferUnset(row)
          ? t('Вагон {number}: оформите передачу', { number: row.number })
          : t('Вагон {number}: укажите время предварительного шага', { number: row.number }),
      )
      return
    }
    if (row && first) {
      error.value = formError(
        t('Вагон {number}: {reason}', { number: row.number, reason: upperFirst(phraseText(first)) }),
      )
      return
    }
  }
  error.value = null
  running.value = true
  try {
    const wagons = [...picked.value]
    const nums = wagons.map((id) => pickedNums.value.get(id)!)
    const steps = wagons.map((id) => {
      const row = allRows.value.find((w) => w.id === id)
      return row ? planOf(row).steps : []
    })
    emit('done', await props.submit({ ...choice, wagons, nums, steps, responsibleUsrs: responsible.usrs() }))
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
