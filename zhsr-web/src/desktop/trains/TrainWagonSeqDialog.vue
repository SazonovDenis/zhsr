<template>
  <FormDialog
    v-model:show="show"
    min-height="xl"
    :title="change ? 'Исправить план порядка и нумерации' : 'Порядок и нумерация вагонов'"
    ok-text="Сохранить"
    width="70rem"
    hint="Фактом меняются порядок и номера вагонов, которые сейчас в составе маршрута рейса; планом — вагонов ожидаемого состава на плановое время. Порядок задают кнопки «Вверх» и «Вниз», номер в составе — карандаш у номера. При перестановке номер остаётся у вагона. Стёртый номер заменяется номером по порядку. Номера в составе не повторяются."
    :running="running"
    :error="error"
    @ok="save"
  >
    <ChangeWhereFields
      ref="fields"
      :card="card"
      :groups="groups"
      :trip-route="tripRoute"
      :fact-allowed="!change"
      :at="at"
      :plan="!!change"
      :initial="initial"
      train-wagon-seq
    />

    <div class="row justify-end">
      <q-btn
        unelevated
        outline
        no-caps
        color="primary"
        class="zs-soft-border q-px-md"
        :label="t('Пронумеровать по порядку')"
        @click="renumber"
      />
    </div>

    <DataTable
      :columns="columns"
      :rows="rows"
      :error="loadError"
      :retry="load"
      row-key="wagon"
      :loading="busy.active.value"
      empty="В поезде нет вагонов на это время"
      class="train-wagon-seq__table"
    />
  </FormDialog>
</template>

<script setup lang="ts">
import { computed, provide, ref, shallowRef, useTemplateRef, watch } from 'vue'

import type { TripComposition, CompositionChange } from '@/api/composition'
import type { WagonRow } from '@/api/wagons'
import { fetchWagons } from '@/api/wagons'
import { t } from '@/boot/i18n'
import { provideBusy } from '@/shared/busy'
import FormDialog from '@/shared/components/dialog/FormDialog.vue'
import DataTable from '@/shared/components/table/DataTable.vue'
import { defineColumns } from '@/shared/components/table/types'
import type { ShownError } from '@/shared/errors'
import { formError, shownError } from '@/shared/errors'
import { changeWagons, currentComposition, expectedAt, reorderBy } from '@/shared/trains/trainJournal'
import { freeNum, repeatedNum } from '@/shared/trains/wagonNums'
import CellWagonLocationAt from '../wagons/cells/CellWagonLocationAt.vue'
import { locationAtColumn, locationColumn, stateColumn, wagonColumn } from '../wagons/compositionColumns'
import type { AttachChoice, StopGroup } from './attach'
import CellTrainWagonSeqMove from './cells/CellTrainWagonSeqMove.vue'
import CellTrainWagonSeqNum from './cells/CellTrainWagonSeqNum.vue'
import type { ChangeInitial } from './changeWhere'
import ChangeWhereFields from './ChangeWhereFields.vue'
import { TRAIN_WAGON_SEQ_MOVE } from './trainWagonSeqMove'

/** Вагон состава в новом порядке: строка списка вагонов (расположение сейчас и на момент) и номер в поезде. */
interface SeqRow extends WagonRow {
  wagon: number
  /** номер в поезде; num не занят: блок «Вагон» показывает номер сам, с карандашом */
  trainNum: number
}

/**
 * Диалог «Порядок и нумерация вагонов» (Ф-ПОЕ-02) — фактом или планом, размером и видом как «Отцепить вагоны»: где и
 * когда — по тому, где поезд (ChangeWhereFields), ниже — все вагоны состава колонками, как в составе поезда; кнопки
 * «Вверх» и «Вниз» слева двигают вагон, карандаш у номера в поезде задаёт номер. Номер остаётся у вагона при
 * перестановке; стёртый заменяется номером по порядку; кнопка «Пронумеровать по порядку» даёт всем вагонам номера по
 * позициям; повторы номеров проверяются при сохранении. Факт — вагоны
 * текущего состава, план — ожидаемого состава на плановое время. Смена вида или времени сохраняет заданные взаимный
 * порядок и номера. С записью change — исправление ожидающего плана: поля, порядок и номера — из плана. Открывается
 * через openDialog, результат — состав рейса после изменения.
 *
 * @prop card      состав рейса
 * @prop groups    маршруты рейса с остановками (stopGroups)
 * @prop at        плановое время по умолчанию, ISO
 * @prop tripRoute маршрут рейса изменения; у исправляемого плана — его маршрут рейса
 * @prop change    исправляемый план порядка и нумерации; null — новое изменение
 * @prop submit    сохранить по выбору окна (wagons — все вагоны в новом порядке): состав рейса после изменения; ошибку окно
 *              показывает у себя и не закрывается
 */
const props = withDefaults(
  defineProps<{
    card: TripComposition
    groups: StopGroup[]
    at: string
    tripRoute?: number | null
    change?: CompositionChange | null
    submit: (choice: AttachChoice) => Promise<TripComposition>
  }>(),
  { tripRoute: null, change: null },
)

const show = defineModel<boolean>('show', { default: false })
const emit = defineEmits<{ done: [card: TripComposition] }>()
// ожидание диалога: спиннер на таблице
const busy = provideBusy()

/** Маршрут рейса изменения. */
const tripRoute = props.change?.tripRoute?.id ?? props.tripRoute ?? 0

const initial: ChangeInitial | null = props.change
  ? {
      time: props.change.dt,
      tripRoute,
      routeStation: props.change.routeStation,
      seq: null,
      comment: props.change.comment ?? '',
      wagon: 0,
    }
  : null

const fields = useTemplateRef<InstanceType<typeof ChangeWhereFields>>('fields')
const error = ref<ShownError | null>(null)
const loadError = ref<ShownError | null>(null)
const running = ref(false)

const mode = computed(() => fields.value?.state.mode ?? (props.change ? 'plan' : 'fact'))
/** Момент изменения: от него — ожидаемый состав и расположение на момент. */
const moment = computed<string>(() => fields.value?.moment ?? props.change?.dt ?? props.at)

// вагоны поезда строками списка вагонов на момент изменения
const wagonRows = shallowRef(new Map<string, WagonRow>())

async function load() {
  loadError.value = null
  try {
    await busy.run(async () => {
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

/** Состав до изменения: факт — текущий, план — ожидаемый на плановое время. */
const composition = computed(() =>
  mode.value === 'fact' ? currentComposition(props.card, tripRoute) : expectedAt(props.card, tripRoute, moment.value),
)
const compositionIds = computed(() => composition.value.map((m) => m.wagon.wagon))

/** Порядок, заданный пользователем или исправляемым планом: id вагонов; null — порядок состава. */
const chosen = shallowRef<number[] | null>(props.change ? changeWagons(props.change) : null)
/** Новый порядок вагонов состава. */
const order = computed(() =>
  chosen.value ? reorderBy(compositionIds.value, (id) => id, chosen.value) : compositionIds.value,
)

/** Номера, заданные пользователем или исправляемым планом, по id вагона; у остальных — номер в составе. */
const chosenNums = shallowRef(
  new Map<number, number>(props.change?.tripRouteWagonChangeItem.map((x) => [x.wagon.id, x.num]) ?? []),
)
const baseNums = computed(() => new Map(composition.value.map((m) => [m.wagon.wagon, m.state.num])))
const numOf = (id: number) => chosenNums.value.get(id) ?? baseNums.value.get(id)!
const busyNums = computed(() => {
  const count = new Map<number, number>()
  order.value.forEach((id) => count.set(numOf(id), (count.get(numOf(id)) ?? 0) + 1))
  return new Set([...count].filter(([, n]) => n > 1).map(([num]) => num))
})

const rows = computed<SeqRow[]>(() => {
  const members = new Map(composition.value.map((m) => [m.wagon.wagon, m.wagon]))
  return order.value.map((id) => {
    const wagon = members.get(id)!
    // вагона нет в ответе (не виден по роли) — поля вагона поезда, без расположения на момент
    const row = wagonRows.value.get(wagon.number) ?? ({ ...wagon, locationAt: null } as unknown as WagonRow)
    return { ...row, id, wagon: id, trainNum: numOf(id) }
  })
})

provide(TRAIN_WAGON_SEQ_MOVE, {
  canMove: (wagon, step) => {
    const to = order.value.indexOf(wagon) + step
    return to >= 0 && to < order.value.length
  },
  move: (wagon, step) => {
    const next = [...order.value]
    const from = next.indexOf(wagon)
    next.splice(from, 1)
    next.splice(from + step, 0, wagon)
    chosen.value = next
    // перестановка — ввод: убирает ошибку диалога
    error.value = null
  },
  setNum: (wagon, num) => {
    const used = new Set(order.value.filter((id) => id !== wagon).map(numOf))
    chosenNums.value = new Map(chosenNums.value).set(wagon, num ?? freeNum(used, order.value.indexOf(wagon) + 1))
    error.value = null
  },
  isBusy: (wagon) => busyNums.value.has(numOf(wagon)),
})

/** Номера всех вагонов — по позициям в новом порядке: с 1 без пропусков. */
function renumber() {
  chosenNums.value = new Map(order.value.map((id, i) => [id, i + 1]))
  error.value = null
}

// кнопки перестановки — первой колонкой; остальные — как в составе поезда
const columns = defineColumns<SeqRow>([
  { field: 'wagon', title: '', width: '4.5rem', cell: CellTrainWagonSeqMove },
  wagonColumn<SeqRow>({ width: 'minmax(14rem, 0.9fr)', cell: CellTrainWagonSeqNum }),
  locationColumn<SeqRow>(),
  stateColumn<SeqRow>(),
  locationAtColumn<SeqRow>(CellWagonLocationAt),
])

async function save() {
  const repeated = repeatedNum(order.value.map(numOf))
  if (repeated !== null) {
    error.value = formError(t('Номер {num} задан двум вагонам', { num: repeated }))
    return
  }
  // у исправляемого плана состав без самого плана знает только сервер: отсутствие изменений проверяет он
  const same = order.value.every((id, i) => id === compositionIds.value[i] && numOf(id) === baseNums.value.get(id))
  if (!order.value.length || (!props.change && same)) {
    error.value = formError(t('Порядок и номера вагонов не изменены'))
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
    emit('done', await props.submit({ ...choice, wagons: order.value, nums: order.value.map(numOf) }))
  } catch (e) {
    error.value = shownError(e)
  } finally {
    running.value = false
  }
}
</script>

<style scoped lang="scss">
// таблица занимает свободную высоту окна
.train-wagon-seq__table {
  flex: 1 1 0;
  min-height: 0;
}
</style>
