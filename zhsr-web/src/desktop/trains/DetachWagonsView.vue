<template>
  <CouplingFrame
    title="Отцепить вагоны"
    :train-name="tripRouteText"
    :trip-route="tripRoute"
    ok-text="Отцепить"
    hint="Фактом отцепляются вагоны, которые сейчас в составе маршрута рейса; планом — вагоны ожидаемого состава на время отцепки. Вагоны за отцепленными сдвигаются вперёд. Отцепка ставит вагоны на станцию остановки и выводит их из поезда."
    :running="running"
    :error="error"
    :problems="pickedNotes"
    :wagon-notes="wagonNotes"
    :candidate="candidate"
    :operation-at="candidate.dt"
    :arrival-at="fields?.arrival"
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
        hide-trip-route
        :card="card"
        :groups="groups"
        :trip-route="tripRoute"
        :at="at"
        :plan="plan"
      />
      <!-- ответственные - как в передаче вагонов: сотрудники участка станции -->
      <FormField label="Ответственные за вагоны" class="q-mt-sm">
        <ResponsiblePicker
          v-model="responsible.choice.value"
          :section="stationSection(fields?.targetStation ?? null)"
          :disabled="!!responsible.reason.value"
          :title="responsible.reason.value ? t(responsible.reason.value) : undefined"
        />
      </FormField>
    </template>

    <!-- фильтр и список вагонов — с небольшим отступом, меньше промежутка тела диалога -->
    <template #default="{ view }">
      <div class="detach-wagons__list" :class="{ 'detach-wagons__list--schedule': view.mode === 'schedule' }">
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
        <DataTable
          v-if="view.mode === 'wagons'"
          v-model:selected="focused"
          deselect
          space-pick
          :columns="columns"
          :rows="rows"
          :error="loadError"
          :retry="load"
          row-key="key"
          :loading="busy.active.value"
          empty="В составе нет вагонов на это время"
          class="detach-wagons__table"
        />
      </div>
    </template>
  </CouplingFrame>
</template>

<script setup lang="ts">
import { computed, provide, ref, shallowRef, useTemplateRef, watch } from 'vue'

import type { TripComposition, WagonProblemQuery } from '@/api/composition'
import { fetchDetachChecks, fetchWagonProblems } from '@/api/composition'
import { msgPhrase } from '@/shared/trains/msgPhrase'
import { phraseText, upperFirst } from '@/shared/trains/phrase'
import { changeBody } from './attach'
import type { WagonRow } from '@/api/wagons'
import { isoDateTime } from '@/shared/format'
import type { TimelineCandidate } from '@/api/timeline'
import { TimelineCause } from '@/api/timeline'
import { fetchWagons } from '@/api/wagons'
import { t } from '@/boot/i18n'
import { provideBusy } from '@/shared/busy'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import DataTable from '@/shared/components/table/DataTable.vue'
import { defineColumns } from '@/shared/components/table/types'
import type { ShownError } from '@/shared/errors'
import { formError, shownError } from '@/shared/errors'
import { TripRouteWagonChangeType } from '@/shared/constants/TripRouteWagonChange'
import { tripRouteRefDatedText } from '@/shared/trips/tripRefText'
import { currentComposition, expectedAt } from '@/shared/trains/trainJournal'
import type { Phrase } from '@/shared/trains/phrase'
import { planProblemPhrase } from '@/shared/trains/wagonProblemText'
import CellTripWagonPick from '../trips/cells/CellTripWagonPick.vue'
import CellDetachWagon from './cells/CellDetachWagon.vue'
import { WAGON_PICK } from '../trips/wagonPick'
import CellWagonLocationAt from '../wagons/cells/CellWagonLocationAt.vue'
import { locationAtColumn, locationColumn, pickColumn, stateColumn, wagonColumn } from '../wagons/compositionColumns'
import type { AttachChoice, StopGroup } from './attach'
import ChangeWhereFields from './ChangeWhereFields.vue'
import CouplingFrame from './CouplingFrame.vue'
import type { WagonNotes } from './couplingPanel'
import type { TimelinePick } from './timelineLayout'
import FormField from '@/shared/components/form/FormField.vue'
import ResponsiblePicker from '@/shared/wagons/ResponsiblePicker.vue'
import { dictManager } from '@/shared/dict/DictManager'
import { stationSection } from '@/shared/section'
import { useCouplingResponsible } from './couplingResponsible'

/** Вагон состава для выбора: строка списка вагонов (расположение сейчас и на момент) и номер в составе. */
interface PickRow extends WagonRow {
  key: number
  num: number
}

/**
 * Экран «Отцепить вагоны» (Ф-ПОЕ-02), справа — ответственные за вагоны: отцепка нескольких вагонов фактом или планом, видом как «Прицепить
 * вагоны»: где и когда — по тому, где поезд (ChangeWhereFields), ниже — вагоны состава с отметкой выбора и колонками
 * отметка, «Вагон», «Расположение», «Состояние», «Расположение на момент» (как в «Прицепить вагоны»; данные — GET /wagons по
 * номерам вагонов поезда на момент отцепки). Факт — вагоны текущего состава, план — ожидаемого состава на плановое
 * время (раньше последнего факта поезда — состав по факту). «Фактом» не блокируется. Из меню вагона экран открывается с
 * этим вагоном, уже отмеченным (wagon). Показывает TrainCouplingPage; после отцепки — событие done с поездом.
 *
 * @prop card      состав рейса
 * @prop groups    маршруты рейса с остановками (stopGroups)
 * @prop tripRoute маршрут рейса, от которого отцепляют
 * @prop at        плановое время по умолчанию, ISO
 * @prop wagon     id вагона, отмеченного при открытии; null — ни одного
 * @prop plan      открыть сразу планом
 * @prop submit    отцепить по выбору окна: состав рейса после отцепки; ошибку экран показывает у себя
 */
const props = withDefaults(
  defineProps<{
    card: TripComposition
    groups: StopGroup[]
    tripRoute: number
    at: string
    wagon?: number | null
    plan?: boolean
    submit: (choice: AttachChoice) => Promise<TripComposition>
    back: () => void
  }>(),
  { wagon: null, plan: false },
)

const emit = defineEmits<{ done: [card: TripComposition] }>()
// ожидание диалога: спиннер на таблице
const busy = provideBusy()

const fields = useTemplateRef<InstanceType<typeof ChangeWhereFields>>('fields')
const error = ref<ShownError | null>(null)
const responsible = useCouplingResponsible(
  () => fields.value,
  false,
  () => props.card.trip.id,
)

/** Маршрут рейса операции словами — в заголовке экрана. */
const tripRouteText = computed(() => {
  const r = props.card.tripRoutes.find((x) => x.tripRoute.id === props.tripRoute)
  return r ? tripRouteRefDatedText(r.tripRoute) : ''
})

const loadError = ref<ShownError | null>(null)
const running = ref(false)
// отмеченные вагоны — по номеру
// отказ сервера отметок не снимает: отцепить нельзя — причина в панели проблем, сохранение не выполняется
const picked = ref(new Set<number>(props.wagon ? [props.wagon] : []))
// пользователь сменил вид отцепки или станцию — отметки сбрасываются, смена времени снимает только исчезнувшие (watch rows); undefined — полей экрана ещё не
// было: вагон, отмеченный при открытии, остаётся
watch(
  () => fields.value && `${fields.value.state.mode}|${fields.value.routeStation}`,
  (_, before) => {
    if (!before) return
    picked.value = new Set()
    error.value = null
  },
)
// вагон, выделенный в списке строкой; повторный щелчок снимает выделение
const focused = ref<number | null>(null)

const mode = computed(() => fields.value?.state.mode ?? (props.plan ? 'plan' : 'fact'))
/** Момент отцепки: от него — ожидаемый состав и расположение на момент. */
const moment = computed<string>(() => fields.value?.moment ?? props.at)
/** Отцепка, которую готовит окно: станция не задана - вагон отцепляется там, где он сейчас. */
const candidate = computed<TimelineCandidate>(() => ({
  cause: TimelineCause.DETACH,
  dt: isoDateTime(new Date(moment.value)),
  tripRoute: props.tripRoute,
}))

// вагоны поезда строками списка вагонов на момент отцепки
const wagonRows = shallowRef(new Map<string, WagonRow>())

async function load() {
  loadError.value = null
  try {
    await busy.run(async () => {
      await dictManager.prepareDicts('Station', 'Section', 'Branch', 'Organization', 'Depot', 'Yard', 'Role')
      const ids = props.card.compositionWagons.map((w) => w.wagon)
      const list = ids.length
        ? await fetchWagons(
            {
              number: '',
              ids,
              station: null,
              trip: null,
              locationKinds: [],
              states: [],
              classes: [],
              at: moment.value,
            },
            null,
          )
        : []
      wagonRows.value = new Map(list.map((w) => [w.number, w]))
    })
  } catch (e) {
    loadError.value = shownError(e)
  }
}
watch(moment, load, { immediate: true })

/** Вагоны для выбора: факт — текущий состав, план — ожидаемый на время отцепки. */
const rows = computed<PickRow[]>(() => {
  const list =
    mode.value === 'fact'
      ? currentComposition(props.card, props.tripRoute)
      : expectedAt(props.card, props.tripRoute, moment.value)
  return list.map((m) => {
    // вагона нет в ответе (не виден по роли) — поля вагона поезда, без расположения на момент
    const row = wagonRows.value.get(m.wagon.number) ?? ({ ...m.wagon, locationAt: null } as unknown as WagonRow)
    return { ...row, id: m.wagon.wagon, key: m.wagon.wagon, num: m.state.num }
  })
})

// вагоны расписания: все вагоны списка, не только отмеченные
const scheduleWagons = computed(() => rows.value.map((r) => r.id))
// отметка вагонов в расписании - тот же выбор, что в списке
const schedulePick: TimelinePick = {
  checked: (id) => picked.value.has(id),
  block: () => '',
  toggle: (id) => toggle({ id }),
}

// вагон, которого нет в составе на новое время, исчез из списка — его отметка снимается
watch(rows, (list) => {
  const ids = new Set(list.map((r) => r.id))
  const next = new Set([...picked.value].filter((id) => ids.has(id)))
  if (next.size !== picked.value.size) picked.value = next
})

function toggle(r: Pick<PickRow, 'id'>) {
  const next = new Set(picked.value)
  if (next.has(r.id)) next.delete(r.id)
  else next.add(r.id)
  picked.value = next
  // отметка вагона — ввод: убирает ошибку диалога
  error.value = null
}

/** Запрос предупреждений об отцепке вагонов по выбору окна. */
function problemQuery(wagons: number[]): WagonProblemQuery {
  return {
    tripRoute: props.tripRoute,
    wagons,
    changeType: TripRouteWagonChangeType.DETACH,
    fact: mode.value === 'fact',
    time: moment.value,
    routeStation: fields.value?.routeStation ?? null,
    plan: null,
  }
}

/** Проблемы вагонов списка, если отцепить, — по id вагона: ссылка «Проблемы» в строке и панель под списком. */
const notesOf = shallowRef(new Map<number, Phrase[]>())
let notesSeq = 0
watch(
  () => problemQuery(rows.value.map((r) => r.id)),
  async (query) => {
    const seq = ++notesSeq
    try {
      const problems = await fetchWagonProblems(query)
      if (seq !== notesSeq) return
      const byWagon = new Map<number, Phrase[]>()
      for (const row of problems)
        for (const p of row.problems)
          byWagon.set(p.wagon.id, [...(byWagon.get(p.wagon.id) ?? []), planProblemPhrase(row, p, false)])
      notesOf.value = byWagon
    } catch (e) {
      if (seq !== notesSeq) return
      notesOf.value = new Map()
      loadError.value = shownError(e)
    }
  },
  { deep: true, immediate: true },
)
/** Проблемы отмеченных вагонов для панели внизу — те же фразы, что у вагона в строке. */
const pickedNotes = computed<WagonNotes[]>(() => wagonNotes.value.filter((g) => picked.value.has(g.wagon)))
const wagonNotes = computed<WagonNotes[]>(() =>
  rows.value.map((r) => {
    const blockers = blockersOf.value.get(r.id) ?? []
    // отцепить нельзя — конфликтов планов после неё нет: только «Невозможно выполнить»
    return {
      wagon: r.id,
      number: r.number,
      notes: blockers.length > 0 ? [] : (notesOf.value.get(r.id) ?? []),
      blockers,
    }
  }),
)

/** Проверка сервера по вагонам — блокеры (то, что отклонит сохранение), по id вагона. */
const blockersOf = shallowRef(new Map<number, Phrase[]>())
let checkSeq = 0
watch(
  () => {
    const choice = fields.value?.build()
    // поля не заполнены — проверять нечего: ошибку полей покажет сохранение
    if (!choice || typeof choice === 'string') return null
    return changeBody(
      rows.value.map((r) => r.id),
      { ...choice, responsibleUsrs: responsible.usrs() },
    )
  },
  async (body) => {
    const seq = ++checkSeq
    if (!body) {
      blockersOf.value = new Map()
      return
    }
    try {
      const checks = await fetchDetachChecks(props.tripRoute, body)
      if (seq !== checkSeq) return
      blockersOf.value = new Map(checks.map((c) => [c.wagon, c.blockers.map(msgPhrase)]))
    } catch (e) {
      if (seq !== checkSeq) return
      blockersOf.value = new Map()
      loadError.value = shownError(e)
    }
  },
  { deep: true, immediate: true },
)
/** Почему вагон отцепить нельзя — текстом для подсказки у галочки; пусто — можно. */
function blockText(id: number): string {
  return (blockersOf.value.get(id) ?? []).map((b) => upperFirst(phraseText(b))).join('\n')
}

provide(WAGON_PICK, {
  isPicked: (w: WagonRow) => picked.value.has(w.id),
  toggle,
  fit: (w: WagonRow) => ({ block: blockText(w.id), warn: '' }),
})

// колонки и их ширины — общие с составом поезда (compositionColumns)
const columns = defineColumns<PickRow>([
  // галочка и номер в поезде — своей колонкой, по содержимому
  { ...pickColumn<PickRow>(CellTripWagonPick), title: 'Номер в поезде', width: 'max-content' },
  wagonColumn<PickRow>({ cell: CellDetachWagon }),
  locationColumn<PickRow>(),
  stateColumn<PickRow>(),
  locationAtColumn<PickRow>(CellWagonLocationAt),
])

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
  // блокер сервера — отцепку вагона выполнить нельзя: не отправлять
  for (const id of picked.value) {
    const first = blockersOf.value.get(id)?.[0]
    const row = rows.value.find((r) => r.id === id)
    if (first && row) {
      error.value = formError(
        t('Вагон {number}: {reason}', { number: row.number, reason: upperFirst(phraseText(first)) }),
      )
      return
    }
  }
  error.value = null
  running.value = true
  try {
    emit(
      'done',
      await props.submit({
        ...choice,
        wagons: [...picked.value],
        responsibleUsrs: responsible.usrs(),
      }),
    )
  } catch (e) {
    error.value = shownError(e)
  } finally {
    running.value = false
  }
}
</script>

<style scoped lang="scss">
// фильтр и список вагонов — одним блоком на свободную высоту экрана, между ними — небольшой отступ
.detach-wagons__list {
  display: flex;
  flex: 1 1 0;
  flex-direction: column;
  min-height: 0;

  // расписание: от списка остался один заголовок, всё место отдано таймлайну под ним
  &--schedule {
    flex: none;
  }
}

// таблица занимает свободную высоту экрана
.detach-wagons__table {
  flex: 1 1 0;
  min-height: 0;
}
</style>
