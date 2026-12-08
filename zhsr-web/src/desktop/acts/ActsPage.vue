<template>
  <DesktopFrame v-model:floating="panel.floating.value" :right-open="panel.open.value">
    <template #header>
      <h1 class="desktop-frame__title">{{ t('Акты перемещения') }}</h1>
      <div class="desktop-frame__actions">
        <q-btn
          unelevated
          no-caps
          color="primary"
          :disable="!!transferReason"
          :title="transferReason || undefined"
          @click="newAct"
        >
          {{ t('Оформить перемещение') }}
        </q-btn>
      </div>
    </template>

    <FilterBar>
      <TextInput
        ref="searchField"
        v-model="filter.query"
        placeholder="Номер вагона"
        width="12rem"
        @keydown.esc="searchEsc($event, filter.query, () => (filter.query = ''))"
      />
      <CbButton v-model="filter.states" label="Состояние" :values="stateChoices" :max-button-count="4" />
      <PeriodPicker v-model:start-date="filter.from" v-model:end-date="filter.to" label="Период:" clearable />
      <template #right>{{ t('{n} актов', rows.length) }}</template>
    </FilterBar>

    <DataTable
      v-model:selected="selectedId"
      :columns="columns"
      :rows="rows"
      :error="loadError"
      :retry="load"
      row-key="id"
      :loading="busy.active.value"
      :row-menu="rowMenu"
      :sort="sort"
      empty="Актов по выбранному фильтру нет"
      @row-dblclick="open"
      @sort="sort = $event"
    />

    <template #right>
      <SidePanel
        :empty="selected ? '' : 'Выберите акт в списке'"
        :title="selected ? t('Акт № {n}', { n: selected.number }) : ''"
        :subtitle="selected ? nodeName(selected.station) : ''"
        @close="panel.close"
      >
        <template v-if="selected">
          <SidePanelFields>
            <span>{{ t('Откуда') }}</span>
            <span>{{ transferPlaceText(transferFrom(selected)) }}</span>
            <span>{{ t('Куда') }}</span>
            <span>{{ transferPlaceText(transferTo(selected)) }}</span>
            <span>{{ t('Передано') }}</span>
            <span>{{ transferredText(selected) }}</span>
            <!-- состояние пишется, когда оно не видно из «Принял»: отказ и отмена -->
            <template
              v-if="selected.actStatusType === ActStatus.REJECTED || selected.actStatusType === ActStatus.CANCELLED"
            >
              <span>{{ t('Состояние') }}</span>
              <span>{{ statusText(selected.actStatusType) }}</span>
            </template>
            <span>{{ t(giverCreated(selected) ? 'Сдал и оформил' : 'Сдал') }}</span>
            <span>
              <template v-if="selected.transferredByName">{{ selected.transferredByName }}</template>
              <UserName v-else :user="selected.transferredByUsr" />
              • {{ formatDateTime(selected.transferredDt) }}
            </span>
            <template v-if="selected.actStatusType === ActStatus.PENDING">
              <span>{{ t('Принял') }}</span>
              <span>{{ statusText(selected.actStatusType) }}</span>
            </template>
            <template v-else-if="selected.receivedByUsr">
              <span>{{ t(receiverLabel(selected)) }}</span>
              <span>
                <template v-if="selected.receivedByName">{{ selected.receivedByName }}</template>
                <UserName v-else :user="selected.receivedByUsr" />
                • {{ formatDateTime(selected.receivedDt) }}
              </span>
            </template>
            <template v-if="creatorSeparate(selected)">
              <span>{{ t('Оформил') }}</span>
              <span><UserName :user="selected.createdByUsr" /></span>
            </template>
            <template v-if="selected.rejectReason">
              <span>{{ t('Причина отказа') }}</span>
              <span>{{ selected.rejectReason }}</span>
            </template>
          </SidePanelFields>
          <ErrorBox v-if="actionError" :error="actionError" />
          <!-- приём: кнопки видны всегда; принять нельзя — неактивны, причина во всплывающей подсказке -->
          <div class="acts__actions">
            <q-btn
              unelevated
              no-caps
              color="primary"
              :disable="running || !!receiveReason"
              :title="receiveReason || undefined"
              @click="accept(selected)"
            >
              {{ t('Принять вагоны') }}
            </q-btn>
            <q-btn
              unelevated
              outline
              no-caps
              color="primary"
              class="zs-soft-border"
              :disable="running || !!receiveReason"
              :title="receiveReason || undefined"
              @click="reject(selected)"
            >
              {{ t('Отказать в приёме') }}
            </q-btn>
          </div>
        </template>
      </SidePanel>
    </template>
  </DesktopFrame>
</template>

<script setup lang="ts">
import { Notify } from 'quasar'
import { computed, reactive, ref, shallowRef, useTemplateRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import UserName from '@/shared/components/UserName.vue'
import type { Transfer, TransferFilter } from '@/api/transfers'
import { fetchTransfers, transferFrom, transferTo, unacceptTransfer } from '@/api/transfers'
import { t } from '@/boot/i18n'
import { bus } from '@/shared/bus'
import { provideBusy } from '@/shared/busy'
import CbButton from '@/shared/components/choice/CbButton.vue'
import { openDialog } from '@/shared/components/dialog/openDialog'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import FilterBar from '@/shared/components/FilterBar.vue'
import TextInput from '@/shared/components/form/TextInput.vue'
import PeriodPicker from '@/shared/components/period/PeriodPicker.vue'
import { useSearchFocus } from '@/shared/composables/searchFocus'
import { searchEsc } from '@/shared/composables/searchEsc'
import DataTable from '@/shared/components/table/DataTable.vue'
import type { RowMenuItem, TableSort } from '@/shared/components/table/types'
import { defineColumns } from '@/shared/components/table/types'
import { ActStatus, RoleType } from '@/shared/constants/systemDicts'
import { dictManager } from '@/shared/dict/DictManager'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import { transferPlaceText } from '@/shared/transferPlace'
import { formatDateTime } from '@/shared/format'
import { roleReason } from '@/shared/roleReason'
import { stationSection } from '@/shared/section'
import { loadCurrentUser } from '@/shared/user'
import DesktopFrame from '../frame/DesktopFrame.vue'
import SidePanel from '../frame/SidePanel.vue'
import SidePanelFields from '../frame/SidePanelFields.vue'
import { useSidePanel } from '../frame/useSidePanel'
import CellActLines from './cells/CellActLines.vue'
import CellActNumber from './cells/CellActNumber.vue'
import ActCancelDialog from './ActCancelDialog.vue'
import ActRejectDialog from './ActRejectDialog.vue'
import { useKeptSelection, useKeptState } from '../frame/keptSelection'

/**
 * Акты приёма-передачи между депо, станцией и парком отстоя (Ф-АКТ-02): список, оформление новых, приём вагонов, отказ
 * и отмена акта (Ф-АКТ-06). Фильтр: номер вагона, состояние (по умолчанию — ожидают приёма), период (акт сдан или
 * принят в период; по умолчанию не задан). Переход с номером вагона и периодом (?query=номер&from=дата&to=дата) —
 * акты вагона за период в любом состоянии.
 */
const router = useRouter()
const route = useRoute()
const searchField = useTemplateRef<InstanceType<typeof TextInput>>('searchField')
useSearchFocus(searchField)
// общее ожидание страницы: спиннер на таблице — на всю цепочку загрузок
const busy = provideBusy()

const STATUS_TEXT: Record<number, string> = {
  [ActStatus.PENDING]: 'Ожидает приёма',
  [ActStatus.DONE]: 'Проведён',
  [ActStatus.REJECTED]: 'Отказан',
  [ActStatus.CANCELLED]: 'Отменён',
}
const statusText = (status: number) => t(STATUS_TEXT[status] ?? '')
const stateChoices = Object.entries(STATUS_TEXT).map(([id, text]) => ({ id: Number(id), text }))

/** Участок станции акта; у станции без участка — сама станция. */
function nodeName(station: number): string {
  const section = stationSection(station)
  return section !== null ? dictManager.getValue('Section', section) : dictManager.getValue('Station', station)
}

/** Сдавший — сам оформитель: выбран сотрудником, а не введён строкой. */
const giverCreated = (act: Transfer) => !act.transferredByName && act.transferredByUsr.id === act.createdByUsr.id

/** Принявший — сам оформитель. */
const receiverCreated = (act: Transfer) =>
  !act.receivedByName && !!act.receivedByUsr && act.receivedByUsr.id === act.createdByUsr.id

/** Подпись принявшего: при отказе — «Отказал», иначе «Принял»; «и оформил», если это он оформил акт. */
function receiverLabel(act: Transfer): string {
  const rejected = act.actStatusType === ActStatus.REJECTED
  if (receiverCreated(act)) return rejected ? 'Отказал и оформил' : 'Принял и оформил'
  return rejected ? 'Отказал' : 'Принял'
}

/** Оформитель — третий: не сдавший и не принявший, его показывает отдельная строка «Оформил». */
const creatorSeparate = (act: Transfer) => !giverCreated(act) && !receiverCreated(act)

/** Кто сдал: ФИО строкой или сотрудник. */
const giverText = (act: Transfer) => act.transferredByName ?? act.transferredByUsr.name

/** Текст плашки под номером: состояние отказанного и отменённого акта; у остальных пусто. */
function badgeText(act: Transfer): string {
  return act.actStatusType === ActStatus.REJECTED || act.actStatusType === ActStatus.CANCELLED
    ? statusText(act.actStatusType)
    : ''
}

/**
 * Принял, в две строки: пока акт ждёт приёма — его состояние; иначе кто и когда, как у «Сдал»; отказ и отмена —
 * плашкой под номером.
 */
function acceptText(act: Transfer): string {
  if (act.actStatusType === ActStatus.PENDING) return statusText(act.actStatusType)
  const who =
    act.receivedByUsr && act.receivedDt
      ? `${act.receivedByName ?? act.receivedByUsr.name}\n${formatDateTime(act.receivedDt)}`
      : ''
  return who
}

const columns = defineColumns<Transfer>([
  {
    field: 'number',
    title: 'Номер',
    width: '5.5rem',
    sortable: true,
    cell: CellActNumber,
    // под номером плашка состояния отказанного и отменённого акта
    format: (_, row) => `${row.number}\n${badgeText(row)}`,
  },
  {
    field: 'station',
    title: 'Участок',
    width: 'minmax(8rem, 1fr)',
    sortable: true,
    format: (v) => nodeName(v as number),
  },
  {
    field: 'fromStation',
    title: 'Передача',
    width: 'minmax(16rem, 1.5fr)',
    cell: CellActLines,
    format: (_, row) => `${transferPlaceText(transferFrom(row))} →\n${transferPlaceText(transferTo(row))}`,
  },
  { field: 'wagons', title: 'Вагонов', width: '4.5rem', format: (_, row) => String(row.wagons.length) },
  {
    field: 'transferredDt',
    title: 'Сдал',
    width: 'minmax(8rem, 1.2fr)',
    sortable: true,
    cell: CellActLines,
    format: (_, row) => `${giverText(row)}\n${formatDateTime(row.transferredDt)}`,
  },
  {
    field: 'actStatusType',
    title: 'Принял',
    width: 'minmax(9rem, 1.2fr)',
    sortable: true,
    sortField: 'receivedDt',
    cell: CellActLines,
    format: (_, row) => acceptText(row),
  },
])

const filter = reactive<TransferFilter>({ states: [ActStatus.PENDING], query: '', from: null, to: null })
// сортировка таблицы; null — новые сдачи первыми
const sort = ref<TableSort | null>(null)
// фильтр и сортировка остаются при возврате на страницу; переход из адреса (applyRouteQuery) их заменяет
useKeptState('filter', filter)
useKeptState('sort', sort)
const rows = shallowRef<Transfer[]>([])
// выбранная строка остаётся при возврате на страницу
const selectedId = useKeptSelection()
const selected = computed(() => rows.value.find((row) => row.id === selectedId.value) ?? null)
const panel = useSidePanel(selectedId)
const loadError = ref<ShownError | null>(null)
const actionError = ref<ShownError | null>(null)
const running = ref(false)

// передачу оформляют приёмщик и мастер депо; администратор может всё
const transferReason = computed(() =>
  roleReason([RoleType.RECEIVER, RoleType.MASTER], 'Передачу оформляет мастер депо или приёмщик'),
)

/** С имуществом и без имущества: «3 вагона с имуществом, 1 без имущества»; вагонов нет в группе — группа не пишется. */
function transferredText(act: Transfer): string {
  const withProperty = act.wagons.filter((w) => w.withProperty).length
  const without = act.wagons.length - withProperty
  return [
    withProperty ? t('{n} вагонов с имуществом', withProperty) : '',
    without ? t('{n} вагонов без имущества', without) : '',
  ]
    .filter(Boolean)
    .join(', ')
}

/** Почему вагоны по выбранному акту не принять. */
const receiveReason = computed(() => (selected.value ? receiveReasonOf(selected.value) : ''))

// меню строки: те же действия и пояснения, что у кнопок панели акта, затем действие со списком «Оформить перемещение»
const rowMenu: RowMenuItem<Transfer>[] = [
  { label: 'Просмотр', run: open },
  { label: 'Принять вагоны', disabled: receiveReasonOf, run: accept },
  { label: 'Отказать в приёме', disabled: receiveReasonOf, run: (act) => void reject(act) },
  { label: 'Отменить акт', disabled: cancelReasonOf, run: (act) => void cancelAct(act) },
  { label: 'Отменить приёмку', disabled: unacceptReasonOf, run: (act) => void unaccept(act) },
  { label: 'Оформить перемещение', separator: true, disabled: () => transferReason.value, run: newAct },
]

/** Почему акт не отменить: уже отменён или отменяет другой сотрудник; пусто — можно. */
function cancelReasonOf(act: Transfer): string {
  if (act.canCancel) return ''
  if (act.actStatusType === ActStatus.CANCELLED) return t('Акт уже отменён')
  return t('Акт отменяет тот, кто мог его оформить: приёмщик или мастер депо узла акта, или администратор')
}

/** Почему приёмку не отменить: акт не принят в два шага или отменяет не принимающая сторона; пусто — можно. */
function unacceptReasonOf(act: Transfer): string {
  if (act.canUnaccept) return ''
  if (act.actStatusType !== ActStatus.DONE) {
    return t('Недоступно в состоянии «{status}»', { status: statusText(act.actStatusType) })
  }
  return t('Приёмку двухшагового акта отменяет принимающая сторона узла акта или администратор')
}

/** Почему вагоны по акту не принять: не тот статус или принимает другой сотрудник; пусто — можно. */
function receiveReasonOf(act: Transfer): string {
  if (act.canReceive) return ''
  if (act.actStatusType !== ActStatus.PENDING) {
    return t('Недоступно в состоянии «{status}»', { status: statusText(act.actStatusType) })
  }
  const station = dictManager.getValue('Station', act.station)
  return act.toStation !== null
    ? t('Принимает приёмщик станции {station}', { station })
    : t('Принимает мастер депо станции {station}', { station })
}

async function load() {
  loadError.value = null
  try {
    await busy.run(async () => {
      const [list] = await Promise.all([
        fetchTransfers(filter, sort.value),
        dictManager.prepareDicts('Station', 'Section', 'Depot', 'Yard', 'LocationKind'),
        loadCurrentUser(),
      ])
      rows.value = list
    })
  } catch (e) {
    rows.value = []
    loadError.value = shownError(e)
  }
}
/** Переход с номером вагона и периодом (?query=номер&from=дата&to=дата): акты вагона за период в любом состоянии. */
function applyRouteQuery() {
  const { query, from, to } = route.query
  if (typeof query !== 'string' || typeof from !== 'string' || typeof to !== 'string') return
  Object.assign(filter, { states: [], query, from, to })
  void router.replace({ name: 'acts' })
}
applyRouteQuery()
watch(() => route.query.query, applyRouteQuery)

watch([filter, sort], load, { deep: true })
void load()

function newAct() {
  void router.push({ name: 'transfer' })
}

/** Просмотр акта; тому, кто может принять вагоны, он открывается окном приёма. */
function open(act: Transfer | null) {
  if (!act) return
  void router.push({ name: 'act', params: { id: act.id } })
}

/** Принять вагоны: окно акта, где указывают принявшего и ответственных. */
function accept(act: Transfer | null) {
  open(act)
}

async function unaccept(act: Transfer | null) {
  if (!act) return
  actionError.value = null
  running.value = true
  try {
    await unacceptTransfer(act.id)
    Notify.create({ message: t('Приёмка отменена, акт ждёт приёма'), position: 'bottom' })
    bus.emit('state-refresh')
    await load()
  } catch (e) {
    actionError.value = shownError(e)
  } finally {
    running.value = false
  }
}

async function cancelAct(act: Transfer | null) {
  if (!act) return
  const done = await openDialog<true>(ActCancelDialog, { actId: act.id, number: act.number })
  if (!done) return
  Notify.create({ message: t('Акт отменён'), position: 'bottom' })
  bus.emit('state-refresh')
  await load()
}

async function reject(act: Transfer | null) {
  if (!act) return
  const done = await openDialog<Transfer>(ActRejectDialog, { actId: act.id })
  if (!done) return
  Notify.create({ message: t('В приёме отказано'), position: 'bottom' })
  bus.emit('state-refresh')
  await load()
}
</script>

<style scoped lang="scss">
.acts__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 0.5rem;
}
</style>
