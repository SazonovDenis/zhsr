<template>
  <LoadSpinner v-if="busy.active.value" />

  <div v-if="ready" class="transfer">
    <div ref="main" class="transfer__body row no-wrap">
      <div class="transfer__act column no-wrap q-gutter-y-md q-px-sm" :class="{ 'transfer__act--step': step }">
        <FormField label="Участок">
          <CbList
            single
            placeholder="Выберите…"
            :disabled="!!act || fixedPlaces"
            :model-value="node"
            :values="nodes"
            @update:model-value="setNode($event as number | null)"
          />
          <InfoPanel v-if="foreignNode && !act" kind="warning" class="q-mt-xs">
            <span>{{ t('Это не ваш участок') }}</span
            ><template v-if="ownNodeName"
              >{{ ', ' + t('ваше депо в') + ' ' }}<span class="text-weight-bold">{{ ownNodeName }}</span></template
            >.
          </InfoPanel>
        </FormField>
        <FormField label="Откуда">
          <CbList
            single
            placeholder="Выберите…"
            :disabled="!node || placesLocked"
            :model-value="fromCode"
            :values="fromChoices"
            :source="placesLoad"
            @update:model-value="setFrom($event as string | null)"
          >
            <!-- строка списка в колонки: название и сколько вагонов там стоит; вид расположения — заголовок группы -->
            <template #option="{ item }">
              <div class="transfer__place">
                <span>{{ item.data?.name }}</span>
                <span class="transfer__place-count">{{ wagonsText(item.data?.count as number) }}</span>
              </div>
            </template>
          </CbList>
        </FormField>
        <FormField label="Куда">
          <CbList
            v-model="toCode"
            single
            placeholder="Выберите…"
            :disabled="!node || placesLocked"
            :values="toChoices"
            :source="placesLoad"
          >
            <template #option="{ item }">
              <div class="transfer__place">
                <span>{{ item.data?.name }}</span>
                <span class="transfer__place-count">{{ wagonsText(item.data?.count as number) }}</span>
              </div>
            </template>
          </CbList>
        </FormField>
        <!-- оформление и время — в одну строку -->
        <div class="transfer__when">
          <div class="row no-wrap items-start q-gutter-x-md">
            <FormField label="Оформление">
              <CbSegment
                single
                required
                :model-value="plan ? 'plan' : 'fact'"
                :values="layers"
                @update:model-value="setLayer($event === 'plan')"
              />
            </FormField>
            <FormField v-if="plan" label="Плановое время передачи">
              <DatePicker
                v-model="planTime"
                with-time
                date-text="Плановое время передачи"
                :disabled="!node || kind === 'view'"
              />
            </FormField>
            <FormField v-else label="Время акта">
              <DatePicker v-model="factTime" with-time date-text="Время акта" :disabled="!node || kind === 'view'" />
            </FormField>
          </div>
          <PastTimeNote v-if="plan && kind !== 'view'" :time="planTime" class="q-mt-xs" />
        </div>
        <!-- сдаёт по умолчанию тот, кто сдаёт; принявший — тот, кто принимает; другого выбирают из списка; в плане
             сдающего и принимающего можно не указывать -->
        <FormField :label="plan ? 'Кто сдаст вагоны' : 'Кто сдал вагоны'">
          <TransferPerson
            ref="giverField"
            v-model="giver"
            :load="() => fetchTransferUsers(node!, fromRole)"
            :load-key="fromCode ?? ''"
            :disabled="!fromCode"
            :locked="kind === 'view'"
            :node="actNode"
            :place="fromInfo"
            :role="fromRole"
          />
        </FormField>
        <FormField :label="plan ? 'Кто примет вагоны' : 'Кто принял вагоны'">
          <!-- двухшаговый акт: принимающий отметится сам, когда примет вагоны, поэтому вместо контрола — пояснение -->
          <TransferPerson
            v-if="receiverShown"
            ref="receiverField"
            v-model="receiver"
            :load="() => fetchTransferUsers(node!, toRole)"
            :load-key="toCode ?? ''"
            :disabled="!toCode"
            :locked="kind === 'view' && !accepting"
            :node="actNode"
            :place="toInfo"
            :role="toRole"
          />
          <TransferModeNote v-else-if="modeNote" :parts="modeParts" :warning="modeWarning" />
        </FormField>
        <FormField v-if="kind !== 'view'" label="Основания, примечания">
          <NoteInput v-model="comment" :rows="2" />
        </FormField>
        <FormField v-if="kind === 'view' && comment" label="Основания, примечания">
          <div>{{ comment }}</div>
        </FormField>
        <!-- примечания приёма: уже записанные и поле для нового приёма -->
        <FormField v-if="receiveNotes.length" label="Примечания приёма">
          <div v-for="line in receiveNotes" :key="line">{{ line }}</div>
        </FormField>
        <FormField v-if="accepting" label="Примечания к приёму">
          <NoteInput v-model="receiveComment" :rows="2" />
        </FormField>
        <!-- ответственные за вагоны акта («кому») назначаются сразу, при оформлении или приёме -->
        <FormField label="Ответственные за вагоны">
          <ResponsiblePicker
            v-model="responsible"
            :section="node"
            :disabled="!node || (kind === 'view' && !accepting)"
          />
        </FormField>
      </div>

      <!-- перед прицепкой вагон один: вместо таблицы — узкая колонка: прицепка, его данные, выбор «с имуществом / без
           имущества» -->
      <div
        v-if="step"
        class="transfer__act transfer__act--wagon column no-wrap q-gutter-y-md q-px-sm"
        :class="{ 'transfer__act--wagon-initial': asideWidth === STEP_ASIDE_INITIAL }"
      >
        <!-- прицепка, перед которой идёт передача -->
        <div class="column q-gutter-y-sm">
          <FieldLabel>{{ t('Запланированная прицепка') }}</FieldLabel>
          <!-- прицепка и вагон — в одной сетке: колонка подписей у них общей ширины -->
          <div class="transfer__step-fields">
            <SidePanelFields>
              <span>{{ t('К какому маршруту') }}</span>
              <span>{{ step.attach.tripRoute }}</span>
              <span>{{ t('На какой станции') }}</span>
              <span>{{ dictManager.getValue('Station', step.attach.station) }}</span>
              <span>{{ t('Время прицепки') }}</span>
              <span>{{ formatDateTime(step.attach.dt) }}</span>
            </SidePanelFields>
            <template v-if="stepWagon">
              <q-separator />
              <SidePanelFields>
                <span>{{ t('Вагон') }}</span>
                <span class="zs-mono text-weight-bold">{{ stepWagon.number }}</span>
                <span>{{ t('Тип вагона') }}</span>
                <span>{{ dictManager.getValue('WagonType', stepWagon.wagonType) }}</span>
                <span>{{ t('Модель') }}</span>
                <span>{{ dictManager.getValue('WagonModel', stepWagon.modelType) }}</span>
                <template v-if="plannedLines(stepWagon)">
                  <span>{{ t('Запланировано') }}</span>
                  <span class="transfer__planned">{{ plannedLines(stepWagon) }}</span>
                </template>
              </SidePanelFields>
            </template>
          </div>
        </div>
        <div v-if="stepWagon"><CellTransferProperty :row="stepWagon" /></div>
      </div>
      <div v-else class="transfer__list">
        <!-- переключатель вне GroupTitle: подпись группы задаёт жирный шрифт -->
        <div class="row items-center no-wrap q-mb-sm">
          <GroupTitle>
            <span>{{ t('Вагоны') }}</span>
            <span class="zs-sub text-weight-regular">{{ selText }}</span>
          </GroupTitle>
          <!-- прижат вправо -->
          <q-space />
          <CbSegment v-model="viewMode" single required :values="viewModes" class="q-ml-md" />
        </div>
        <template v-if="viewMode === 'wagons'">
          <!-- поиск по номеру — как в прицепке -->
          <FilterBar class="transfer__filter">
            <TextInput
              ref="searchField"
              v-model="search"
              placeholder="Номер вагона"
              width="8.8rem"
              @keydown.down.prevent="dataTable?.focus()"
              @keydown.esc="searchEsc($event, search, () => (search = ''))"
            />
          </FilterBar>
          <DataTable
            ref="dataTable"
            v-model:selected="focused"
            deselect
            :columns="columns"
            :rows="shownWagons"
            row-key="id"
            :loading="wagonsBusy || searchBusy"
            :empty="emptyText"
            @keydown.esc="searchEsc($event, search, () => (search = ''))"
          />
        </template>
        <!-- расписание: таймлайн отмеченных вагонов с будущей передачей, а пока никто не отмечен - всех вагонов списка -->
        <WagonTimelinePanel
          v-else-if="scheduleQuery"
          :query="scheduleQuery"
          :operation-at="operationAt"
          period
          class="transfer__schedule"
        >
          <!-- «с имуществом / без имущества» - тот же выбор, что под вагоном в таблице -->
          <template #wagon="{ wagon }">
            <CellTransferProperty v-if="kind !== 'view' && wagonById(wagon)" :row="wagonById(wagon)!" class="q-mt-xs" />
          </template>
        </WagonTimelinePanel>
      </div>

      <!-- расписание выбранного вагона — справа от списка, как в прицепке; разделитель меняет ширину панели -->
      <template v-if="viewMode === 'wagons'">
        <div class="transfer__splitter" @pointerdown="startResize" />
        <div
          ref="aside"
          class="transfer__aside column no-wrap q-pa-sm"
          :class="{ 'transfer__aside--shrink': step }"
          :style="{ width: `${asideWidth}%` }"
        >
          <WagonTimelinePanel
            v-if="focusedQuery"
            :query="focusedQuery"
            :operation-at="operationAt"
            hide-wagon
            class="transfer__timeline"
          />
          <div v-else-if="pickedIds.size === 0" class="transfer__empty col column flex-center">
            {{ t('Выберите вагон') }}
          </div>
          <!-- расписание — вверху панели, проблемы — всегда внизу -->
          <div class="transfer__spacer" />
          <TransferIssues
            v-model:focused="focused"
            :notes="wagonNotes"
            :picked="pickedIds"
            :conflicts-title="step ? 'Конфликт планов из-за передачи' : undefined"
          />
        </div>
      </template>
    </div>

    <!-- блокер всей передачи: сдавший, принявший, ответственные; проблемы вагонов — в панели справа -->
    <InfoPanel v-if="commonBlocker" kind="error" subtitle="Невозможно выполнить" class="q-mt-sm">
      {{ commonBlocker }}
    </InfoPanel>
    <ErrorBox v-if="problemsError" :error="problemsError" class="q-mt-sm" />
    <ErrorBox v-if="error" :error="error" class="q-mt-sm" />
    <ErrorBox v-if="actions.error.value" :error="actions.error.value" class="q-mt-sm" />

    <!-- пояснение и кнопки внизу, как в диалогах; шаг перед прицепкой — кнопки у диалога -->
    <div v-if="!step" class="transfer__footer row items-center no-wrap q-pt-md q-gutter-x-md">
      <div class="transfer__hint zs-hint col">
        <div v-if="kind !== 'view' || accepting">{{ responsibleNote }}</div>
        <div v-if="okHint">{{ okHint }}</div>
      </div>
      <!-- кто кому сдаёт — справа, перед кнопками; у двухшагового акта — вместо поля принявшего -->
      <TransferModeNote v-if="footerNote" v-bind="footerNote" />
      <!-- действия над отмеченными вагонами акта: кнопки видны всегда, причина недоступности — в подсказке -->
      <q-btn
        v-for="action in viewActions"
        :key="action"
        unelevated
        outline
        no-caps
        color="primary"
        class="zs-soft-border"
        :disable="running || actions.running.value || !!pickedReason(action)"
        :title="pickedReason(action) || undefined"
        @click="actions.run(action, act!, pickedRecords)"
      >
        {{ t(ACTION_LABELS[action]) }}
      </q-btn>
      <q-btn unelevated no-caps color="primary" :disable="!canSave" :title="okHint || undefined" @click="save">
        {{ t(okText) }}
      </q-btn>
      <q-btn
        v-if="kind === 'view'"
        unelevated
        outline
        no-caps
        color="primary"
        class="zs-soft-border"
        @click="emit('back')"
      >
        {{ t('Закрыть') }}
      </q-btn>
    </div>
  </div>
</template>

<script setup lang="ts">
import { date, Notify } from 'quasar'
import { computed, provide, ref, shallowRef, useTemplateRef, watch } from 'vue'
import type { LocationQuery } from 'vue-router'

import type {
  Transfer,
  TransferDraft,
  TransferPlace,
  TransferPreview,
  TransferRecord,
  TransferWagon,
} from '@/api/transfers'
import {
  acceptTransfer,
  createTransfer,
  editTransfer,
  fetchTransfer,
  fetchTransferActWagons,
  fetchTransferPlaces,
  fetchTransferPreview,
  fetchTransferUsers,
  fetchTransferWagons,
  fetchTransferWagonsByNumber,
  transferFrom,
  transferTo,
} from '@/api/transfers'
import { t } from '@/boot/i18n'
import { bus } from '@/shared/bus'
import { provideBusy } from '@/shared/busy'
import CbList from '@/shared/components/choice/CbList.vue'
import type { TimelineCandidate, TimelineQuery, WagonCandidate } from '@/api/timeline'
import { TimelineCause } from '@/api/timeline'
import type { ChoiceItem } from '@/shared/components/choice/choice'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import FilterBar from '@/shared/components/FilterBar.vue'
import NoteInput from '@/shared/components/form/NoteInput.vue'
import TextInput from '@/shared/components/form/TextInput.vue'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import FieldLabel from '@/shared/components/form/FieldLabel.vue'
import FormField from '@/shared/components/form/FormField.vue'
import LoadSpinner from '@/shared/components/LoadSpinner.vue'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import DatePicker from '@/shared/components/period/DatePicker.vue'
import PastTimeNote from '@/shared/components/form/PastTimeNote.vue'
import { TransferKind } from '@/shared/constants/TransferPlan'
import { TransferStatus, RoleType } from '@/shared/constants/systemDicts'
import DataTable from '@/shared/components/table/DataTable.vue'
import { defineColumns } from '@/shared/components/table/types'
import type { Column } from '@/shared/components/table/types'
import { compareText, formatDateTime, isoDateTime } from '@/shared/format'
import { dictManager } from '@/shared/dict/DictManager'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import { msgPhrase } from '@/shared/trains/msgPhrase'
import type { Phrase } from '@/shared/trains/phrase'
import { phraseText, upperFirst } from '@/shared/trains/phrase'
import { searchEsc } from '@/shared/composables/searchEsc'
import { useSearchFocus } from '@/shared/composables/searchFocus'
import { useLoad } from '@/shared/loadable'
import {
  placeCode,
  placeKind,
  placeName,
  placeOfCode,
  placeSection,
  sectionPlaceList,
  transferPlaceText,
} from '@/shared/transferPlace'
import { planProblemPhrase } from '@/shared/trains/wagonProblemText'
import { currentUser, hasRole, loadCurrentUser } from '@/shared/user'
import { locationColumn, pickColumn, stateColumn, wagonColumn } from '../wagons/compositionColumns'
import CellTransferFeasibility from './cells/CellTransferFeasibility.vue'
import CellTransferPick from './cells/CellTransferPick.vue'
import CellTransferProperty from './cells/CellTransferProperty.vue'
import CellTransferRecord from './cells/CellTransferRecord.vue'
import CellTransferWagon from './cells/CellTransferWagon.vue'
import TransferIssues from './TransferIssues.vue'
import TransferModeNote from './TransferModeNote.vue'
import TransferPerson from './TransferPerson.vue'
import InfoPanel from '@/shared/components/InfoPanel.vue'
import SidePanelFields from '../frame/SidePanelFields.vue'
import type { WagonNotes } from '../trains/couplingPanel'
import { useAsideResize } from '../trains/useAsideResize'
import WagonTimelinePanel from '../trains/WagonTimelinePanel.vue'
import ResponsiblePicker from '@/shared/wagons/ResponsiblePicker.vue'
import { TRANSFER_CHOICE, TRANSFER_PICK } from './transferChoice'
import type { TransferAction } from './transferStates'
import type { TransferStep, TransferStepValue } from './transferStep'
import { actionReason, ACTION_LABELS, deviationText, fitting, receiveComments, recordStateText } from './transferStates'
import { useTransferActions } from './useTransferActions'

/**
 * Содержимое передачи вагонов (Ф-АКТ-02) — для страницы (TransferPage) и диалога передачи перед прицепкой
 * (TransferStepDialog): оформление плана или факта, отметка выполнения плана, исправление плана,
 * приём и просмотр акта. Маршрут acts/new — оформление; с запросом mark=номер акта или edit=номер акта и rows=id записей
 * через запятую — отметка выполнения или исправление этих планов; acts/:id — акт из списка: вагоны отмечены все,
 * действия внизу выполняются над отмеченными; если акт ждёт приёма и текущий сотрудник может принять, меняются
 * принявший и ответственные.
 *
 * Оформление: откуда и куда — разные расположения одного узла (станции участка, их депо и парки отстоя; станция без
 * участка — узел из одной станции); между участками вагоны передаются только рейсом. Факт принимающей стороны,
 * планировщика вагонов и администратора проводится сразу, с указанием, кто сдал и кто принял вагоны; факт передающей
 * стороны ждёт приёма. План расположение вагонов не меняет, сдающего и принимающего в нём можно не указывать.
 * Сервер проверяет все вагоны списка: колонка «Выполнимость», подробно — в панели справа под расписанием. Запрос страницы может заранее задать передачу: from и to —
 * коды расположений (shared/transferPlace.ts), wagons — номера вагонов через запятую, которые таблица показывает одни,
 * без отметки, пока «откуда» — из запроса, only — номера вагонов через запятую, которые таблица показывает одни, без
 * отметки, а участок, откуда и куда не меняются. Проверки — на сервере.
 *
 * Вид: слева поля акта, справа таблица вагонов; при оформлении под данными вагона — «с имуществом / без имущества»,
 * выбор отмечает вагон; у акта из списка — отметка и колонка «Передача» / «Приём» с состоянием записи вагона. Внизу —
 * кнопки.
 *
 * step — передача одного вагона фактом перед его прицепкой: вместо таблицы — данные вагона и прицепки, выбор имущества,
 * справа — его расписание; участок, откуда, куда и оформление не меняются,
 * проверяет её окно прицепки вместе с остальными операциями вагона (step.check), кнопок нет, ничего не сохраняется —
 * диалог забирает введённое через apply().
 *
 * @prop params параметры запроса страницы
 * @prop id     акт из списка; null — оформление, отметка или исправление
 */
const props = withDefaults(defineProps<{ params?: LocationQuery; id?: number | null; step?: TransferStep | null }>(), {
  params: () => ({}),
  id: null,
  step: null,
})
const emit = defineEmits<{ back: [] }>()
// общее ожидание страницы: спиннер на месте содержимого — на всю цепочку загрузок
const busy = provideBusy()

const query = props.params
// у открытого окна шаг не меняется
const step = props.step
const str = (v: unknown) => (typeof v === 'string' && v ? v : null)

// акт из списка: маршрут acts/:id; отметка и исправление плана — запрос mark или edit; иначе оформление новой передачи
const viewId = props.id
const markId = viewId === null && query.mark ? Number(query.mark) : null
const editId = viewId === null && query.edit ? Number(query.edit) : null
const actId = viewId ?? markId ?? editId
const kind: 'new' | 'mark' | 'edit' | 'view' =
  viewId !== null ? 'view' : markId !== null ? 'mark' : editId !== null ? 'edit' : 'new'
const act = ref<Transfer | null>(null)
// отмечаемые или исправляемые планы: записи акта из запроса rows
const rowIds = new Set(
  String(query.rows ?? '')
    .split(',')
    .map(Number),
)
const planRecords = computed(() =>
  kind === 'mark' || kind === 'edit' ? (act.value?.wagons.filter((w) => rowIds.has(w.id)) ?? []) : [],
)
// слой передачи: true — план, false — факт
const plan = ref(kind === 'edit')

// выбранный участок — id справочника Section; пока не выбран, остальные поля акта недоступны
const node = ref<number | null>(null)
const fromCode = ref<string | null>(step?.from ?? str(query.from))
const toCode = ref<string | null>(step?.to ?? str(query.to))
const INPUT_FORMAT = 'YYYY-MM-DDTHH:mm'
const nextHour = () => {
  const next = new Date()
  next.setHours(next.getHours() + 1, 0, 0, 0)
  return next
}
const factTime = ref<string | null>(
  date.formatDate(step ? new Date(step.value?.dt ?? step.dt) : new Date(), INPUT_FORMAT),
)
const planTime = ref<string | null>(date.formatDate(nextHour(), INPUT_FORMAT))
const time = computed(() => (plan.value ? planTime.value : factTime.value))
const comment = ref(step?.value?.comment ?? '')
const receiveComment = ref('')
// вагон, выбранный в таблице: его расписание — в панели справа
const focused = ref<number | null>(step?.wagon ?? null)
const main = useTemplateRef<HTMLElement>('main')
const aside = useTemplateRef<HTMLElement>('aside')
// перед прицепкой расписание вначале занимает всё место, которое оставляют колонки полей; после разделителя ширина
// всегда меньше начальной (max), поэтому по ней видно, что разделитель ещё не двигали
const STEP_ASIDE_INITIAL = 100
const { asideWidth, startResize } = useAsideResize(main, aside, step ? { initial: STEP_ASIDE_INITIAL, max: 90 } : {})
const viewMode = ref<'wagons' | 'schedule'>('wagons')
const viewModes: ChoiceItem[] = [
  { id: 'wagons', text: 'Вагоны' },
  { id: 'schedule', text: 'Расписание' },
]
const giver = ref<number | null>(null)
const wagons = shallowRef<TransferWagon[]>([])
// отмеченные вагоны: номер → с имуществом; с имуществом или без, пользователь выбирает сам
const chosen = ref<Record<string, boolean>>(step?.value ? { [step.number]: step.value.withProperty } : {})
// wagons: показать в таблице только эти вагоны (номера через запятую), не отмечая их, пока «откуда» — из запроса
const listed = query.wagons ? new Set(String(query.wagons).split(',')) : null
const listedFrom = fromCode.value
// only: показать в таблице только эти вагоны (номера через запятую), не отмечая их
const only = query.only ? new Set(String(query.only).split(',')) : null
// открыто с only (из формирования рейса) или перед прицепкой: участок, откуда и куда заданы и не меняются
const fixedPlaces = only !== null || step !== null
// откуда и куда не меняются: заданы запросом, планом, который отмечают, или показанным актом
const placesLocked = fixedPlaces || kind === 'mark' || kind === 'view'
const selected = computed(() => Object.keys(chosen.value))
provide(TRANSFER_CHOICE, {
  chosen,
  get plan() {
    return plan.value
  },
  set(number, withProperty) {
    const next = { ...chosen.value }
    if (withProperty === null) delete next[number]
    else next[number] = withProperty
    chosen.value = next
  },
  notesOf: (wagon) => notesById.value.get(wagon),
})

// отмеченные вагоны показанного акта — id вагонов; вначале все
const picked = ref(new Set<number>())
provide(TRANSFER_PICK, {
  isPicked: (wagon) => picked.value.has(wagon),
  toggle(wagon) {
    const next = new Set(picked.value)
    if (!next.delete(wagon)) next.add(wagon)
    picked.value = next
  },
})
const pickedRecords = computed<TransferRecord[]>(() => act.value?.wagons.filter((w) => picked.value.has(w.wagon)) ?? [])
const ready = ref(false)
const running = ref(false)
const wagonsBusy = ref(false)
const error = ref<ShownError | null>(null)

const from = computed(() => placeOfCode(fromCode.value))
const to = computed(() => placeOfCode(toCode.value))
/** Передача, которую готовит окно: на таймлайне она встаёт в полосы, как записанный план. */
const candidate = computed<TimelineCandidate | null>(() =>
  time.value
    ? {
        cause: TimelineCause.TRANSFER,
        dt: isoDateTime(new Date(time.value)),
        fromStation: from.value.station,
        fromDepot: from.value.depot,
        fromYard: from.value.yard,
        toStation: to.value.station,
        toDepot: to.value.depot,
        toYard: to.value.yard,
      }
    : null,
)
// роли сторон: со станции и на станцию работает приёмщик, из депо и парка отстоя и в них — мастер депо
const fromRole = computed(() => (from.value.station !== null ? RoleType.RECEIVER : RoleType.MASTER))
const toRole = computed(() => (to.value.station !== null ? RoleType.RECEIVER : RoleType.MASTER))

// участки, в которых есть депо или парк отстоя: акт передаёт вагоны между расположениями одного участка
const nodeList = computed(() => {
  const res = new Map<number, string>()
  if (!ready.value) return res
  for (const r of [...dictManager.getList('Depot'), ...dictManager.getList('Yard')]) {
    const section = (r as { section?: number | null }).section
    if (section && !res.has(section)) res.set(section, dictManager.getValue('Section', section))
  }
  return res
})
// участок акта для предупреждения «сотрудник должен находиться в …»
const actNode = computed(() => {
  const name = node.value ? nodeList.value.get(node.value) : null
  return name ? { section: true, name } : null
})
// выбран участок, не совпадающий с участком принадлежности текущего пользователя (у кого принадлежности нет, например
// у администратора, — не с чем сравнивать)
const ownNode = computed(() => currentUser.value?.section ?? null)
const foreignNode = computed(() => !!node.value && ownNode.value !== null && node.value !== ownNode.value)
const ownNodeName = computed(() => (ownNode.value ? dictManager.getValue('Section', ownNode.value) : ''))
// локация «откуда» и «куда» для списков сотрудников: название («депо Астана») и станция, если это станция
function placeInfo(p: TransferPlace) {
  const kind = placeKind(p)
  if (kind === null) return null
  const label = `${dictManager.getValue('LocationKind', kind).toLowerCase()} ${placeName(p)}`
  return { label, station: p.station }
}
const fromInfo = computed(() => placeInfo(from.value))
const toInfo = computed(() => placeInfo(to.value))
const nodes = computed(() =>
  [...nodeList.value].map(([id, text]) => ({ id, text })).sort((a, b) => compareText(a.text, b.text)),
)

// сколько вагонов стоит в каждом расположении участка: код расположения → число; загрузка — выпадающего списка
// «Откуда»
const placeCounts = shallowRef<Record<string, number>>({})
const placesLoad = useLoad(async () => {
  const list = node.value ? await fetchTransferPlaces(node.value) : []
  placeCounts.value = Object.fromEntries(list.map((p) => [placeCode(p)!, p.wagonCount]))
})

// откуда — любое расположение участка (его станции, депо и парки отстоя), с числом вагонов в нём; куда — другое
// расположение участка
const places = computed(() => (ready.value && node.value ? sectionPlaceList(node.value) : []))
// вариант списка: в строке — название, вид расположения и сколько вагонов там стоит
function placeChoice(p: TransferPlace) {
  const id = placeCode(p)!
  const kind = dictManager.getValue('LocationKind', placeKind(p))
  const count = placeCounts.value[id] ?? 0
  return { id, text: transferPlaceText(p), group: kind, data: { name: placeName(p), count } }
}
const fromChoices = computed(() => places.value.map(placeChoice))
const toChoices = computed(() => places.value.filter((p) => placeCode(p) !== fromCode.value).map(placeChoice))

const isAdmin = computed(() => hasRole(currentUser.value, RoleType.ADMIN))
// планировщик вагонов действует за обе стороны в любом участке
const isPlanner = computed(() => hasRole(currentUser.value, RoleType.WAGON_PLANNER))
const bothSides = computed(() => isAdmin.value || isPlanner.value)

/**
 * Роль пользователя в факте: immediate — принимающая сторона, планировщик или администратор, передача проводится сразу;
 * pending — передающая сторона, акт ждёт приёма; null — роль не участвует. На станцию и со станции работает приёмщик,
 * в депо, в парк отстоя и из них — мастер депо; обе стороны — в участке своего депо.
 */
const mode = computed<'immediate' | 'pending' | null>(() => {
  const u = currentUser.value
  if (bothSides.value) return 'immediate'
  if (!fromCode.value || !toCode.value || u?.section == null || u.section !== node.value) return null
  if (hasRole(u, toRole.value)) return 'immediate'
  return hasRole(u, fromRole.value) ? 'pending' : null
})
const immediate = computed(() => mode.value === 'immediate')

const giverRoleName = computed(() => (from.value.station !== null ? 'приёмщик' : 'мастер депо'))
const takerName = computed(() => (to.value.station !== null ? 'приёмщик' : 'мастер депо'))
const myTakerName = computed(() =>
  isAdmin.value ? 'администратор' : isPlanner.value ? 'планировщик вагонов' : takerName.value,
)

// акт из списка ждёт приёма, и текущий сотрудник может принять
const accepting = computed(
  () =>
    kind === 'view' &&
    !!act.value?.canTake &&
    act.value.wagons.some((w) => w.transferStatusType === TransferStatus.PENDING),
)

const modeWarning = computed(() => kind !== 'view' && !mode.value)

// кто кому сдаёт, кусками: роли — жирным
const modeParts = computed<{ text: string; bold?: boolean }[]>(() => {
  const noRole = [
    { text: t('Ваша роль не участвует в такой передаче. Сдаёт со станции и принимает на станцию') + ' ' },
    { text: t('приёмщик'), bold: true },
    { text: ', ' + t('в депо и парк отстоя и из них') + ' — ' },
    { text: t('мастер депо'), bold: true },
    { text: '.' },
  ]
  if (kind === 'view') {
    if (accepting.value) {
      return [{ text: t('Вы принимаете вагоны как') + ' ' }, { text: t(myTakerName.value), bold: true }, { text: '.' }]
    }
    return plan.value || act.value?.receivedByUsr ? [] : [{ text: t('Принявший будет указан при приёме.') }]
  }
  if (!mode.value) return noRole
  if (plan.value) return [{ text: t('План не меняет расположение вагонов.') }]
  if (mode.value === 'immediate') {
    return [
      { text: t('Вы принимаете вагоны как') + ' ' },
      { text: t(myTakerName.value), bold: true },
      {
        text:
          '. ' +
          t(
            step
              ? 'Акт будет записан вместе с прицепкой, сразу принятым.'
              : 'Акт оформляется сразу принятым, вагоны перемещаются сразу.',
          ),
      },
    ]
  }
  return [
    { text: t('Передача состоит из двух шагов, акт получит статус «Ожидает приёма». Вы сдаёте вагоны как') + ' ' },
    { text: t(giverRoleName.value), bold: true },
    { text: '.\n' + t('Когда вагоны примет') + ' ' },
    { text: t(takerName.value), bold: true },
    { text: ', ' + t('будет указан принявший, и изменится расположение вагонов.') },
  ]
})

/** Есть что пояснить: «куда» выбрано. */
const modeNote = computed(() => !!toCode.value && modeParts.value.length > 0)

// заголовок: «Передача вагонов: станция → депо»; у акта из списка — «Акт № …»; пока «откуда» и «куда» не выбраны,
// без вида расположений
const title = computed<{ head: string; kinds: [string, string] | null }>(() => {
  const n = act.value?.number
  const head = !act.value
    ? t('Передача вагонов')
    : kind === 'mark'
      ? t('Выполнение плана, акт № {n}', { n })
      : kind === 'edit'
        ? t('План передачи, акт № {n}', { n })
        : t('Акт № {n}', { n })
  const kinds = [from.value, to.value].map((p) => placeKind(p))
  if (kinds[0] === null || kinds[1] === null) return { head, kinds: null }
  const [a, b] = kinds.map((k) => dictManager.getValue('LocationKind', k).toLowerCase()) as [string, string]
  return { head, kinds: [a, b] }
})

// кнопка — как в макете: кто оформляет и куда; у акта из списка — приём или отметка выполнения
const okText = computed(() => {
  if (kind === 'view') return plan.value ? ACTION_LABELS.mark : ACTION_LABELS.accept
  if (kind === 'edit') return 'Сохранить'
  if (plan.value) return 'Запланировать'
  const take = immediate.value
  if (to.value.depot !== null) return take ? 'Принять вагоны в депо' : 'Передать вагоны в депо'
  if (to.value.yard !== null) return take ? 'Принять вагоны в парк отстоя' : 'Передать вагоны в парк отстоя'
  if (to.value.station !== null) return take ? 'Принять вагоны на станцию' : 'Передать вагоны на станцию'
  return take ? 'Принять вагоны' : 'Передать вагоны'
})

// действия над отмеченными вагонами акта, кроме того, что на главной кнопке
const viewActions = computed<TransferAction[]>(() => {
  if (kind !== 'view' || !act.value) return []
  return plan.value ? ['edit', 'cancelPlan', 'restore'] : ['reject', 'unaccept', 'cancel', 'comment']
})

/** Почему действие над отмеченными вагонами недоступно; пусто — доступно. */
function pickedReason(action: TransferAction): string {
  if (!pickedRecords.value.length) return t('Отметьте вагоны')
  return actionReason(action, act.value!, pickedRecords.value)
}

/**
 * Передача окна вагонам ids, из них — только отмеченным, для расписания: сервер ставит её в полосу вагона, а если вагон к её времени не там,
 * — отдельной лентой. У отметки и исправления плана она заменяет этот план.
 */
function candidatesOf(ids: number[]): WagonCandidate[] {
  const op = candidate.value
  if (!op || kind === 'view') return []
  const own = ids.filter((id) => pickedIds.value.has(id))
  // перед прицепкой: передача — как у обычной передачи, только у отмеченного вагона; отцепка и прицепка окна
  // прицепки — всегда, такими же операциями окна
  if (step)
    return [
      ...own.map((wagon) => ({ wagon, candidate: op })),
      ...ids.flatMap((wagon) => step.others(op.dt).map((c) => ({ wagon, candidate: c }))),
    ]
  return own.map((wagon) => ({
    wagon,
    candidate: { ...op, replacePlan: planRecords.value.find((r) => r.wagon === wagon)?.id ?? null },
  }))
}
/** Расписание выбранного вагона; передача окна — только у отмеченного, как в прицепке. */
const focusedQuery = computed<TimelineQuery | null>(() =>
  focused.value === null
    ? null
    : {
        wagons: [focused.value],
        wagonCandidates: candidatesOf([focused.value]),
        operationAt: operationAt.value,
      },
)
/** Время передачи, которую готовит окно, ISO: выноска «Время операции» в расписании; у акта из списка — нет. */
const operationAt = computed(() => (kind !== 'view' && time.value ? isoDateTime(new Date(time.value)) : null))
// поиск по номеру — как в прицепке, вагон в любом расположении: видно, что он не там, где его ищут; отметки вагонов,
// которые поиск скрыл, остаются
const search = ref('')
/** Все вагоны, которые нашёл поиск, пока открыто окно, — по id. */
const foundRows = shallowRef(new Map<number, TransferWagon>())
/** Что нашёл последний поиск — id; поиск пуст — пусто. */
const foundIds = shallowRef(new Set<number>())
const searchBusy = ref(false)
/** Вагоны «откуда», найденные поиском и отмеченные из найденных раньше, по номеру. */
const allWagons = computed(() => {
  const base = new Set(wagons.value.map((w) => w.id))
  const extra = [...foundRows.value.values()].filter(
    (w) => !base.has(w.id) && (foundIds.value.has(w.id) || chosen.value[w.number] !== undefined),
  )
  if (!extra.length) return wagons.value
  return [...wagons.value, ...extra].sort((a, b) => a.number.localeCompare(b.number))
})
let searchSeq = 0
async function searchWagons() {
  const seq = ++searchSeq
  const number = search.value.trim()
  // вагоны показанного акта, его планов и окна из формирования рейса заданы: поиск — только среди них
  if (!number || !fromCode.value || kind !== 'new' || only || step) {
    foundIds.value = new Set()
    searchBusy.value = false
    return
  }
  searchBusy.value = true
  try {
    const list = await fetchTransferWagonsByNumber(number)
    if (seq !== searchSeq) return
    foundRows.value = new Map([...foundRows.value, ...list.map((w) => [w.id, w] as const)])
    foundIds.value = new Set(list.map((w) => w.id))
  } catch (e) {
    if (seq === searchSeq) error.value = shownError(e)
  } finally {
    if (seq === searchSeq) searchBusy.value = false
  }
}
watch(search, () => void searchWagons())
const dataTable = useTemplateRef<{ focus: () => void }>('dataTable')
const searchField = useTemplateRef<InstanceType<typeof TextInput>>('searchField')
useSearchFocus(searchField)
const shownWagons = computed(() => allWagons.value.filter((w) => w.number.includes(search.value.trim())))
/** Вагон, который передаётся перед прицепкой; ещё не загружен — null. */
const stepWagon = computed(() => (step ? (wagons.value[0] ?? null) : null))
/** Вагон списка по id. */
const wagonById = (id: number) => allWagons.value.find((w) => w.id === id)
/** Расписание: все вагоны списка; операция окна - только у отмеченных; пусто - null. */
const scheduleQuery = computed<TimelineQuery | null>(() => {
  const ids = shownWagons.value.map((w) => w.id)
  if (!ids.length) return null
  return {
    wagons: ids,
    wagonCandidates: candidatesOf(ids),
    operationAt: operationAt.value,
  }
})

const receiveNotes = computed(() => (act.value && kind === 'view' ? receiveComments(act.value) : []))

// запись вагона показанного акта
const recordOf = computed(() => new Map(act.value?.wagons.map((w) => [w.wagon, w])))

function recordText(wagon: number): string {
  const w = recordOf.value.get(wagon)
  if (!w) return ''
  const property =
    w.withProperty === null ? t('имущество не указано') : t(w.withProperty ? 'с имуществом' : 'без имущества')
  return [property, recordStateText(w), deviationText(w), w.rejectReason ?? w.cancelReason ?? '']
    .filter(Boolean)
    .join('\n')
}

/** «Запланировано»: приём по другому акту, которого ждёт вагон, и ближайший ожидающий план передачи — по строке. */
function plannedLines(w: TransferWagon): string {
  const pending = w.pendingAct
    ? `${upperFirst(t('ожидает приёма, акт № {n}', { n: w.pendingAct }))}, ${t(w.pendingWithProperty ? 'с имуществом' : 'без имущества')}`
    : ''
  return [pending, plannedText(w)].filter(Boolean).join('\n')
}

/** Ближайший ожидающий план передачи вагона. */
function plannedText(w: TransferWagon): string {
  if (!w.plannedDt) return ''
  const place = { station: w.plannedToStation, depot: w.plannedToDepot, yard: w.plannedToYard }
  const origin = { station: w.plannedFromStation, depot: w.plannedFromDepot, yard: w.plannedFromYard }
  const act = w.plannedActNumber ? ` • ${t('акт № {n}', { n: w.plannedActNumber })}` : ''
  return `${formatDateTime(w.plannedDt)} • ${transferPlaceText(origin)} → ${transferPlaceText(place)}${act}`
}

// колонки и их ширины — общие с составом поезда и экранами прицепки и отцепки (compositionColumns), и у акта из
// списка «Передача» / «Приём»: состояние записи вагона; ширина этой колонки — постоянная, чтобы колонки не прыгали по
// строкам
const columns = computed(() => {
  const list: Column<TransferWagon>[] = []
  if (kind === 'view') {
    const title = to.value.station !== null ? 'Приём' : 'Передача'
    // расположение и состояние — только у акта из списка: при оформлении их заменяет расписание вагона
    list.push(pickColumn<TransferWagon>(CellTransferPick), wagonColumn<TransferWagon>())
    list.push(locationColumn<TransferWagon>(), stateColumn<TransferWagon>(), {
      field: 'pendingAct',
      title,
      width: '16.2rem',
      cell: CellTransferRecord,
      format: (_, row) => recordText(row.id),
    })
  } else {
    // ширины хватает на «с имуществом / без имущества» под данными вагона; выбор отмечает вагон
    list.push(wagonColumn<TransferWagon>({ cell: CellTransferWagon, width: 'minmax(16.2rem, 0.7fr)' }))
    if (kind === 'new') {
      list.push({
        field: 'plannedDt',
        title: 'Запланировано',
        width: 'minmax(8rem, 0.8fr)',
        cellClass: 'transfer__planned',
        format: (_, row) => plannedLines(row),
      })
    }
    // что помешает передать вагон; поле — только ключ колонки
    list.push({
      field: 'lastFactDt',
      title: 'Выполнимость',
      width: 'minmax(7rem, 0.4fr)',
      cell: CellTransferFeasibility,
    })
  }
  return defineColumns<TransferWagon>(list)
})

const wagonsText = (n: number) => (n > 0 ? t('{n} вагонов', n) : t('Вагонов нет'))

// «выбрано 1 из 15»; пока ничего не выбрано, количество не пишется
const selText = computed(() => {
  const n = kind === 'view' ? picked.value.size : selected.value.length
  // отмеченные вагоны не из «откуда» — тоже в счёте
  const base = new Set(wagons.value.map((w) => w.id))
  const all = new Set([...base, ...(kind === 'view' ? [] : pickedIds.value)])
  return n > 0 ? t('выбрано {a} из {b}', { a: n, b: all.size }) : ''
})

const emptyText = computed(() => {
  if (!node.value) return t('Выберите участок')
  if (!fromCode.value) return t('Выберите, откуда передаются вагоны')
  if (search.value.trim()) return t('Нет вагонов по выбранному фильтру')
  return t('Вагонов нет')
})

// почему главная кнопка недоступна — подсказка на кнопке; пусто — можно
const okHint = computed(() => formHint.value || commonBlocker.value || wagonBlocker.value)
// поля не заполнены — почему; пусто — заполнены
const formHint = computed(() => {
  if (kind === 'view') {
    if (!act.value) return ''
    const reason = pickedReason(plan.value ? 'mark' : 'accept')
    if (reason || plan.value) return reason
    return receiver.value === null ? t('Укажите, кто принял вагоны') : ''
  }
  if (!fromCode.value || !toCode.value) return t('Выберите, откуда и куда передаются вагоны')
  if (!mode.value) return t('Ваша роль не участвует в такой передаче')
  if (!time.value) return t(plan.value ? 'Укажите плановое время' : 'Укажите время акта')
  if (selected.value.length === 0) return t(step ? 'Укажите, вагон с имуществом или без' : 'Отметьте вагоны')
  if (!plan.value && immediate.value && giver.value === null) return t('Укажите, кто сдал вагоны')
  if (!plan.value && immediate.value && receiver.value === null) return t('Укажите, кто принял вагоны')
  return ''
})
const canSave = computed(() => !running.value && !okHint.value)

// откуда берутся ответственные за вагоны
const responsibleNote = computed(() =>
  t(
    plan.value
      ? 'Ответственные за вагоны запоминаются в плане и предлагаются при отметке выполнения.'
      : 'Ответственные за вагоны назначаются всем отмеченным вагонам. В списке — сотрудники участка: по принадлежности и по тому, где они находятся сейчас.',
  ),
)

// ответственные за вагоны акта; никого — не назначены
const responsible = ref<number[]>(step?.value?.responsibleUsrs ?? [])

// сдаёт и принимает: сотрудники из списка
const receiver = ref<number | null>(null)
// кто по умолчанию: сдающий — вы, если вы сдаёте (двухшаговый акт); принявший — вы, если вы принимаете (одношаговый
// акт или приём), кроме администратора и планировщика: у них оба поля пустые. В плане по умолчанию никого. У отметки и
// исправления плана — указанные в нём
const giverDefault = computed(() => (!plan.value && mode.value === 'pending' ? (currentUser.value?.id ?? null) : null))
const receiverDefault = computed(() =>
  !plan.value && mode.value === 'immediate' && !bothSides.value ? (currentUser.value?.id ?? null) : null,
)
function applyDefaults() {
  // акт из списка: стороны заданы им самим
  if (kind === 'view') return
  const planned = planRecords.value[0]
  giver.value = planned?.transferredByUsr?.id ?? step?.value?.transferredByUsr ?? giverDefault.value
  receiver.value = planned?.receivedByUsr?.id ?? step?.value?.receivedByUsr ?? receiverDefault.value
}
// другое «куда», другая роль или слой — другие стороны: выбор сбрасывается к значениям по умолчанию
watch([toCode, mode, plan], applyDefaults)
// пользователь сменил условия новой передачи (откуда, куда, вид) — выбор начинается заново: сбрасываются отметки
// вагонов и стороны. Первый выбор «куда» — не смена: отметки, сделанные до него, остаются. Смена времени
// и отказ сервера отметок не снимают
watch([fromCode, toCode, plan], ([from, , layer], [fromBefore, toBefore, layerBefore]) => {
  if (kind !== 'new' || step) return
  if (from === fromBefore && layer === layerBefore && toBefore === null) return
  chosen.value = {}
  applyDefaults()
})

// переключатель «Фактом» / «Планом»: у отметки выполнения, исправления плана и акта из списка слой не меняется
const layerLocked = step !== null || kind !== 'new'
const layers: ChoiceItem[] = [
  { id: 'plan', text: 'Планом', disabled: layerLocked },
  { id: 'fact', text: 'Фактом', disabled: layerLocked },
]
function setLayer(value: boolean) {
  plan.value = value
  // у плана другие вагоны: ещё и те, что окажутся в «откуда» позже
  void loadWagons()
}

// принявший показывается полем: в оформлении — если передача проводится сразу или это план; у акта из списка — при
// приёме или если он указан; двухшаговый акт вместо поля показывает пояснение
const receiverShown = computed(() =>
  kind === 'view'
    ? accepting.value || !!act.value?.receivedByUsr || plan.value
    : plan.value || mode.value !== 'pending',
)

async function loadWagons() {
  // найденные вагоны тоже могли измениться
  void searchWagons()
  if (!fromCode.value) {
    wagons.value = []
    return
  }
  // вагоны отметки и исправления плана заданы записями акта и от «откуда» не зависят
  if (kind !== 'new') return
  wagonsBusy.value = true
  try {
    // вагон перед прицепкой ещё может быть не в «откуда»: туда его поставит отцепка — ищется по номеру
    wagons.value = step
      ? (await fetchTransferWagonsByNumber(step.number)).filter((w) => w.id === step.wagon)
      : await fetchTransferWagons(from.value, plan.value)
    if (only) wagons.value = wagons.value.filter((w) => only.has(w.number))
    if (listed && fromCode.value === listedFrom) wagons.value = wagons.value.filter((w) => listed.has(w.number))
  } catch (e) {
    error.value = shownError(e)
  } finally {
    wagonsBusy.value = false
  }
}

function setNode(value: number | null) {
  node.value = value
  placeCounts.value = {}
  void placesLoad.run()
  setFrom(null)
}

// новое «откуда»: другие вагоны и другие сдающие; «куда», совпавшее с ним, сбрасывается
function setFrom(value: string | null) {
  fromCode.value = value
  if (!toChoices.value.some((p) => p.id === toCode.value)) toCode.value = null
  // другое «откуда» — другие сдающие: список сотрудников нового расположения, выбор — по умолчанию
  applyDefaults()
  void loadWagons()
}

/** Показать акт из списка: поля, вагоны с отметками, ответственные; принимающему — он сам принявший по умолчанию. */
async function openAct(a: Transfer) {
  const list = await fetchTransferActWagons(a.id)
  act.value = a
  plan.value = a.kind === TransferKind.PLAN
  node.value = a.section
  fromCode.value = placeCode(transferFrom(a))
  toCode.value = placeCode(transferTo(a))
  const shownTime = date.formatDate(new Date(a.dt), INPUT_FORMAT)
  if (plan.value) planTime.value = shownTime
  else factTime.value = shownTime
  comment.value = a.comment ?? ''
  giver.value = a.transferredByUsr?.id ?? null
  wagons.value = list
  picked.value = new Set(a.wagons.map((w) => w.wagon))
  receiver.value = accepting.value && !bothSides.value ? (currentUser.value?.id ?? null) : (a.receivedByUsr?.id ?? null)
  const first = a.wagons.find((w) => w.transferStatusType === TransferStatus.PENDING) ?? a.wagons[0]
  responsible.value = (first?.usrs ?? []).map((u) => u.id)
}

/** Отметить выполнение или исправить планы акта: поля и вагоны — из его записей. */
async function openPlans(a: Transfer) {
  const list = await fetchTransferActWagons(a.id)
  act.value = a
  const records = planRecords.value
  const first = records[0]
  if (!first) return
  node.value = first.section
  fromCode.value = placeCode(transferFrom(first))
  toCode.value = placeCode(transferTo(first))
  planTime.value = date.formatDate(new Date(first.dt), INPUT_FORMAT)
  comment.value = a.comment ?? ''
  const ids = new Set(records.map((w) => w.wagon))
  wagons.value = list.filter((w) => ids.has(w.id))
  chosen.value = Object.fromEntries(
    records.filter((w) => w.withProperty !== null).map((w) => [w.number, w.withProperty!]),
  )
  responsible.value = first.usrs.map((u) => u.id)
  applyDefaults()
}

void busy
  .run(async () => {
    const [user, loadedAct] = await Promise.all([
      loadCurrentUser(),
      actId !== null ? fetchTransfer(actId) : Promise.resolve(null),
      dictManager.prepareDicts(
        'Station',
        'Section',
        'Branch',
        'Organization',
        'Depot',
        'Yard',
        'LocationKind',
        'Role',
        'WagonType',
        'WagonModel',
        'WagonState',
      ),
    ])
    if (loadedAct) {
      if (kind === 'view') await openAct(loadedAct)
      else await openPlans(loadedAct)
      ready.value = true
      void placesLoad.run()
      return
    }
    // участок — по заданному «откуда», иначе участок принадлежности сотрудника
    node.value = (fromCode.value ? placeSection(from.value) : null) ?? user.section ?? null
    applyDefaults()
    ready.value = true
    void placesLoad.run()
    await loadWagons()
  })
  .catch((e: unknown) => (error.value = shownError(e)))

const actions = useTransferActions({
  changed: async () => openAct(await fetchTransfer(actId!)),
})

/** Передача, как её сейчас задают поля страницы. */
function draft(): TransferDraft {
  return {
    fromStation: from.value.station,
    fromDepot: from.value.depot,
    fromYard: from.value.yard,
    toStation: to.value.station,
    toDepot: to.value.depot,
    toYard: to.value.yard,
    fact: !plan.value,
    dt: time.value,
    transferredByUsr: giver.value,
    receivedByUsr: receiver.value,
    comment: comment.value,
    wagons: allWagons.value
      .filter((w) => chosen.value[w.number] !== undefined)
      .map((w) => ({
        wagon: w.id,
        withProperty: chosen.value[w.number]!,
        plan: planRecords.value.find((r) => r.wagon === w.id)?.id ?? null,
      })),
    responsibleUsrs: responsible.value,
  }
}

/** Данные передачи перед прицепкой по полям окна; незаполненное — null. */
function stepValue(d: TransferDraft): Omit<TransferStepValue, 'giver' | 'receiver'> {
  return {
    dt: isoDateTime(new Date(d.dt!)),
    withProperty: d.wagons[0]?.withProperty ?? true,
    transferredByUsr: d.transferredByUsr,
    receivedByUsr: d.receivedByUsr,
    comment: d.comment,
    responsibleUsrs: d.responsibleUsrs,
  }
}
const giverField = useTemplateRef<InstanceType<typeof TransferPerson>>('giverField')
const receiverField = useTemplateRef<InstanceType<typeof TransferPerson>>('receiverField')
/** Введённая передача перед прицепкой; что-то не заполнено или сервер её не примет — null (причина — okHint). */
function apply(): TransferStepValue | null {
  if (!canSave.value) return null
  return { ...stepValue(draft()), giver: giverField.value?.name ?? '', receiver: receiverField.value?.name ?? '' }
}

// проверка сервера: все вагоны списка, не только отмеченные, — видно заранее, что помешает вагону; «куда» ещё не
// выбрано — конфликты с планами, которым вагон нужен в «откуда»
const preview = shallowRef<TransferPreview | null>(null)
const problemsError = ref<ShownError | null>(null)
const previewQuery = computed<TransferDraft | null>(() => {
  if (kind === 'view' || wagonsBusy.value || !fromCode.value || !time.value) return null
  if (!allWagons.value.length) return null
  return {
    ...draft(),
    comment: '',
    // «с имуществом / без» выбирают отметкой вагона, на проверку выбор не влияет: у неотмеченного его ещё нет
    wagons: allWagons.value.map((w) => ({
      wagon: w.id,
      withProperty: true,
      plan: planRecords.value.find((r) => r.wagon === w.id)?.id ?? null,
    })),
  }
})
let previewSeq = 0
watch(
  () => JSON.stringify(previewQuery.value),
  async () => {
    const seq = ++previewSeq
    const body = previewQuery.value
    problemsError.value = null
    if (!body) {
      preview.value = null
      return
    }
    try {
      const res = step ? await step.check(stepValue(body)) : await fetchTransferPreview(body)
      if (seq === previewSeq) preview.value = res
    } catch (e) {
      if (seq !== previewSeq) return
      preview.value = null
      problemsError.value = shownError(e)
    }
  },
  { immediate: true },
)

/** Блокеры и конфликты планов вагонов списка; передать нельзя — конфликтов планов после передачи нет. */
const wagonNotes = computed<WagonNotes[]>(() => {
  const res = preview.value
  if (!res) return []
  const conflicts = new Map<number, Phrase[]>()
  for (const row of res.problems)
    for (const p of row.problems)
      conflicts.set(p.wagon.id, [...(conflicts.get(p.wagon.id) ?? []), planProblemPhrase(row, p, false)])
  return res.wagons.map((c) => ({
    wagon: c.wagon,
    number: wagonById(c.wagon)?.number ?? String(c.wagon),
    notes: c.blockers.length ? [] : [...c.warnings.map(msgPhrase), ...(conflicts.get(c.wagon) ?? [])],
    blockers: c.blockers.map(msgPhrase),
  }))
})
const notesById = computed(() => new Map(wagonNotes.value.map((g) => [g.wagon, g])))
/** Отмеченные вагоны — id. */
const pickedIds = computed(
  () => new Set(allWagons.value.filter((w) => chosen.value[w.number] !== undefined).map((w) => w.id)),
)
/** Блокер всей передачи словами; поля ещё не заполнены — об этом говорит подсказка кнопки. */
const commonBlocker = computed(() =>
  preview.value?.blocker && !formHint.value ? upperFirst(phraseText(msgPhrase(preview.value.blocker))) : '',
)
/** Первый блокер отмеченных вагонов: «Вагон N: причина»; нет — пусто. */
const wagonBlocker = computed(() => {
  const g = wagonNotes.value.find((n) => pickedIds.value.has(n.wagon) && n.blockers?.length)
  return g ? t('Вагон {number}: {reason}', { number: g.number, reason: upperFirst(phraseText(g.blockers![0]!)) }) : ''
})

/** Принять отмеченные вагоны акта с указанным принявшим и ответственными; остались ждущие приёма — акт на месте. */
async function accept() {
  const a = act.value!
  const updated = await acceptTransfer(a.id, {
    transferWagons: fitting('accept', pickedRecords.value).map((w) => w.id),
    responsibleUsrs: responsible.value,
    receivedByUsr: receiver.value,
    comment: receiveComment.value,
  })
  receiveComment.value = ''
  Notify.create({ message: t('Вагоны приняты'), type: 'positive', position: 'bottom' })
  bus.emit('state-refresh')
  if (updated.wagons.some((w) => w.transferStatusType === TransferStatus.PENDING)) await openAct(updated)
  else emit('back')
}

/** Оформить новую передачу, выполнение плана или исправление плана. */
async function store() {
  if (kind === 'edit') {
    await editTransfer(editId!, draft())
    Notify.create({ message: t('План сохранён'), type: 'positive', position: 'bottom' })
  } else {
    const created = await createTransfer(draft())
    Notify.create({
      message: plan.value
        ? t('Передача запланирована')
        : created.wagons.every((w) => w.transferStatusType === TransferStatus.DONE)
          ? t('Акт оформлен, вагоны приняты')
          : t('Акт оформлен и ожидает приёма'),
      type: 'positive',
      position: 'bottom',
    })
  }
  bus.emit('state-refresh')
  emit('back')
}

async function save() {
  // показанный план: главная кнопка ведёт на отметку выполнения
  if (kind === 'view' && plan.value) {
    await actions.run('mark', act.value!, pickedRecords.value)
    return
  }
  error.value = null
  running.value = true
  try {
    if (kind === 'view') await accept()
    else await store()
  } catch (e) {
    error.value = shownError(e)
    // пока передача оформлялась, вагон мог уйти в другой акт или в другое расположение: список — заново
    if (kind === 'new') void loadWagons()
  } finally {
    running.value = false
  }
}

/** Пояснение «кто кому сдаёт» для нижней панели; нечего показать или оно стоит вместо поля принявшего — null. */
const footerNote = computed(() =>
  modeNote.value && receiverShown.value ? { parts: modeParts.value, warning: modeWarning.value } : null,
)

defineExpose({ title, okHint, footerNote, apply })
</script>

<style scoped lang="scss">
// таймлайн выбранного вагона по высоте содержимого, без прокрутки: прокручивается панель
.transfer__timeline {
  flex: none;

  // сам таймлайн не сжимается и по вертикали не прокручивается
  :deep(.wt-panel__view) {
    flex: none;
  }

  :deep(.wt) {
    overflow-y: hidden;
  }
}

.transfer {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
}

.transfer__body {
  flex: 1;
  min-height: 0;
}

// ширины хватает на «Оформление» и время в одну строку, с полосой прокрутки
.transfer__act {
  flex: none;
  width: 24rem;
  margin-right: 1.3rem;
  min-height: 0;
  overflow-y: auto;
}

// пояснение внизу, как в диалогах
.transfer__hint {
  min-width: 16rem;
}

// перед прицепкой колонка акта — ровно по строке «Оформление» и «Время акта»: остальные поля ширину не задают.
// Место под полосу прокрутки занято всегда и служит частью промежутка справа
.transfer__act--step {
  width: min-content;
  margin-right: 0.3rem;
  scrollbar-gutter: stable;

  > :not(.transfer__when) {
    contain: inline-size;
  }
}

// данные вагона перед прицепкой: наименьшей ширины хватает на «с имуществом / без имущества»; расписание сузили
// разделителем — колонка занимает освободившееся место. Промежуток справа — сам разделитель
.transfer__act--wagon {
  flex: 1 0 17rem;
  width: auto;
  margin-right: 0;
}

// пока разделитель не двигали, колонка шире наименьшей
.transfer__act--wagon-initial {
  flex-basis: 21rem;
}

// прицепка и вагон: колонка подписей — общая, по самой длинной подписи обоих блоков
.transfer__step-fields {
  display: grid;
  grid-template-columns: max-content minmax(0, 1fr);
  gap: 0.8rem 1rem;

  > * {
    grid-column: 1 / -1;
  }

  > .side-panel-fields {
    grid-template-columns: subgrid;
  }
}

.transfer__place {
  display: grid;
  grid-template-columns: minmax(12rem, 1fr) 6rem;
  align-items: baseline;
  gap: 0.8rem;
}

.transfer__place-count {
  color: $zs-text-muted;
  text-align: right;
}

.transfer__schedule {
  flex: 1;
}

// разделитель занимает весь промежуток между списком и правой панелью, при наведении закрашен целиком
.transfer__splitter {
  flex: none;
  width: 1rem;
  cursor: col-resize;
  touch-action: none;

  &:hover,
  &:active {
    background: $zs-splitter-hover-bg;
  }
}

// панель расписания, как в прицепке: в рамке, на всю высоту, не уже 25rem, своя прокрутка
.transfer__aside {
  flex: none;
  min-width: 25rem;
  min-height: 0;
  overflow-y: auto;
  border: $zs-gray-border;
  border-radius: 0.3rem;
}

// перед прицепкой расписание не теснит колонку вагона уже её наименьшей ширины
.transfer__aside--shrink {
  flex: 0 1 auto;
}

.transfer__spacer {
  flex: 1 0 0;
}

.transfer__empty {
  color: $zs-text-muted;
}

.transfer__list {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
}

// отступ до таблицы — как в прицепке
.transfer__filter {
  margin-bottom: 0.4rem;
}

// «Запланировано»: приём и план — с новой строки
.transfer__planned,
.transfer__list :deep(.transfer__planned) {
  white-space: pre-line;
}

.transfer__footer {
  border-top: $zs-gray-border;
  margin-top: 0.9rem;

  // не хватает ширины — переносится текст пояснений, а не подписи кнопок
  > .q-btn {
    flex: none;
  }
}
</style>
