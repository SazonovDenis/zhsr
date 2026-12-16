<template>
  <CouplingFrame
    title="Отцепить вагоны"
    :train-name="card.name"
    ok-text="Отцепить"
    hint="Фактом отцепляются вагоны, которые сейчас в поезде; планом — вагоны ожидаемого состава на время отцепки. Вагоны за отцепленными сдвигаются вперёд. Отцепка в рейсе ставит вагоны на станцию остановки. Отцепка снимает вагоны с проводников в рейсах поезда в статусе «План»."
    :running="running"
    :error="error"
    :problems="problemRows"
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
        :station="card.station"
        :at="at"
        :trip="trip"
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
        <GroupTitle class="col">
          <span>{{ t('Выбор вагонов') }}</span>
          <span class="zs-sub text-weight-regular q-ml-auto">{{ t('Отмечено: {n}', { n: picked.size }) }}</span>
        </GroupTitle>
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
        empty="В поезде нет вагонов на это время"
        class="detach-wagons__table"
      />
      <!-- отмеченные вагоны: что будет мешать их планам, если отцепить -->
      <ErrorBox v-if="problemsError && view.mode === 'wagons'" :error="problemsError" />
    </div>
    </template>
  </CouplingFrame>
</template>

<script setup lang="ts">
import { computed, provide, ref, shallowRef, useTemplateRef, watch } from 'vue'

import type { TrainCard } from '@/api/trains'
import type { WagonRow } from '@/api/wagons'
import { isoDateTime } from '@/shared/format'
import type { TimelineCandidate } from '@/api/timeline'
import { TimelineCause } from '@/api/timeline'
import { fetchWagons } from '@/api/wagons'
import { t } from '@/boot/i18n'
import { provideBusy } from '@/shared/busy'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import DataTable from '@/shared/components/table/DataTable.vue'
import { defineColumns } from '@/shared/components/table/types'
import type { ShownError } from '@/shared/errors'
import { formError, shownError } from '@/shared/errors'
import { TrainWagonChangeType } from '@/shared/constants/TrainWagonChange'
import { currentComposition, expectedAt } from '@/shared/trains/trainJournal'
import { useWagonProblems } from '@/shared/trains/useWagonProblems'
import CellTripWagonPick from '../trips/cells/CellTripWagonPick.vue'
import CellDetachWagon from './cells/CellDetachWagon.vue'
import { WAGON_PICK } from '../trips/wagonPick'
import CellWagonLocationAt from '../wagons/cells/CellWagonLocationAt.vue'
import { locationAtColumn, locationColumn, pickColumn, stateColumn, wagonColumn } from '../wagons/compositionColumns'
import type { AttachChoice, StopGroup } from './attach'
import ChangeWhereFields from './ChangeWhereFields.vue'
import CouplingFrame from './CouplingFrame.vue'
import type { TimelinePick } from './timelineLayout'
import FormField from '@/shared/components/form/FormField.vue'
import ResponsiblePicker from '@/shared/wagons/ResponsiblePicker.vue'
import { dictManager } from '@/shared/dict/DictManager'
import { stationSection } from '@/shared/section'
import { useCouplingResponsible } from './couplingResponsible'

/** Вагон состава для выбора: строка списка вагонов (расположение сейчас и на момент) и номер в поезде. */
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
 * @prop card   поезд
 * @prop groups рейсы поезда с остановками (loadStopGroups)
 * @prop at     плановое время по умолчанию, ISO
 * @prop trip   рейс, предложенный для плана первым; null — вне рейса
 * @prop wagon  id вагона, отмеченного при открытии; null — ни одного
 * @prop plan   открыть сразу планом
 * @prop submit отцепить по выбору окна: поезд после отцепки; ошибку экран показывает у себя
 */
const props = withDefaults(
  defineProps<{
    card: TrainCard
    groups: StopGroup[]
    at: string
    trip?: number | null
    wagon?: number | null
    plan?: boolean
    submit: (choice: AttachChoice) => Promise<TrainCard>
    back: () => void
  }>(),
  { trip: null, wagon: null, plan: false },
)

const emit = defineEmits<{ done: [card: TrainCard] }>()
// ожидание диалога: спиннер на таблице
const busy = provideBusy()

const fields = useTemplateRef<InstanceType<typeof ChangeWhereFields>>('fields')
const error = ref<ShownError | null>(null)
const responsible = useCouplingResponsible(() => fields.value, false)
const loadError = ref<ShownError | null>(null)
const running = ref(false)
// отмеченные вагоны — по номеру
const picked = ref(new Set<number>(props.wagon ? [props.wagon] : []))
// вагон, выделенный в списке строкой: его таймлайн под списком; повторный щелчок снимает выделение
const focused = ref<number | null>(null)

const mode = computed(() => fields.value?.state.mode ?? (props.plan ? 'plan' : 'fact'))
/** Момент отцепки: от него — ожидаемый состав и расположение на момент. */
const moment = computed<string>(() => fields.value?.moment ?? props.at)
/** Отцепка, которую готовит окно: станция не задана - вагон отцепляется там, где он сейчас. */
const candidate = computed<TimelineCandidate>(() => ({
  cause: TimelineCause.DETACH,
  dt: isoDateTime(new Date(moment.value)),
  train: props.card.id,
}))

// вагоны поезда строками списка вагонов на момент отцепки
const wagonRows = shallowRef(new Map<string, WagonRow>())

async function load() {
  loadError.value = null
  try {
    await busy.run(async () => {
      await dictManager.prepareDicts('Station', 'Section', 'Branch', 'Organization', 'Depot', 'Yard', 'Role')
      const ids = props.card.trainWagons.map((w) => w.wagon)
      const list = ids.length
        ? await fetchWagons(
            { number: '', ids, station: null, trip: null, locationKinds: [], states: [], classes: [], at: moment.value },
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
  const list = mode.value === 'fact' ? currentComposition(props.card) : expectedAt(props.card, moment.value)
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

// вагон, которого нет в составе на новое время или в новом виде, снимается
watch(rows, (list) => {
  const ids = new Set(list.map((r) => r.id))
  picked.value = new Set([...picked.value].filter((id) => ids.has(id)))
})

function toggle(r: Pick<PickRow, 'id'>) {
  const next = new Set(picked.value)
  if (next.has(r.id)) next.delete(r.id)
  else next.add(r.id)
  picked.value = next
  // отметка вагона — ввод: убирает ошибку диалога
  error.value = null
}

const { rows: problemRows, error: problemsError } = useWagonProblems(() => ({
  train: props.card.id,
  wagons: [...picked.value],
  changeType: TrainWagonChangeType.DETACH,
  fact: mode.value === 'fact',
  time: moment.value,
  station: fields.value?.targetStation ?? null,
  routeStation: fields.value?.routeStation ?? null,
  plan: null,
}))

provide(WAGON_PICK, {
  isPicked: (w: WagonRow) => picked.value.has(w.id),
  toggle,
  fit: () => ({ block: '', warn: '' }),
})

// колонки и их ширины — общие с составом поезда (compositionColumns)
const columns = defineColumns<PickRow>([
  pickColumn<PickRow>(CellTripWagonPick),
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
  error.value = null
  running.value = true
  try {
    emit('done', await props.submit({ ...choice, wagons: [...picked.value], responsibleUsrs: responsible.usrs() }))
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
