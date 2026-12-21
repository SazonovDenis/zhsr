<template>
  <section class="train-moment">
    <GroupTitle>
      <span>{{ title }}</span>
      <StatusBadge :tone="plan ? 'wait' : 'ok'">{{
        momentBadgeText(plan, moment ?? new Date().toISOString())
      }}</StatusBadge>
      <WagonTypeCounts :types="after.map((m) => m.wagon.wagonType)" class="train-moment__count" />
    </GroupTitle>

    <ErrorBox v-if="equipError" :error="equipError" :retry="loadEquip" />
    <ErrorBox v-if="requestsError" :error="requestsError" :retry="loadRequests" />
    <ErrorBox v-if="stateError" :error="stateError" :retry="loadState" />

    <DataTable
      :columns="columns"
      :rows="rows"
      row-key="key"
      :selected="picked"
      :muted="isGhost"
      :loading="stateLoading"
      :row-menu="withMenu ? rowMenu : null"
      empty="В поезде нет вагонов"
      class="train-moment__table"
      @update:selected="pick"
    />
  </section>
</template>

<script setup lang="ts">
import { computed, provide, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import type { CheckListShortage } from '@/api/checks'
import { CheckTemplateCode, fetchCheckShortages } from '@/api/checks'
import type { WagonRequestCount } from '@/api/requests'
import { fetchOpenRequestCounts } from '@/api/requests'
import type {
  TripComposition,
  CompositionChange,
  CompositionMoment,
  CompositionMomentWagon,
  CompositionWagon,
} from '@/api/composition'
import { fetchCompositionMoment } from '@/api/composition'
import { t } from '@/boot/i18n'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import StatusBadge from '@/shared/components/StatusBadge.vue'
import WagonTypeCounts from '@/shared/components/WagonTypeCounts.vue'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import DataTable from '@/shared/components/table/DataTable.vue'
import { actionsMenu } from '@/shared/components/table/rowMenu'
import type { RowAction } from '@/shared/components/table/rowMenu'
import { defineColumns } from '@/shared/components/table/types'
import { ReadinessLevel } from '@/shared/constants/ReadinessLevel'
import { WagonProblemType } from '@/shared/constants/WagonProblemType'
import { PROBLEM_ICONS, ReadinessIcon } from '@/shared/trips/readinessIcons'
import { CrewDuty, LocationType, RoleType, TripStatus } from '@/shared/constants/systemDicts'
import type { ShownError } from '@/shared/errors'
import { notifyError, shownError } from '@/shared/errors'
import { isoDateTime } from '@/shared/format'
import { equipReason } from '@/shared/checks/rights'
import { placeText } from '@/shared/wagonPlace'
import type { UserRef } from '@/api/requests'
import type { JournalMark, MomentWagon } from '@/shared/trains/trainJournal'
import {
  changeActions,
  changeKey,
  changeKindText,
  compositionAfter,
  compositionAt,
  currentComposition,
  expectedAt,
  isFact,
  isSeq,
  isWaiting,
  journalOf,
  momentBadgeText,
  movedBySeq,
  planMoment,
} from '@/shared/trains/trainJournal'
import { TripRouteWagonKind } from '@/shared/constants/TripRouteWagonChange'
import { currentUser, hasRole, isMe } from '@/shared/user'
import TripResponsiblesDialog from '../trips/TripResponsiblesDialog.vue'
import { departureIssues } from '@/shared/trains/departurePlans'
import type { GhostPlace, WagonMark } from '@/shared/trains/tripWagonMarks'
import { anchorOf, placeGhosts, tripWagonMarks } from '@/shared/trains/tripWagonMarks'
import { dictManager } from '@/shared/dict/DictManager'
import { crewDutyText } from '@/shared/wagons/responsible'
import { openDialog } from '@/shared/components/dialog/openDialog'
import UserViewDialog from '@/shared/components/dialog/UserViewDialog.vue'
import { crewNorm } from '@/shared/trips/crewNorm'
import CellMomentPlans from './cells/CellMomentPlans.vue'
import CellMomentState from './cells/CellMomentState.vue'
import { locationColumn, stateColumn, wagonColumn } from '../wagons/compositionColumns'
import { stationSection } from '@/shared/section'
import { sectionOfPlace } from '@/shared/transferPlace'
import CellWagonReadiness from './cells/CellWagonReadiness.vue'
import type { MomentWagonDetails, ReadinessEntry, TripMoment } from './tripMoment'
import { MOMENT_PLANS, TRIP_READINESS } from './tripMoment'
import type { ReadinessSource, ReadinessWagon } from './wagonReadiness'
import { wagonReadiness } from './wagonReadiness'

/** Строка состава на момент: вагон поезда; расположение, состояние и ответственные — на момент состава. */
interface MomentRow extends Omit<CompositionWagon, 'wagonStatusType' | 'dbegStatus'> {
  key: number
  /** номер вагона в поезде; null — вагона в составе нет */
  num: number | null
  wagonStatusType: number | null
  dbegStatus: string | null
  /** момент состава, мс; null — сейчас */
  momentAt: number | null
  /** вагона нет в составе на момент */
  ghost: boolean
  /** пометки о прицепках и отцепках рейса — в режиме «С прошлым и будущим» */
  marks: WagonMark[]
  /** ожидающие планы вагона после момента */
  plans: CompositionChange[]
  /** выбранная запись журнала (changeKey): её план в ячейке выделен */
  selectedPlan: string | null
  /** выбранный на экране рейс */
  selectedTrip: number | null
}

/**
 * Состав поезда на момент (Ф-ПОЕ-02): без выбранной записи журнала — текущий состав по факту, а при выбранном рейсе —
 * состав на отправление рейса (до отправления — ожидаемый по плану, после — по факту); запись факта — состав по факту
 * после неё; запись плана — ожидаемый состав после неё. В режиме «Только настоящее» (по умолчанию) показан строго
 * состав на момент, и все данные строки —
 * расположение, состояние, ответственные и готовность — на тот же момент (GET /trains/{id}/moment). Единственное
 * исключение — на отправлении отправленного рейса бледной строкой без позиции показан вагон, который по плану должен
 * был уйти с рейсом, но не был прицеплен к отправке. Режим «С прошлым и будущим» (при выбранном рейсе) добавляет
 * пометки о прицепках и отцепках рейса под номером вагона и бледные строки без позиции: отцепленные раньше и ожидающие
 * прицепки — на своих местах среди вагонов состава (tripWagonMarks).
 *
 * Выбран рейс — колонка «На момент отправки» (на других записях «На выбранный момент»), в ней только плашки; пояснения
 * и ссылки неготовностей выделенного вагона и его планы уходят событием details в панель поезда. Пункты: норма проводников по составу,
 * ответственным и категориям на момент и ссылка «Назначить»; опись экипировки не позже момента; на отправлении
 * неотправленного рейса — ещё прогноз неготовностей по планам (на другой станции, нужна передача на станцию со ссылкой
 * «Оформить передачу», в другом поезде); на отправлении отправленного — невыполненные и выполненные с опозданием планы.
 * Колонка «Запланировано на рейс» — планы рейса, не выполненные к моменту; рейс не выбран — «Запланировано»: ожидающие
 * планы вагона после момента, в режиме журнала «Настоящее». Колонка «Вагон» — номер, тип и модель. В режиме журнала
 * «Настоящее» — меню вагона «Отцепить вагон» и под чертой действия с ожидающим планом вагона; в режиме «Прошлое» меню — только у текущего состава. Вагон, которого
 * касается запись, выделен. Справочники Station, Depot, Yard, LocationKind, WagonType, WagonModel готовит страница.
 *
 * @prop card        поезд
 * @prop selected    выбранная запись журнала (changeKey); null — сейчас
 * @prop future      журнал в режиме «Настоящее»
 * @prop coupleReason почему не прицепить и не отцепить; пусто — можно
 * @prop trip        выбранный рейс поезда; null — рейс не выбран
 * @prop now         при выбранном рейсе показан текущий состав
 * @prop mark        выбранная отметка рейса в журнале: состав на её момент (факт — по факту, план — ожидаемый); null —
 *                   не выбрана
 */
const props = withDefaults(
  defineProps<{
    card: TripComposition
    selected: string | null
    future: boolean
    coupleReason: string
    /** «Только настоящее» или «С прошлым и будущим» */
    mode: 'moment' | 'all'
    trip?: TripMoment | null
    now?: boolean
    mark?: JournalMark | null
  }>(),
  { trip: null, mark: null, now: false },
)
const emit = defineEmits<{
  detach: [wagon: CompositionWagon, factAllowed: boolean, plan: boolean, at: string | null]
  select: [key: string]
  'pick-trip': [id: number]
  /** ответственные за вагон рейса изменены */
  'crew-changed': []
  /** выделенный вагон для панели поезда; null — вагон не выделен или показывать нечего */
  details: [value: MomentWagonDetails | null]
  /** действия с ожидающим планом из меню вагона — как в журнале */
  mark: [change: CompositionChange]
  cancel: [change: CompositionChange]
  edit: [change: CompositionChange]
}>()
provide(MOMENT_PLANS, { select: (key) => emit('select', key), pickTrip: (id) => emit('pick-trip', id) })

const change = computed<CompositionChange | null>(
  () => props.card.changes.find((c) => changeKey(c) === props.selected) ?? null,
)
/** Показан состав на момент отметки рейса: отметка выбрана, запись журнала — нет. */
const atMark = computed(() => !change.value && !!props.mark)
/** Показан состав на отправление выбранного рейса: рейс выбран, запись журнала и отметка — нет. */
const atTrip = computed(() => !change.value && !props.mark && !props.now && !!props.trip)
const plan = computed(() => {
  if (change.value) return isWaiting(change.value)
  if (atMark.value) return !props.mark!.fact
  return atTrip.value && !props.trip!.fact
})
/** Момент состава, ISO: у факта — его время, у плана — время применения (не раньше последнего факта). */
const moment = computed(() => {
  const c = change.value
  if (!c) return props.mark ? props.mark.dt : atTrip.value ? props.trip!.at : null
  return isFact(c) ? c.dt : planMoment(props.card, c)
})

const after = computed<MomentWagon[]>(() => {
  if (change.value) return compositionAfter(props.card, change.value)
  const mark = props.mark
  if (mark)
    return mark.fact
      ? compositionAt(props.card, mark.tripRoute.id, TripRouteWagonKind.FACT, mark.dt)
      : expectedAt(props.card, mark.tripRoute.id, mark.dt)
  const trip = props.trip
  if (!trip) return []
  if (!atTrip.value) return currentComposition(props.card, trip.id)
  return trip.fact
    ? compositionAt(props.card, trip.id, TripRouteWagonKind.FACT, trip.at)
    : expectedAt(props.card, trip.id, trip.at)
})

const title = computed(() => {
  const c = change.value
  if (!c && props.mark)
    return t(
      props.mark.kind === 'departure'
        ? 'Состав на момент отправления маршрута {trip}'
        : 'Состав на момент прибытия маршрута {trip}',
      { trip: props.mark.tripRoute.routeNumber },
    )
  if (atTrip.value) return t('Состав на момент отправления маршрута {trip}', { trip: props.trip!.number })
  if (!c) return t('Состав маршрута {trip} сейчас', { trip: props.trip?.number ?? '' })
  if (isSeq(c)) return t('Состав после записи: {what}', { what: changeKindText(c).toLowerCase() })
  return t('Состав после записи: {what} {number}', { what: changeKindText(c).toLowerCase(), number: c.wagon!.number })
})

/** Рейс не выбран — ожидающие планы после момента: после выбранного плана в порядке журнала; у текущего состава — все. */
const plansAfter = computed<CompositionChange[]>(() => {
  const plans = journalOf(props.card).plans
  if (atMark.value) {
    const at = new Date(moment.value!).getTime()
    return plans.filter((c) => new Date(planMoment(props.card, c)).getTime() > at)
  }
  if (!plan.value) return plans
  return plans.slice(plans.findIndex((c) => changeKey(c) === props.selected) + 1)
})

/** Выбран рейс и показан состав на его отправление: рейсом по умолчанию или отметкой отправления в журнале. */
const atDeparture = computed(() => {
  if (!props.trip) return false
  if (atTrip.value) return true
  return atMark.value && props.mark!.kind === 'departure' && props.mark!.tripRoute.id === props.trip.id
})
/** Состав на отправление неотправленного рейса: только на нём — прогноз неготовностей по планам. */
const forecast = computed(() => atDeparture.value && props.trip!.tripStatusType === TripStatus.PLANNED)

/** Невыполненные к отправке планы — на отправлении отправленного рейса. */
const issues = computed(() => {
  const trip = props.trip
  if (!atDeparture.value || !trip?.fact) return []
  return departureIssues(props.card, {
    id: trip.id,
    routeNumber: trip.number,
    departedDt: trip.at,
    plannedDt: trip.plannedDt,
    departureRouteStation: trip.departureRouteStation,
  })
})

const presentIds = computed(() => after.value.map((m) => m.wagon.wagon))

/** Пометки о прицепках и отцепках рейса и вагоны вне состава; режим выключен или рейс не выбран — null. */
const past = computed(() => {
  if (props.mode !== 'all' || !props.trip) return null
  return tripWagonMarks(props.card, props.trip.id, {
    at: moment.value ? Date.parse(moment.value) : Date.now(),
    planView: plan.value,
    present: presentIds.value,
  })
})

/**
 * Вагоны вне состава: в режиме «С прошлым и будущим» — отцепленные и ожидающие прицепки; всегда — не прицепленные к
 * отправке. Место не прицепленного — по позиции его прицепки в составе на отправление, в обоих режимах одно и то же.
 */
const ghosts = computed<GhostPlace[]>(() => {
  const present = new Set(presentIds.value)
  const res = new Map<number, GhostPlace>((past.value?.ghosts ?? []).map((g) => [g.wagon, g]))
  for (const x of issues.value) {
    if (!x.attach || present.has(x.wagon)) continue
    const index = x.seq === null ? presentIds.value.length : x.seq - 1
    res.set(x.wagon, {
      wagon: x.wagon,
      anchor: anchorOf(presentIds.value, index, present),
      group: 1,
      time: x.time,
      index,
    })
  }
  return [...res.values()]
})

/** Строки таблицы по порядку: вагоны состава и вагоны вне состава на своих местах. */
const lines = computed(() => placeGhosts(presentIds.value, ghosts.value))

const ids = computed(() => lines.value.map((x) => x.wagon))

// данные вагонов на момент состава; key — для какого момента и вагонов они получены
const state = shallowRef<(CompositionMoment & { key: string }) | null>(null)
const stateError = shallowRef<ShownError | null>(null)
const stateLoading = ref(false)
/** Что нужно загрузить; пусто — состав «сейчас» (данные вагонов уже в поезде) или вагонов нет. */
const stateKey = computed(() =>
  moment.value && ids.value.length
    ? `${moment.value} ${plan.value} ${change.value?.tripRoute?.id ?? props.mark?.tripRoute.id ?? props.trip?.id ?? ''} ${ids.value.join(',')}`
    : '',
)

async function loadState() {
  const key = stateKey.value
  stateError.value = null
  // данные другого момента не показываются и на время загрузки
  if (state.value?.key !== key) state.value = null
  if (!key) {
    stateLoading.value = false
    return
  }
  stateLoading.value = true
  try {
    // время — строкой сервера, без пересборки: с долями секунды запись, начатая этим моментом, уже действует
    const tripRoute = change.value?.tripRoute?.id ?? props.mark?.tripRoute.id ?? props.trip!.id
    const data = await fetchCompositionMoment(tripRoute, moment.value!, plan.value, ids.value)
    if (stateKey.value === key) state.value = { ...data, key }
  } catch (e) {
    if (stateKey.value === key) stateError.value = shownError(e)
  } finally {
    if (stateKey.value === key) stateLoading.value = false
  }
}
// поезд и рейс перечитаны — данные на момент могли измениться и без смены момента
watch([stateKey, () => props.card, () => props.trip], loadState, { immediate: true })

/** Планы после момента для колонки с вагонами, которых они касаются: у порядка и нумерации — кто меняет позицию или номер. */
const plansWagons = computed(() => {
  const wagonsOf = (c: CompositionChange) => (c.wagon ? new Set([c.wagon.id]) : movedBySeq(props.card, c))
  const trip = props.trip
  if (!trip) return plansAfter.value.map((c) => ({ c, wagons: wagonsOf(c) }))
  // выбран рейс — планы этого рейса, не выполненные к моменту; на отправлении отправленного рейса — все ожидающие
  const at = moment.value ? Date.parse(moment.value) : Date.now()
  const all = atDeparture.value && trip.fact
  const waiting = journalOf(props.card)
    .plans.filter((c) => c.tripRoute?.id === trip.id && (all || Date.parse(planMoment(props.card, c)) > at))
    .map((c) => ({ c, wagons: wagonsOf(c) }))
  // выполненные позже момента — по факту, со временем плана
  const done = journalOf(props.card)
    .facts.filter((c) => c.tripRoute?.id === trip.id && c.tripRouteWagonChangePlan !== null && Date.parse(c.dt) > at)
    .map((c) => ({ c: { ...c, dt: c.planDt ?? c.dt }, wagons: wagonsOf(c) }))
  return [...done, ...waiting].sort((a, b) => Date.parse(a.c.dt) - Date.parse(b.c.dt))
})

/** Планы вагона после момента. */
function plansOf(wagon: number): CompositionChange[] {
  return plansWagons.value.filter((x) => x.wagons.has(wagon)).map((x) => x.c)
}

const withPlans = computed(() => !!props.trip || props.future)

const rows = computed<MomentRow[]>(() => {
  if (stateKey.value && state.value?.key !== stateKey.value) return []
  const states = new Map<number, CompositionMomentWagon>(state.value?.wagons.map((w) => [w.wagon, w]) ?? [])
  const wagons = new Map(props.card.compositionWagons.map((w) => [w.wagon, w]))
  const inside = new Map(after.value.map((m) => [m.wagon.wagon, m]))
  return lines.value.flatMap(({ wagon: id, ghost }) => {
    const member = inside.get(id)
    const wagon = member?.wagon ?? wagons.get(id)
    if (!wagon) return []
    return [
      {
        ...wagon,
        ...states.get(id),
        key: id,
        num: member?.state.num ?? null,
        momentAt: moment.value ? Date.parse(moment.value) : null,
        ghost,
        marks: past.value?.marks.get(id) ?? [],
        plans: withPlans.value ? plansOf(id) : [],
        selectedPlan: props.selected,
        selectedTrip: props.trip?.id ?? null,
      },
    ]
  })
})

const isGhost = (r: MomentRow) => r.ghost

/** Норма проводников по составу и ответственным на момент. */
const norm = computed(() => {
  const trip = props.trip
  if (!trip) return []
  const present = rows.value.filter((r) => !r.ghost)
  const seniors = moment.value ? new Set(state.value?.seniors ?? []) : null
  return crewNorm({
    wagons: present.map((r) => ({ number: r.number, riding: true, passenger: r.passenger, wagonType: r.wagonType })),
    crew: trip.crew.map((m) => ({
      ...m,
      senior: seniors ? seniors.has(m.usr.id) : m.senior,
      wagons: present.filter((r) => r.responsibleUsrs.some((u) => u.id === m.usr.id)).map((r) => r.number),
    })),
  }).wagons
})

/** Невыполненные к отправке планы вагона; у не прицепленного — ещё где он был на момент отправления. */
function departureEntries(wagon: number): ReadinessEntry[] {
  const own = issues.value.filter((x) => x.wagon === wagon)
  const res: ReadinessEntry[] = own.map((x) => ({
    title: x.text,
    icon: ReadinessIcon.PLAN_PENDING,
    level: ReadinessLevel.PROBLEM,
    lines: x.details,
    links: [],
  }))
  const r = rows.value.find((x) => x.wagon === wagon)
  if (r?.ghost && own.length && r.locationType !== null && r.locationType !== LocationType.TRIP) {
    const onDeparture = r.locationType === LocationType.STATION && r.station === props.trip!.departureStation
    const elsewhere = !onDeparture
    // другой участок - нужен рейс, другое место своего участка - передача; обе мешают отправлению (красная)
    const section = sectionOfPlace(r.locationType, r.place)
    const otherSection = elsewhere && (section === null || section !== stationSection(props.trip!.departureStation))
    const onStation = r.locationType === LocationType.STATION
    if (elsewhere)
      res.push({
        title: otherSection
          ? t('В другом участке')
          : onStation
            ? t('На другой станции')
            : t('Нужна передача на станцию'),
        icon: PROBLEM_ICONS[
          otherSection ? WagonProblemType.SECTION : onStation ? WagonProblemType.STATION : WagonProblemType.YARD
        ],
        level: ReadinessLevel.CRITICAL,
        lines: [
          t('На момент отправления: {place} • {kind}', {
            place: placeText(r.locationType, r.place),
            kind: dictManager.getValue('LocationKind', r.locationType),
          }),
          t('Рейс отправился со станции {station}', {
            station: dictManager.getValue('Station', props.trip!.departureStation),
          }),
        ],
        links: [],
      })
  }
  return res
}

/**
 * Выделенный вагон (wagon.id): выбранный в таблице; выбор записи прицепки или отцепки выделяет её вагон. Выбор
 * не снимается повторным щелчком. Вагон хранится в адресе страницы (?wagon=), поэтому после возврата из окон
 * «Чек-листы» и «Передача вагонов» выделен тот же вагон.
 */
const route = useRoute()
const picked = ref<number | null>(route.query.wagon ? Number(route.query.wagon) : null)
watch(picked, (wagon) => {
  const query = { ...route.query }
  if (wagon === null) delete query.wagon
  else query.wagon = String(wagon)
  void router.replace({ query })
})
watch(
  () => change.value?.wagon?.id ?? null,
  (wagon) => {
    if (wagon !== null) picked.value = wagon
  },
  { immediate: true },
)
function pick(key: string | number | null) {
  // пока строки загружаются, таблица снимает выбор сама — вагон остаётся выделенным
  if (key === null && !rows.value.length) return
  picked.value = typeof key === 'number' ? key : null
}

/** Колонка «Готовность»: всегда, когда выбран рейс, — при любом показанном моменте состава. */
const withReadiness = computed(() => !!props.trip)

const columns = computed(() => [
  // «Вагон», «Расположение», «Состояние» — общие с экранами прицепки и отцепки (compositionColumns)
  wagonColumn<MomentRow>(),
  locationColumn<MomentRow>(),
  // состояние — со сроком до момента состава, а не до сейчас
  stateColumn<MomentRow>({ cell: CellMomentState }),
  ...(withReadiness.value
    ? defineColumns<MomentRow>([
        {
          field: 'key',
          title: atDeparture.value ? 'На момент отправки' : 'На выбранный момент',
          width: 'minmax(9rem, 1.1fr)',
          cell: CellWagonReadiness,
        },
      ])
    : []),
  ...(withPlans.value
    ? defineColumns<MomentRow>([
        {
          field: 'plans',
          title: props.trip ? 'Запланировано на маршрут' : 'Запланировано',
          width: 'minmax(12rem, 1.4fr)',
          cell: CellMomentPlans,
        },
      ])
    : []),
])

// передачу на станцию оформляют мастер депо, приёмщик и администратор
const router = useRouter()
const currentOf = (w: ReadinessWagon): ReadinessWagon =>
  props.card.compositionWagons.find((x) => x.wagon === w.wagon) ?? w
const transfer: ReadinessSource['transfer'] = {
  // расположение проверяется только на отправлении неотправленного рейса; без остановок у маршрута проверки нет
  inPlace: (w) =>
    forecast.value &&
    props.trip!.departureStation !== null &&
    !props.trip!.problems.some((p) => p.wagon.id === w.wagon && p.wagonProblemType !== WagonProblemType.TAKEN),
  problems: (w) => (forecast.value ? props.trip!.problems.filter((p) => p.wagon.id === w.wagon) : []),
  // передачу оформляют сейчас: по текущему расположению вагона, а не по расположению на момент состава
  reason: (row) => {
    const w = currentOf(row)
    if (![RoleType.ADMIN, RoleType.MASTER, RoleType.RECEIVER].some((r) => hasRole(currentUser.value, r)))
      return t('Передачу оформляет мастер депо или приёмщик')
    if (w.locationType === LocationType.DEPOT || w.locationType === LocationType.YARD) return ''
    return t('Передать на станцию можно только из депо или парка отстоя')
  },
  open: (row) => {
    const w = currentOf(row)
    void router.push({
      name: 'transfer',
      query: {
        from: w.locationType === LocationType.DEPOT ? `d${w.place}` : `y${w.place}`,
        to: `s${props.trip!.departureStation}`,
        only: w.number,
      },
    })
  },
}

// описи вагонов состава для колонки «Готовность»; null — ещё не загружены
const equipLists = shallowRef<CheckListShortage[] | null>(null)
const equipError = ref<ShownError | null>(null)
/** Вагоны, описи которых нужны, через запятую; пусто — колонки «Готовность» нет или состав пуст. */
const equipWagons = computed(() => (withReadiness.value ? after.value.map((m) => m.wagon.wagon).join(',') : ''))
/** Описи — не позже этого момента; null — последние: «сейчас» и отправление неотправленного рейса. */
const equipAt = computed(() => (forecast.value ? null : moment.value))

async function loadEquip() {
  const key = equipWagons.value
  const at = equipAt.value
  equipError.value = null
  equipLists.value = null
  if (!key) return
  try {
    const lists = await fetchCheckShortages(key.split(',').map(Number), at)
    if (equipWagons.value === key && equipAt.value === at) equipLists.value = lists
  } catch (e) {
    if (equipWagons.value === key && equipAt.value === at) equipError.value = shownError(e)
  }
}
watch([equipWagons, equipAt], loadEquip, { immediate: true })

// незакрытые заявки вагонов состава для колонки «Готовность»: текущие, на момент состава не зависят; null — ещё не
// загружены
const requestCounts = shallowRef<Map<number, WagonRequestCount> | null>(null)
const requestsError = ref<ShownError | null>(null)

async function loadRequests() {
  const key = equipWagons.value
  requestsError.value = null
  requestCounts.value = null
  if (!key) return
  try {
    const counts = await fetchOpenRequestCounts(key.split(',').map(Number))
    if (equipWagons.value === key) requestCounts.value = new Map(counts.map((c) => [c.wagon, c]))
  } catch (e) {
    if (equipWagons.value === key) requestsError.value = shownError(e)
  }
}
watch(equipWagons, loadRequests, { immediate: true })

const requests: ReadinessSource['requests'] = {
  counts: (wagon) => {
    if (!requestCounts.value) return null
    const c = requestCounts.value.get(wagon)
    return { open: c?.openCount ?? 0, critical: c?.criticalCount ?? 0 }
  },
  // раздел «Заявки»: номер вагона в поиске по тексту, незакрытые заявки; у ссылки «критические» — только критические
  open: (w, critical) =>
    void router.push({
      name: 'requests',
      query: { unclosed: w.number, ...(critical ? { critical: '1' } : {}) },
    }),
}

const equip: ReadinessSource['equip'] = {
  lists: (wagon) => equipLists.value?.filter((l) => l.wagon.id === wagon) ?? null,
  // раздел «Чек-листы и описи»: поиск по номеру вагона, период — день описи, опись выбрана
  open: (list, number) => {
    const day = isoDateTime(new Date(list.createdDt)).slice(0, 10)
    void router.push({
      name: 'checks',
      query: { query: number, from: day, to: day, code: CheckTemplateCode.EQUIPMENT, id: String(list.id) },
    })
  },
  createReason: () => equipReason(),
  // новая опись с уже выбранным вагоном
  create: (w) =>
    void router.push({
      name: 'check-new',
      query: {
        code: CheckTemplateCode.EQUIPMENT,
        wagon: String(w.wagon),
        number: w.number,
        wagonType: String(w.wagonType),
      },
    }),
}

/**
 * Ответственные за вагон — тот же диалог «Ответственные за вагоны», что в списке рейсов (план или факт, на рейс или
 * после рейса, время), открытый на этом вагоне.
 */
async function assignConductors(w: ReadinessWagon) {
  try {
    await dictManager.prepareDicts('WagonType', 'CrewDuty')
    const saved = await openDialog<boolean>(TripResponsiblesDialog, { tripId: props.trip!.id, wagon: w.wagon })
    if (saved) emit('crew-changed')
  } catch (e) {
    notifyError(e)
  }
}
/** Ответственные за вагон и остальная бригада рейса с их вагонами на момент состава — окно только для чтения. */
async function viewConductors(w: ReadinessWagon) {
  try {
    await dictManager.prepareDict('CrewDuty')
    // у сотрудника может быть несколько должностей в рейсе: все, через запятую
    const dutiesOf = (id: number) =>
      props
        .trip!.crew.filter((m) => m.usr.id === id)
        .map((m) => crewDutyText(m.crewDutyType, m.senior))
        .join(', ')
    const usrs = rows.value.find((r) => r.wagon === w.wagon)?.responsibleUsrs ?? []
    const rowOf = (u: UserRef) => {
      const numbers = rows.value.filter((r) => !r.ghost && r.responsibleUsrs.some((x) => x.id === u.id))
      return {
        id: u.id,
        name: u.name,
        me: isMe(u),
        duty: dutiesOf(u.id),
        place: numbers.length
          ? t('вагоны: {wagons}', { wagons: numbers.map((r) => r.number).join(', ') })
          : t('без вагона'),
      }
    }
    await openDialog(UserViewDialog, {
      title: t('Ответственные за вагон {n}', { n: w.number }),
      users: usrs.map(rowOf),
      others: props
        .trip!.crew.filter(
          (m, i, all) => !usrs.some((u) => u.id === m.usr.id) && all.findIndex((x) => x.usr.id === m.usr.id) === i,
        )
        .map((m) => rowOf(m.usr)),
      othersTitle: 'Остальные в бригаде рейса',
    })
  } catch (e) {
    notifyError(e)
  }
}
const conductors: ReadinessSource['conductors'] = {
  level: () =>
    props.trip?.crew.some((m) => m.crewDutyType === CrewDuty.CONDUCTOR)
      ? ReadinessLevel.PROBLEM
      : ReadinessLevel.CRITICAL,
  norm: (w) => norm.value.find((n) => n.number === w.number),
  reason: () => {
    const u = currentUser.value
    const chief = u?.trip?.id === props.card.trip.id && u?.trip?.crewDutyType === CrewDuty.LNP
    if (!chief && ![RoleType.ADMIN, RoleType.WAGON_PLANNER, RoleType.CREW_PLANNER].some((r) => hasRole(u, r)))
      return t('Ответственных за вагоны меняют начальник поезда рейса и планировщики')
    // что и с какого времени меняется, выбирают в диалоге ответственных
    return props.trip?.tripStatusType === TripStatus.CANCELLED ? t('Рейс отменён') : ''
  },
  assign: (w) => void assignConductors(w),
  view: (w) => void viewConductors(w),
}

// вагон занят в другом маршруте рейса: прицепка к этому маршруту рейса с введённым номером вагона
const busy: ReadinessSource['busy'] = {
  reason: () => props.coupleReason,
  attach: (w) =>
    void router.push({
      name: 'trip-coupling',
      params: { id: String(props.trip!.id), kind: 'attach' },
      query: {
        // как у кнопки «Прицепить вагоны»: маршрут рейса до отправления — план к отправлению
        at: props.trip && !props.trip.fact ? props.trip.at : isoDateTime(new Date()),
        number: w.number,
      },
    }),
  // другой маршрут рейса: состав его рейса с этим маршрутом, вагон выделен
  openTrip: (tripRoute, wagon) =>
    void router.push({
      name: 'trip-composition',
      params: { id: String(tripRoute.trip) },
      query: { tripRoute: String(tripRoute.id), wagon: String(wagon) },
    }),
}

const source: ReadinessSource = { departure: departureEntries, transfer, conductors, busy, equip, requests }
/** Готовность вагонов показанного состава по ключу строки; рейс не выбран — пусто. */
const readiness = computed(
  () => new Map(withReadiness.value ? rows.value.map((r) => [r.key, wagonReadiness(r, source)]) : []),
)
provide(TRIP_READINESS, (key) => readiness.value.get(key))

watch(
  (): MomentWagonDetails | null => {
    const row = rows.value.find((r) => r.key === picked.value)
    if (!row) return null
    const own = readiness.value.get(row.key)
    if (!own && !row.plans.length) return null
    const title = atDeparture.value ? t('Готовность на момент отправки') : t('Готовность на выбранный момент')
    return {
      readiness: own ? { title, ...own } : null,
      plans: row.plans,
      plansTitle: props.trip ? 'Запланировано на маршрут' : 'Запланировано',
      selectedPlan: props.selected,
      selectedTrip: props.trip?.id ?? null,
    }
  },
  (value) => emit('details', value),
  { immediate: true },
)

/** Меню вагона: в будущем — всегда, в прошлом — только у текущего состава. */
const withMenu = computed(() => props.future || (!change.value && !atTrip.value && !props.mark))
/** Вагоны в поезде сейчас по факту: их можно отцепить фактом. */
const factWagons = computed(
  () => new Set(props.trip ? currentComposition(props.card, props.trip.id).map((m) => m.wagon.wagon) : []),
)

const DETACH = 'Отцепить вагон'
const EDIT_PLAN = 'Редактировать план'
const MARK_PLAN = 'Отметить выполнение'
const CANCEL_PLAN = 'Отменить план'
const PLAN_ACTIONS = [EDIT_PLAN, MARK_PLAN, CANCEL_PLAN]

/**
 * Действия с ожидающим планом вагона — те же, что в меню записи журнала. План — выбранный в журнале, если он у этого
 * вагона, иначе ближайший из показанных в колонке планов; плана нет — пункты неактивны.
 */
function planActionsOf(r: MomentRow): RowAction[] {
  const waiting = r.plans.filter((c) => c.wagon?.id === r.wagon && isWaiting(c))
  const own = waiting.find((c) => changeKey(c) === props.selected) ?? waiting[0]
  if (!own) {
    const reason = t('У вагона нет ожидающего плана')
    return PLAN_ACTIONS.map((label) => ({ label, reason, run: () => {} }))
  }
  return changeActions(own, [], {
    mark: (c) => emit('mark', c),
    cancel: (c) => emit('cancel', c),
    // у ожидающего плана пункта «удалить факт» нет
    undo: () => {},
    edit: (c) => emit('edit', c),
  })
}

/**
 * Одно действие «Отцепить вагон»: окно с выбором «Планом» / «Фактом». Окно открыто планом, если выбран план журнала или
 * вагона нет в поезде сейчас; у выбранного плана время по умолчанию — его время.
 */
function actionsOf(r: MomentRow): RowAction[] {
  return [detachActionOf(r), ...planActionsOf(r)]
}
function detachActionOf(r: MomentRow): RowAction {
  if (r.ghost) return { label: DETACH, reason: t('Вагона нет в составе на этот момент'), run: () => {} }
  const fact = factWagons.value.has(r.wagon)
  const at = plan.value ? moment.value : null
  const wagon = props.card.compositionWagons.find((x) => x.wagon === r.wagon)!
  return { label: DETACH, reason: props.coupleReason, run: () => emit('detach', wagon, fact, plan.value || !fact, at) }
}
const rowMenu = actionsMenu<MomentRow>([DETACH, ...PLAN_ACTIONS], actionsOf, [EDIT_PLAN])
</script>

<style scoped lang="scss">
.train-moment {
  display: flex;
  flex-direction: column;
  gap: 0.6rem;
  min-width: 0;
  min-height: 0;
}

// число вагонов по типам — у правого края шапки состава
.train-moment__count {
  color: $zs-text;
  font-weight: 400;
  margin-left: auto;
  font-size: 0.8rem;
}

.train-moment__table {
  flex: 1;
  min-height: 0;
}
</style>
