<template>
  <DesktopFrame :back="back">
    <template #header>
      <h1 class="desktop-frame__title">
        {{ title.head
        }}<template v-if="title.kinds"
          >:
          <span class="transfer__kinds"
            >{{ title.kinds[0] }} <q-icon name="arrow_forward" /> {{ title.kinds[1] }}</span
          ></template
        >
      </h1>
    </template>

    <LoadSpinner v-if="busy.active.value" />

    <div v-if="ready" class="transfer">
      <div class="transfer__body">
        <div class="transfer__act column no-wrap q-gutter-y-md q-px-sm">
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
            <PastTimeNote v-if="kind !== 'view'" :time="planTime" />
          </FormField>
          <FormField v-else label="Время акта">
            <DatePicker v-model="factTime" with-time date-text="Время акта" :disabled="!node || kind === 'view'" />
          </FormField>
          <!-- сдаёт по умолчанию тот, кто сдаёт; принявший — тот, кто принимает; другого выбирают из списка; в плане
               сдающего и принимающего можно не указывать -->
          <FormField :label="plan ? 'Кто сдаст вагоны' : 'Кто сдал вагоны'">
            <TransferPerson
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
              v-model="receiver"
              :load="() => fetchTransferUsers(node!, toRole)"
              :load-key="toCode ?? ''"
              :disabled="!toCode"
              :locked="kind === 'view' && !accepting"
              :node="actNode"
              :place="toInfo"
              :role="toRole"
            />
            <!-- кто кому сдаёт и в один или два шага -->
            <InfoPanel
              v-if="toCode && modeParts.length"
              :kind="modeWarning ? 'warning' : 'info'"
              :class="{ 'q-mt-xs': receiverShown }"
            >
              <span
                v-for="(part, i) in modeParts"
                :key="i"
                :class="part.bold ? 'text-weight-bold' : 'text-weight-regular'"
                >{{ part.text }}</span
              >
            </InfoPanel>
          </FormField>
          <FormField v-if="kind !== 'view'" label="Основания, примечания">
            <NoteInput v-model="comment" :rows="2" />
          </FormField>
          <FormField v-else-if="comment" label="Основания, примечания">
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

        <div class="transfer__list">
          <!-- переключатель вне GroupTitle: подпись группы задаёт жирный шрифт -->
          <div class="row items-center no-wrap">
            <GroupTitle class="col">
              <span>{{ t('Вагоны') }}</span>
              <span class="zs-sub text-weight-regular">{{ selText }}</span>
            </GroupTitle>
            <CbSegment v-model="viewMode" single required :values="viewModes" class="q-ml-md" />
          </div>
          <template v-if="viewMode === 'wagons'">
            <DataTable
              v-model:selected="focused"
              deselect
              :columns="columns"
              :rows="wagons"
              row-key="id"
              :loading="wagonsBusy"
              :empty="emptyText"
            />
            <!-- выбранный вагон списка: таймлайн под списком вместо предупреждений -->
            <WagonTimelinePanel
              v-if="focused !== null"
              :query="{ wagons: [focused], candidate: focusedChosen ? candidate : null }"
              :reserve="reserve"
              class="transfer__timeline"
            />
          </template>
          <!-- расписание: таймлайн отмеченных вагонов с будущей передачей, а пока никто не отмечен - всех вагонов списка -->
          <WagonTimelinePanel v-else-if="scheduleQuery" :query="scheduleQuery" period class="transfer__schedule">
            <!-- «с имуществом / без имущества» - тот же выбор, что в колонке «Передача» таблицы -->
            <template #wagon="{ wagon }">
              <CellTransferProperty
                v-if="kind !== 'view' && wagonById(wagon)"
                :row="wagonById(wagon)!"
                class="q-mt-xs"
              />
            </template>
          </WagonTimelinePanel>
        </div>

        <!-- цепочка событий выбранного вагона: плану нужен вагон, который окажется в «откуда» позже -->
        <TransferChain
          v-if="kind === 'new' && plan && viewMode === 'wagons'"
          :wagon="focused"
          :number="focusedNumber"
          :from="from"
        />
      </div>

      <!-- то, что отклонит сохранение, — проверка сервера по вагонам -->
      <InfoPanel v-if="blockerLines.length > 0" kind="error" subtitle="Невозможно выполнить" class="q-mt-sm">
        <div v-for="(line, i) in blockerLines" :key="i">{{ line }}</div>
      </InfoPanel>
      <WagonProblemList v-if="focused === null && problemRows.length > 0" :rows="problemRows" class="q-mt-sm" />
      <ErrorBox v-if="problemsError" :error="problemsError" class="q-mt-sm" />
      <ErrorBox v-if="error" :error="error" class="q-mt-sm" />
      <ErrorBox v-if="actions.error.value" :error="actions.error.value" class="q-mt-sm" />

      <!-- пояснение и кнопки внизу, как в диалогах -->
      <div class="transfer__footer row items-center no-wrap q-pt-md q-gutter-x-md">
        <div class="transfer__hint zs-hint col">
          <div v-if="kind !== 'view' || accepting">{{ responsibleNote }}</div>
          <div v-if="okHint">{{ okHint }}</div>
        </div>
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
        <q-btn v-if="kind === 'view'" unelevated outline no-caps color="primary" class="zs-soft-border" @click="back">
          {{ t('Закрыть') }}
        </q-btn>
      </div>
    </div>
  </DesktopFrame>
</template>

<script setup lang="ts">
import { date, Notify } from 'quasar'
import { computed, provide, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import type { Transfer, TransferDraft, TransferPlace, TransferRecord, TransferWagon } from '@/api/transfers'
import {
  acceptTransfer,
  createTransfer,
  fetchTransferChecks,
  editTransfer,
  fetchTransfer,
  fetchTransferActWagons,
  fetchTransferPlaces,
  fetchTransferUsers,
  fetchTransferWagons,
  transferFrom,
  transferTo,
} from '@/api/transfers'
import { t } from '@/boot/i18n'
import { bus } from '@/shared/bus'
import { provideBusy } from '@/shared/busy'
import CbList from '@/shared/components/choice/CbList.vue'
import type { TimelineCandidate, TimelineQuery } from '@/api/timeline'
import { TimelineCause } from '@/api/timeline'
import type { ChoiceItem } from '@/shared/components/choice/choice'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import NoteInput from '@/shared/components/form/NoteInput.vue'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import FormField from '@/shared/components/form/FormField.vue'
import LoadSpinner from '@/shared/components/LoadSpinner.vue'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import DatePicker from '@/shared/components/period/DatePicker.vue'
import PastTimeNote from '@/shared/components/form/PastTimeNote.vue'
import { TransferKind } from '@/shared/constants/TransferPlan'
import { LocationType, TransferStatus, RoleType } from '@/shared/constants/systemDicts'
import DataTable from '@/shared/components/table/DataTable.vue'
import { defineColumns } from '@/shared/components/table/types'
import type { Column } from '@/shared/components/table/types'
import { compareText, formatDateTime, isoDateTime } from '@/shared/format'
import { dictManager } from '@/shared/dict/DictManager'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import type { WagonCheck } from '@/api/composition'
import { msgPhrase } from '@/shared/trains/msgPhrase'
import { phraseText, upperFirst } from '@/shared/trains/phrase'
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
import { useTransferProblems } from '@/shared/trains/useWagonProblems'
import WagonProblemList from '@/shared/trains/WagonProblemList.vue'
import { currentUser, hasRole, loadCurrentUser } from '@/shared/user'
import DesktopFrame from '../frame/DesktopFrame.vue'
import { locationColumn, pickColumn, stateColumn, wagonColumn } from '../wagons/compositionColumns'
import CellTransferPick from './cells/CellTransferPick.vue'
import CellTransferProperty from './cells/CellTransferProperty.vue'
import CellTransferRecord from './cells/CellTransferRecord.vue'
import TransferPerson from './TransferPerson.vue'
import InfoPanel from '@/shared/components/InfoPanel.vue'
import TransferChain from './TransferChain.vue'
import WagonTimelinePanel from '../trains/WagonTimelinePanel.vue'
import ResponsiblePicker from '@/shared/wagons/ResponsiblePicker.vue'
import { TRANSFER_CHOICE, TRANSFER_PICK } from './transferChoice'
import type { TransferAction } from './transferStates'
import { actionReason, ACTION_LABELS, deviationText, fitting, receiveComments, recordStateText } from './transferStates'
import { useTransferActions } from './useTransferActions'

/**
 * Передача вагонов (Ф-АКТ-02) в одном окне: оформление плана или факта, отметка выполнения плана, исправление плана,
 * приём и просмотр акта. Маршрут acts/new — оформление; с запросом mark=номер акта или edit=номер акта и rows=id записей
 * через запятую — отметка выполнения или исправление этих планов; acts/:id — акт из списка: вагоны отмечены все,
 * действия внизу выполняются над отмеченными; если акт ждёт приёма и текущий сотрудник может принять, меняются
 * принявший и ответственные.
 *
 * Оформление: откуда и куда — разные расположения одного узла (станции участка, их депо и парки отстоя; станция без
 * участка — узел из одной станции); между участками вагоны передаются только рейсом. Факт принимающей стороны,
 * планировщика вагонов и администратора проводится сразу, с указанием, кто сдал и кто принял вагоны; факт передающей
 * стороны ждёт приёма. План расположение вагонов не меняет, сдающего и принимающего в нём можно не указывать; перед
 * сохранением под вагонами — что будет мешать планам вагонов. Запрос страницы может заранее задать передачу: from и to —
 * коды расположений (shared/transferPlace.ts), wagons — номера вагонов через запятую, которые таблица показывает одни,
 * без отметки, пока «откуда» — из запроса, only — номера вагонов через запятую, которые таблица показывает одни, без
 * отметки, а участок, откуда и куда не меняются. Проверки — на сервере.
 *
 * Вид — по макету: слева поля акта, справа таблица вагонов с колонками списка вагонов и колонкой «Передача» / «Приём»
 * (при оформлении — переключатель «с имуществом / без имущества», выбор значения отмечает вагон; у акта из списка —
 * состояние записи вагона). Внизу — кнопки.
 */
const route = useRoute()
const router = useRouter()
// общее ожидание страницы: спиннер на месте содержимого — на всю цепочку загрузок
const busy = provideBusy()

const query = route.query
const str = (v: unknown) => (typeof v === 'string' && v ? v : null)

// акт из списка: маршрут acts/:id; отметка и исправление плана — запрос mark или edit; иначе оформление новой передачи
const viewId = route.params.id ? Number(route.params.id) : null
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
const fromCode = ref<string | null>(str(query.from))
const toCode = ref<string | null>(str(query.to))
const INPUT_FORMAT = 'YYYY-MM-DDTHH:mm'
const nextHour = () => {
  const next = new Date()
  next.setHours(next.getHours() + 1, 0, 0, 0)
  return next
}
const factTime = ref<string | null>(date.formatDate(new Date(), INPUT_FORMAT))
const planTime = ref<string | null>(date.formatDate(nextHour(), INPUT_FORMAT))
const time = computed(() => (plan.value ? planTime.value : factTime.value))
const comment = ref('')
const receiveComment = ref('')
// вагон, выбранный в таблице: плану показывается цепочка событий этого вагона
const focused = ref<number | null>(null)
const viewMode = ref<'wagons' | 'schedule'>('wagons')
const viewModes: ChoiceItem[] = [
  { id: 'wagons', text: 'Вагоны' },
  { id: 'schedule', text: 'Расписание' },
]
const giver = ref<number | null>(null)
const wagons = shallowRef<TransferWagon[]>([])
// отмеченные вагоны: номер → с имуществом; с имуществом или без, пользователь выбирает сам
const chosen = ref<Record<string, boolean>>({})
// wagons: показать в таблице только эти вагоны (номера через запятую), не отмечая их, пока «откуда» — из запроса
const listed = query.wagons ? new Set(String(query.wagons).split(',')) : null
const listedFrom = fromCode.value
// only: показать в таблице только эти вагоны (номера через запятую), не отмечая их
const only = query.only ? new Set(String(query.only).split(',')) : null
// открыто с only (из формирования рейса): участок, откуда и куда заданы и не меняются
const fixedPlaces = only !== null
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
      { text: '. ' + t('Акт оформляется сразу принятым, вагоны перемещаются сразу.') },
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

// выделенный вагон отмечен для передачи: только тогда операция окна передаётся на сервер и рисуется
const focusedChosen = computed(() => !!focusedNumber.value && chosen.value[focusedNumber.value] !== undefined)
/** Тексты блока и подписи будущей передачи: под них таймлайн оставляет место, пока вагон не отмечен. */
const reserve = computed(() => {
  if (!time.value || focusedChosen.value) return undefined
  const kind = placeKind(to.value)
  const caption =
    kind === null
      ? 'Передача'
      : kind === LocationType.DEPOT
        ? 'Передача в депо'
        : kind === LocationType.YARD
          ? 'Передача в парк отстоя'
          : 'Передача на станцию'
  return {
    segment:
      kind === null ? t('Выберите куда') : `${dictManager.getValue('LocationKind', kind)} ${placeName(to.value)}`,
    caption: t(caption),
    at: isoDateTime(new Date(time.value)),
  }
})
/** Вагон списка по id. */
const wagonById = (id: number) => wagons.value.find((w) => w.id === id)
/** Расписание: все вагоны списка; операция окна - только у отмеченных; пусто - null. */
const scheduleQuery = computed<TimelineQuery | null>(() => {
  const picked = wagons.value.filter((w) => chosen.value[w.number] !== undefined).map((w) => w.id)
  const ids = wagons.value.map((w) => w.id)
  return ids.length ? { wagons: ids, candidate: picked.length ? candidate.value : null, candidateWagons: picked } : null
})
const focusedNumber = computed(() => wagons.value.find((w) => w.id === focused.value)?.number ?? '')

/** «окажется на станции Астана-1 к 22.12 11:45» — вагон, которого сейчас нет в «откуда». */
function expectedText(w: TransferWagon): string {
  if (!w.expectedDt) return ''
  const kind = placeKind(from.value)
  const where = placeName(from.value)
  const time = formatDateTime(w.expectedDt)
  if (kind === LocationType.DEPOT) return t('окажется в депо {place} к {time}', { place: where, time })
  if (kind === LocationType.YARD) return t('окажется в парке отстоя {place} к {time}', { place: where, time })
  return t('окажется на станции {place} к {time}', { place: where, time })
}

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

/** «Запланировано»: ближайший ожидающий план передачи вагона. */
function plannedText(w: TransferWagon): string {
  if (!w.plannedDt) return ''
  const place = { station: w.plannedToStation, depot: w.plannedToDepot, yard: w.plannedToYard }
  const origin = { station: w.plannedFromStation, depot: w.plannedFromDepot, yard: w.plannedFromYard }
  const act = w.plannedActNumber ? ` • ${t('акт № {n}', { n: w.plannedActNumber })}` : ''
  return `${formatDateTime(w.plannedDt)} • ${transferPlaceText(origin)} → ${transferPlaceText(place)}${act}`
}

// колонки и их ширины — общие с составом поезда и экранами прицепки и отцепки (compositionColumns), и «Передача» /
// «Приём»: при оформлении — с имуществом или без, выбор отмечает вагон; ширина колонки — постоянная, чтобы колонки не
// прыгали по строкам
const columns = computed(() => {
  const title = to.value.station !== null ? 'Приём' : 'Передача'
  const list: Column<TransferWagon>[] = [
    wagonColumn<TransferWagon>(),
    locationColumn<TransferWagon>(),
    stateColumn<TransferWagon>(),
  ]
  if (kind === 'view') {
    list.unshift(pickColumn<TransferWagon>(CellTransferPick))
    list.push({
      field: 'pendingAct',
      title,
      width: '16.2rem',
      cell: CellTransferRecord,
      format: (_, row) => recordText(row.id),
    })
  } else {
    if (kind === 'new') {
      list.push({
        field: 'plannedDt',
        title: 'Запланировано',
        width: 'minmax(8rem, 0.8fr)',
        format: (_, row) => plannedText(row),
      })
      // вагон, которого сейчас нет в «откуда», показывает, когда он там окажется; события — справа
      if (plan.value) {
        list.push({
          field: 'expectedDt',
          title: 'Окажется',
          width: 'minmax(8rem, 0.8fr)',
          format: (_, row) => expectedText(row),
        })
      }
    }
    list.push({ field: 'pendingAct', title, width: '16.2rem', cell: CellTransferProperty })
  }
  return defineColumns<TransferWagon>(list)
})

const wagonsText = (n: number) => (n > 0 ? t('{n} вагонов', n) : t('Вагонов нет'))

// «выбрано 1 из 15»; пока ничего не выбрано, количество не пишется
const selText = computed(() => {
  const n = kind === 'view' ? picked.value.size : selected.value.length
  return n > 0 ? t('выбрано {a} из {b}', { a: n, b: wagons.value.length }) : ''
})

const emptyText = computed(() => {
  if (!node.value) return t('Выберите участок')
  if (!fromCode.value) return t('Выберите, откуда передаются вагоны')
  return t('Вагонов нет')
})

// почему главная кнопка недоступна — подсказка на кнопке; пусто — можно
const okHint = computed(() => formHint.value || blockerLines.value[0] || '')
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
  if (selected.value.length === 0) return t('Отметьте вагоны')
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

const back = () => void router.push({ name: 'acts' })

// ответственные за вагоны акта; никого — не назначены
const responsible = ref<number[]>([])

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
  giver.value = planned?.transferredByUsr?.id ?? giverDefault.value
  receiver.value = planned?.receivedByUsr?.id ?? receiverDefault.value
}
// другое «куда», другая роль или слой — другие стороны: выбор сбрасывается к значениям по умолчанию
watch([toCode, mode, plan], applyDefaults)

// переключатель «Фактом» / «Планом»: у отметки выполнения, исправления плана и акта из списка слой не меняется
const layers = computed(() => [
  { id: 'plan', text: 'Планом', disabled: kind !== 'new' && !plan.value },
  { id: 'fact', text: 'Фактом', disabled: kind !== 'new' && plan.value },
])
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
  if (!fromCode.value) {
    wagons.value = []
    return
  }
  // вагоны отметки и исправления плана заданы записями акта и от «откуда» не зависят
  if (kind !== 'new') return
  wagonsBusy.value = true
  try {
    wagons.value = await fetchTransferWagons(from.value, plan.value)
    if (only) wagons.value = wagons.value.filter((w) => only.has(w.number))
    if (listed && fromCode.value === listedFrom) wagons.value = wagons.value.filter((w) => listed.has(w.number))
    // отметки остаются только у вагонов, которые можно передать
    const shown = new Set(wagons.value.filter((w) => plan.value || !w.pendingAct).map((w) => w.number))
    chosen.value = Object.fromEntries(Object.entries(chosen.value).filter(([n]) => shown.has(n)))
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
  if (kind === 'new') chosen.value = {}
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
    wagons: wagons.value
      .filter((w) => chosen.value[w.number] !== undefined)
      .map((w) => ({
        wagon: w.id,
        withProperty: chosen.value[w.number]!,
        plan: planRecords.value.find((r) => r.wagon === w.id)?.id ?? null,
      })),
    responsibleUsrs: responsible.value,
  }
}

// проверка сервера по отмеченным вагонам новой передачи: отказ пробной передачи вагона — блокер
const checks = shallowRef<WagonCheck[]>([])
let checkSeq = 0
watch(
  () => ((kind === 'new' || kind === 'mark') && !formHint.value ? draft() : null),
  async (body) => {
    const seq = ++checkSeq
    if (!body) {
      checks.value = []
      return
    }
    try {
      const list = await fetchTransferChecks(body)
      if (seq === checkSeq) checks.value = list
    } catch (e) {
      if (seq !== checkSeq) return
      checks.value = []
      error.value = shownError(e)
    }
  },
  { deep: true, immediate: true },
)
/** Блокеры вагонов строками: «Вагон N: причина». */
const blockerLines = computed(() =>
  checks.value.flatMap((c) =>
    c.blockers.map((b) =>
      t('Вагон {number}: {reason}', {
        number: wagonById(c.wagon)?.number ?? String(c.wagon),
        reason: upperFirst(phraseText(msgPhrase(b))),
      }),
    ),
  ),
)

// что будет мешать планам вагонов, если сохранить
const { rows: problemRows, error: problemsError } = useTransferProblems(() => {
  if (kind === 'view' || !fromCode.value || !toCode.value || !time.value || !selected.value.length) return null
  return draft()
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
  else back()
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
  back()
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
</script>

<style scoped lang="scss">
// стрелка в заголовке — по центру высоты строки, а не на базовой линии
.transfer__kinds {
  display: inline-flex;
  align-items: center;
  gap: 0.3em;
}

// таймлайн выбранного вагона по высоте содержимого, без прокрутки: список над ним занимает остальное место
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
  display: grid;
  flex: 1;
  grid-template-columns: 21rem minmax(0, 1fr) auto;
  gap: 1.3rem;
  min-height: 0;
}

.transfer__act {
  min-height: 0;
  overflow-y: auto;
}

// пояснение внизу, как в диалогах
.transfer__hint {
  min-width: 0;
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

.transfer__list {
  display: flex;
  flex-direction: column;
  gap: 0.6rem;
  min-width: 0;
  min-height: 0;
}

.transfer__footer {
  border-top: 0.0625rem solid $zs-border;
  margin-top: 0.9rem;
}
</style>
