<template>
  <DesktopFrame v-model:floating="panel.floating.value" :right-open="panel.open.value">
    <template #header>
      <h1 class="desktop-frame__title">{{ t('Передача вагонов') }}</h1>
      <div class="desktop-frame__actions">
        <q-btn
          unelevated
          no-caps
          color="primary"
          :disable="!!transferReason"
          :title="transferReason || undefined"
          @click="newAct"
        >
          {{ t('Оформить передачу') }}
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
        :subtitle="selected ? nodeName(selected.section) : ''"
        @close="panel.close"
      >
        <template v-if="selected">
          <SidePanelFields>
            <span>{{ t('Откуда') }}</span>
            <span>{{ transferPlaceText(transferFrom(selected)) }}</span>
            <span>{{ t('Куда') }}</span>
            <span>{{ transferPlaceText(transferTo(selected)) }}</span>
            <span>{{ t('Вагоны') }}</span>
            <span>{{ wagonsText(selected) }}</span>
            <span>{{ t('Состояние') }}</span>
            <span>
              <div v-for="line in actStateLines(selected)" :key="line">{{ line }}</div>
            </span>
            <template v-if="selected.kind === TransferKind.PLAN">
              <span>{{ t('Плановое время') }}</span>
              <span>{{ formatDateTime(selected.dt) }}</span>
              <template v-if="selected.transferredByUsr">
                <span>{{ t('Сдаёт') }}</span>
                <span><UserName :user="selected.transferredByUsr" /></span>
              </template>
              <template v-if="selected.receivedByUsr">
                <span>{{ t('Принимает') }}</span>
                <span><UserName :user="selected.receivedByUsr" /></span>
              </template>
            </template>
            <template v-else>
              <span>{{ t(giverCreated(selected) ? 'Сдал и оформил' : 'Сдал') }}</span>
              <span>
                <UserName v-if="selected.transferredByUsr" :user="selected.transferredByUsr" />
                • {{ formatDateTime(selected.dt) }}
              </span>
              <template v-if="selected.receivedByUsr && selected.receivedDt">
                <span>{{ t(receiverLabel(selected)) }}</span>
                <span>
                  <UserName :user="selected.receivedByUsr" />
                  • {{ formatDateTime(selected.receivedDt) }}
                </span>
              </template>
            </template>
            <template v-if="creatorSeparate(selected)">
              <span>{{ t('Оформил') }}</span>
              <span><UserName :user="selected.createdByUsr" /></span>
            </template>
            <template v-if="selected.comment">
              <span>{{ t('Основания, примечания') }}</span>
              <span>{{ selected.comment }}</span>
            </template>
            <template v-if="receiveComments(selected).length">
              <span>{{ t('Примечания приёма') }}</span>
              <span>
                <div v-for="line in receiveComments(selected)" :key="line">{{ line }}</div>
              </span>
            </template>
            <template v-if="selected.rejectReason">
              <span>{{ t('Причина отказа') }}</span>
              <span>{{ selected.rejectReason }}</span>
            </template>
          </SidePanelFields>
          <ErrorBox v-if="actions.error.value" :error="actions.error.value" />
          <!-- кнопки видны всегда; действие недоступно — неактивны, причина во всплывающей подсказке -->
          <div class="acts__actions">
            <q-btn
              v-for="(action, i) in actionsOf(selected.kind)"
              :key="action"
              unelevated
              no-caps
              color="primary"
              :outline="i > 0"
              :class="{ 'zs-soft-border': i > 0 }"
              :disable="actions.running.value || !!actionReason(action, selected)"
              :title="actionReason(action, selected) || undefined"
              @click="actions.run(action, selected)"
            >
              {{ t(ACTION_LABELS[action]) }}
            </q-btn>
          </div>
        </template>
      </SidePanel>
    </template>
  </DesktopFrame>
</template>

<script setup lang="ts">
import { computed, reactive, ref, shallowRef, useTemplateRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import UserName from '@/shared/components/UserName.vue'
import type { Transfer, TransferFilter } from '@/api/transfers'
import { fetchTransfers, transferFrom, transferTo } from '@/api/transfers'
import { t } from '@/boot/i18n'
import { provideBusy } from '@/shared/busy'
import CbButton from '@/shared/components/choice/CbButton.vue'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import FilterBar from '@/shared/components/FilterBar.vue'
import TextInput from '@/shared/components/form/TextInput.vue'
import PeriodPicker from '@/shared/components/period/PeriodPicker.vue'
import { useSearchFocus } from '@/shared/composables/searchFocus'
import { searchEsc } from '@/shared/composables/searchEsc'
import DataTable from '@/shared/components/table/DataTable.vue'
import type { RowMenuItem, TableSort } from '@/shared/components/table/types'
import { defineColumns } from '@/shared/components/table/types'
import { TransferKind, TransferPlanStatus } from '@/shared/constants/TransferPlan'
import { TransferStatus, RoleType } from '@/shared/constants/systemDicts'
import { dictManager } from '@/shared/dict/DictManager'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import { transferPlaceText } from '@/shared/transferPlace'
import { formatDateTime } from '@/shared/format'
import { roleReason } from '@/shared/roleReason'
import { loadCurrentUser } from '@/shared/user'
import DesktopFrame from '../frame/DesktopFrame.vue'
import SidePanel from '../frame/SidePanel.vue'
import SidePanelFields from '../frame/SidePanelFields.vue'
import { useSidePanel } from '../frame/useSidePanel'
import CellActLines from './cells/CellActLines.vue'
import CellActNumber from './cells/CellActNumber.vue'
import {
  actionReason,
  actionsOf,
  actStateLines,
  ACTION_LABELS,
  FACT_ACTIONS,
  isOverdue,
  PLAN_ACTIONS,
  receiveComments,
} from './transferStates'
import { useTransferActions } from './useTransferActions'
import { useKeptSelection, useKeptState } from '../frame/keptSelection'

/**
 * Передача вагонов между депо, станцией и парком отстоя (Ф-АКТ-02): планы и факты по актам, оформление новых,
 * отметка выполнения плана, приём вагонов, отказ и отмена (Ф-АКТ-06). Фильтр: номер вагона, состояние (по умолчанию —
 * запланированные и ожидающие приёма), период (плановое время, время сдачи или приёма; по умолчанию не задан). Переход
 * с номером вагона и периодом (?query=номер&from=дата&to=дата) — акты вагона за период в любом состоянии.
 */
const router = useRouter()
const route = useRoute()
const searchField = useTemplateRef<InstanceType<typeof TextInput>>('searchField')
useSearchFocus(searchField)
// общее ожидание страницы: спиннер на таблице — на всю цепочку загрузок
const busy = provideBusy()

// в фильтре состояния приёма и состояния плана — одним списком: у плана id сдвинут на PLAN_BASE
const PLAN_BASE = 100
const stateChoices = [
  { id: PLAN_BASE + TransferPlanStatus.WAITING, text: 'Запланирован' },
  { id: TransferStatus.PENDING, text: 'Ожидает приёма' },
  { id: TransferStatus.DONE, text: 'Принят' },
  { id: TransferStatus.REJECTED, text: 'Отказан' },
  { id: TransferStatus.CANCELLED, text: 'Отменён' },
  { id: PLAN_BASE + TransferPlanStatus.CANCELLED, text: 'План отменён' },
]

/** Участок акта; не задан — пусто. */
function nodeName(section: number | null): string {
  return section !== null ? dictManager.getValue('Section', section) : ''
}

/** Сдавший — сам оформитель. */
const giverCreated = (act: Transfer) => act.transferredByUsr?.id === act.createdByUsr.id

/** Принявший — сам оформитель. */
const receiverCreated = (act: Transfer) => !!act.receivedDt && act.receivedByUsr?.id === act.createdByUsr.id

/** Подпись принявшего: при отказе — «Отказал», иначе «Принял»; «и оформил», если это он оформил акт. */
function receiverLabel(act: Transfer): string {
  const rejected = act.wagons.every((w) => w.transferStatusType === TransferStatus.REJECTED)
  if (receiverCreated(act)) return rejected ? 'Отказал и оформил' : 'Принял и оформил'
  return rejected ? 'Отказал' : 'Принял'
}

/** Оформитель — третий: не сдавший и не принявший, его показывает отдельная строка «Оформил». */
const creatorSeparate = (act: Transfer) =>
  act.kind === TransferKind.PLAN || (!giverCreated(act) && !receiverCreated(act))

/**
 * Текст плашки под номером: у плана — «план», «план просрочен» или «план отменён», у отказанного и отменённого акта —
 * состояние; у остальных пусто.
 */
function badgeText(act: Transfer): string {
  if (act.kind === TransferKind.PLAN) {
    if (act.wagons.some(isOverdue)) return t('план просрочен')
    if (act.wagons.every((w) => w.planStatus === TransferPlanStatus.CANCELLED)) return t('план отменён')
    return t('план')
  }
  const all = (status: number) => act.wagons.every((w) => w.transferStatusType === status)
  if (all(TransferStatus.REJECTED)) return t('Отказан')
  return all(TransferStatus.CANCELLED) ? t('Отменён') : ''
}

/** Когда и кто сдал, в две строки; у плана — кто должен сдать и плановое время. */
function giverText(act: Transfer): string {
  const time = formatDateTime(act.dt)
  if (act.kind === TransferKind.FACT) return `${act.transferredByUsr?.name ?? ''}\n${time}`
  return `${act.transferredByUsr?.name ?? t('не указан')}\n${t('по плану {time}', { time })}`
}

/** Принял, в две строки: кто и когда, пока все вагоны не приняты или состояния разные — состояния вагонов. */
function acceptText(act: Transfer): string {
  const states = actStateLines(act)
  const answered = act.wagons.every(
    (w) => w.transferStatusType === TransferStatus.DONE || w.transferStatusType === TransferStatus.REJECTED,
  )
  if (states.length === 1 && answered && act.receivedByUsr && act.receivedDt) {
    return `${act.receivedByUsr.name}\n${formatDateTime(act.receivedDt)}`
  }
  return states.join('\n')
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
    field: 'section',
    title: 'Участок',
    width: 'minmax(8rem, 1fr)',
    sortable: true,
    format: (v) => nodeName(v as number | null),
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
    field: 'dt',
    title: 'Сдал',
    width: 'minmax(8rem, 1.2fr)',
    sortable: true,
    sortField: 'transferredDt',
    cell: CellActLines,
    format: (_, row) => giverText(row),
  },
  {
    field: 'receivedDt',
    title: 'Принял',
    width: 'minmax(9rem, 1.2fr)',
    sortable: true,
    cell: CellActLines,
    format: (_, row) => acceptText(row),
  },
])

// выбранные состояния — одним списком (stateChoices)
const filter = reactive({
  states: [PLAN_BASE + TransferPlanStatus.WAITING, TransferStatus.PENDING] as number[],
  query: '',
  from: null as string | null,
  to: null as string | null,
})
const apiFilter = (): TransferFilter => ({
  ...filter,
  states: filter.states.filter((s) => s < PLAN_BASE),
  planStates: filter.states.filter((s) => s > PLAN_BASE).map((s) => s - PLAN_BASE),
})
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
const actions = useTransferActions({ changed: load })

// передачу оформляют и планируют приёмщик, мастер депо и планировщик вагонов; администратор может всё
const transferReason = computed(() =>
  roleReason(
    [RoleType.RECEIVER, RoleType.MASTER, RoleType.WAGON_PLANNER],
    'Передачу оформляет мастер депо, приёмщик или планировщик вагонов',
  ),
)

/** С имуществом и без имущества: «3 вагона с имуществом, 1 без имущества»; в плане имущество может быть не указано. */
function wagonsText(act: Transfer): string {
  const withProperty = act.wagons.filter((w) => w.withProperty === true).length
  const without = act.wagons.filter((w) => w.withProperty === false).length
  const unknown = act.wagons.length - withProperty - without
  return [
    withProperty ? t('{n} вагонов с имуществом', withProperty) : '',
    without ? t('{n} вагонов без имущества', without) : '',
    unknown ? t('{n} вагонов', unknown) : '',
  ]
    .filter(Boolean)
    .join(', ')
}

// меню строки: те же действия и пояснения, что у кнопок панели акта, затем действие со списком «Оформить передачу»
const rowMenu: RowMenuItem<Transfer>[] = [
  { label: 'Просмотр', run: open },
  ...[...PLAN_ACTIONS, ...FACT_ACTIONS].map((action) => ({
    label: ACTION_LABELS[action],
    visible: (act: Transfer) => actionsOf(act.kind).includes(action),
    disabled: (act: Transfer) => actionReason(action, act),
    run: (act: Transfer) => void actions.run(action, act),
  })),
  { label: 'Оформить передачу', separator: true, disabled: () => transferReason.value, run: newAct },
]

async function load() {
  loadError.value = null
  try {
    await busy.run(async () => {
      const [list] = await Promise.all([
        fetchTransfers(apiFilter(), sort.value),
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
</script>

<style scoped lang="scss">
.acts__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 0.5rem;
}
</style>
