<template>
  <DesktopFrame :back="back">
    <template #header>
      <h1 class="desktop-frame__title">
        {{ title.head }}<template v-if="title.kinds"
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
              @update:model-value="setNode($event as string | null)"
            />
            <InfoBox v-if="foreignNode && !act" kind="warning" class="q-mt-xs">
              <span>{{ t('Это не ваш участок') }}</span
              ><template v-if="ownNodeName"
                >{{ ', ' + t('ваше депо в') + ' ' }}<span class="text-weight-bold">{{ ownNodeName }}</span></template
              >.
            </InfoBox>
          </FormField>
          <FormField label="Откуда">
            <CbList
              single
              placeholder="Выберите…"
              :disabled="!node || !!act || fixedPlaces"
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
              :disabled="!node || !!act || fixedPlaces"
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
          <FormField label="Время акта">
            <DatePicker v-model="time" with-time date-text="Время акта" :disabled="!node || !!act" />
          </FormField>
          <!-- сдаёт по умолчанию тот, кто сдаёт; принявший — тот, кто принимает; другого указывает любой -->
          <FormField label="Кто сдал вагоны">
            <TransferPerson
              v-model="giver"
              v-model:name="giverName"
              :load="() => fetchTransferUsers(station!, fromRole)"
              :load-key="fromCode ?? ''"
              :disabled="!fromCode"
              :locked="!!act"
              :node="actNode"
              :place="fromInfo"
              :role="fromRole"
              :fallback="giverDefault"
            />
          </FormField>
          <FormField label="Кто принял вагоны">
            <!-- двухшаговый акт: принимающий отметится сам, когда примет вагоны, поэтому вместо контрола — пояснение -->
            <TransferPerson
              v-if="receiverShown"
              v-model="receiver"
              v-model:name="receiverName"
              :load="() => fetchTransferUsers(station!, toRole)"
              :load-key="toCode ?? ''"
              :disabled="!toCode"
              :locked="kind === 'view'"
              :node="actNode"
              :place="toInfo"
              :role="toRole"
              :fallback="receiverDefault"
            />
            <!-- кто кому сдаёт и в один или два шага -->
            <InfoBox
              v-if="toCode && modeParts.length"
              :kind="mode || act ? 'info' : 'warning'"
              :class="{ 'q-mt-xs': receiverShown }"
            >
              <span v-for="(part, i) in modeParts" :key="i" :class="part.bold ? 'text-weight-bold' : 'text-weight-regular'">{{
                part.text
              }}</span>
            </InfoBox>
          </FormField>
        </div>

        <div class="transfer__list">
          <GroupTitle>
            <span>{{ t('Вагоны') }}</span>
            <span class="zs-sub text-weight-regular">{{ selText }}</span>
          </GroupTitle>
          <DataTable :columns="columns" :rows="wagons" row-key="id" :loading="wagonsBusy" :empty="emptyText" />
        </div>

        <!-- ответственные за вагоны акта («кому») назначаются сразу, при оформлении или приёме -->
        <TransferResponsibles v-model="responsible" :station="station" :disabled="kind === 'view'" />
      </div>

      <ErrorBox v-if="error" :error="error" class="q-mt-sm" />

      <!-- пояснение и кнопка внизу, как в диалогах -->
      <div class="transfer__footer row items-center no-wrap q-pt-md q-gutter-x-md">
        <div class="transfer__hint col">
          <div v-if="kind !== 'view'">{{ responsibleNote }}</div>
          <div v-if="okHint">{{ okHint }}</div>
        </div>
        <q-btn
          v-if="kind === 'accept'"
          unelevated
          outline
          no-caps
          color="primary"
          class="zs-soft-border"
          :disable="running"
          @click="reject"
        >
          {{ t('Отказать в приёме') }}
        </q-btn>
        <q-btn v-if="kind === 'view'" unelevated no-caps color="primary" @click="back">{{ t('Закрыть') }}</q-btn>
        <q-btn v-else unelevated no-caps color="primary" :disable="!canSave" @click="save">
          {{ t(okText) }}
        </q-btn>
      </div>
    </div>
  </DesktopFrame>
</template>

<script setup lang="ts">
import { date, Notify } from 'quasar'
import { computed, provide, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import type { Transfer, TransferPlace, TransferWagon } from '@/api/transfers'
import {
  acceptTransfer,
  createTransfer,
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
import { openDialog } from '@/shared/components/dialog/openDialog'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import FormField from '@/shared/components/form/FormField.vue'
import LoadSpinner from '@/shared/components/LoadSpinner.vue'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import DatePicker from '@/shared/components/period/DatePicker.vue'
import { ActStatus, RoleType } from '@/shared/constants/systemDicts'
import DataTable from '@/shared/components/table/DataTable.vue'
import { defineColumns } from '@/shared/components/table/types'
import { compareText } from '@/shared/format'
import { dictManager } from '@/shared/dict/DictManager'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import { useLoad } from '@/shared/loadable'
import { sameNode, stationSection } from '@/shared/section'
import {
  placeCode,
  placeKind,
  placeName,
  placeOfCode,
  placeStation,
  stationPlaceList,
  transferPlaceText,
} from '@/shared/transferPlace'
import { nodeCode } from '@/shared/transferUser'
import { currentUser, hasRole, loadCurrentUser } from '@/shared/user'
import DesktopFrame from '../frame/DesktopFrame.vue'
import { locationColumn, stateColumn, wagonColumn } from '../wagons/compositionColumns'
import CellTransferProperty from './cells/CellTransferProperty.vue'
import ActRejectDialog from './ActRejectDialog.vue'
import TransferPerson from './TransferPerson.vue'
import InfoBox from '@/shared/components/InfoBox.vue'
import TransferResponsibles from './TransferResponsibles.vue'
import { TRANSFER_CHOICE } from './transferChoice'

/**
 * Акт приёма-передачи вагонов (Ф-АКТ-02) в одном окне для оформления, приёма и просмотра. Маршрут acts/new — оформление
 * нового акта; acts/:id — акт из списка: если текущий сотрудник может принять вагоны, окно приёма (поля акта только для
 * просмотра, менять можно принявшего и ответственных; кнопки «Принять вагоны» и «Отказать в приёме»), иначе просмотр
 * (всё только для просмотра).
 *
 * Оформление: откуда и куда — разные расположения одного узла (станции участка, их депо и парки отстоя; станция без
 * участка — узел из одной станции); между участками вагоны передаются только рейсом. Акт принимающей стороны и
 * администратора проводится сразу, с указанием, кто сдал и кто принял вагоны; акт передающей стороны ждёт приёма. Запрос
 * страницы может заранее задать акт: from и to — коды расположений (shared/transferPlace.ts), wagons — номера вагонов
 * через запятую, которые таблица показывает одни, без отметки, пока «откуда» — из запроса (передача из меню строки
 * списка вагонов), only — номера вагонов через запятую, которые таблица показывает одни, без отметки, а участок, откуда и
 * куда не меняются («Вернуть на станцию» из прицепки и «Оформить перемещение» из формирования рейса). Проверки — на
 * сервере.
 *
 * Вид — по макету: слева поля акта, справа таблица вагонов с колонками списка вагонов и колонкой «Передача» / «Приём» —
 * переключатель «с имуществом / без имущества»; выбор значения отмечает вагон. Внизу — кнопки.
 */
const route = useRoute()
const router = useRouter()
// общее ожидание страницы: спиннер на месте содержимого — на всю цепочку загрузок
const busy = provideBusy()

const query = route.query
const str = (v: unknown) => (typeof v === 'string' && v ? v : null)

// акт для просмотра или приёма: маршрут acts/:id; без него — оформление нового акта
const actId = route.params.id ? Number(route.params.id) : null
const act = ref<Transfer | null>(null)
// new — оформление; accept — акт ждёт приёма, и текущий сотрудник может принять: поля акта только для просмотра, кроме
// принявшего и ответственных; view — всё только для просмотра
const kind = computed<'new' | 'accept' | 'view'>(() => {
  if (!act.value) return 'new'
  return act.value.canReceive ? 'accept' : 'view'
})

// выбранный участок (узел): код nodeCode; пока не выбран, остальные поля акта недоступны
const node = ref<string | null>(null)
const fromCode = ref<string | null>(str(query.from))
const toCode = ref<string | null>(str(query.to))
const time = ref<string | null>(date.formatDate(new Date(), 'YYYY-MM-DDTHH:mm'))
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
const selected = computed(() => Object.keys(chosen.value))
provide(TRANSFER_CHOICE, {
  chosen,
  // акт из списка: отметки только показываются
  get readonly() {
    return !!act.value
  },
  set(number, withProperty) {
    const next = { ...chosen.value }
    if (withProperty === null) delete next[number]
    else next[number] = withProperty
    chosen.value = next
  },
})
const ready = ref(false)
const running = ref(false)
const wagonsBusy = ref(false)
const error = ref<ShownError | null>(null)

const from = computed(() => placeOfCode(fromCode.value))
const to = computed(() => placeOfCode(toCode.value))
// роли сторон: со станции и на станцию работает приёмщик, из депо и парка отстоя и в них — мастер депо
const fromRole = computed(() => (from.value.station !== null ? RoleType.RECEIVER : RoleType.MASTER))
const toRole = computed(() => (to.value.station !== null ? RoleType.RECEIVER : RoleType.MASTER))

// участки, в которых есть депо или парк отстоя, и станции без участка с ними; у каждого — станция-представитель, по
// которой сервер находит узел
const nodeList = computed(() => {
  const res = new Map<string, { station: number; text: string }>()
  if (!ready.value) return res
  const withPlaces = new Set(
    [...dictManager.getList('Depot'), ...dictManager.getList('Yard')]
      .map((r) => (r as { station?: number }).station)
      .filter((id): id is number => !!id),
  )
  for (const id of withPlaces) {
    const code = nodeCode(id)
    if (res.has(code)) continue
    const section = stationSection(id)
    res.set(code, {
      station: id,
      text: section !== null ? dictManager.getValue('Section', section) : dictManager.getValue('Station', id),
    })
  }
  return res
})
// участок акта для предупреждения «сотрудник должен находиться в …»
const actNode = computed(() => {
  const n = node.value ? nodeList.value.get(node.value) : null
  return n && node.value ? { section: node.value.startsWith('u'), name: n.text } : null
})
// выбран участок, не совпадающий с участком депо текущего пользователя (у кого депо нет, например у администратора, —
// не с чем сравнивать)
const ownNode = computed(() => {
  const s = currentUser.value?.depotStation
  return s !== null && s !== undefined ? nodeCode(s) : null
})
const foreignNode = computed(() => !!node.value && ownNode.value !== null && node.value !== ownNode.value)
const ownNodeName = computed(() => (ownNode.value ? (nodeList.value.get(ownNode.value)?.text ?? '') : ''))
// локация «откуда» и «куда» для списков сотрудников: название («депо Астана») и станция
function placeInfo(p: TransferPlace) {
  const kind = placeKind(p)
  if (kind === null) return null
  const label = `${dictManager.getValue('LocationKind', kind).toLowerCase()} ${placeName(p)}`
  return { label, station: placeStation(p) }
}
const fromInfo = computed(() => placeInfo(from.value))
const toInfo = computed(() => placeInfo(to.value))
const nodes = computed(() =>
  [...nodeList.value]
    .map(([id, n]) => ({ id, text: n.text }))
    .sort((a, b) => compareText(a.text, b.text)),
)
// станция выбранного участка: по ней сервер находит узел
const station = computed(() => (node.value ? (nodeList.value.get(node.value)?.station ?? null) : null))

// сколько вагонов стоит в каждом расположении узла станции: код расположения → число; загрузка — выпадающего списка
// «Откуда»
const placeCounts = shallowRef<Record<string, number>>({})
const placesLoad = useLoad(async () => {
  const list = station.value ? await fetchTransferPlaces(station.value) : []
  placeCounts.value = Object.fromEntries(list.map((p) => [placeCode(p)!, p.wagonCount]))
})

// откуда — любое расположение узла станции (станции участка, их депо и парки отстоя), с числом вагонов в нём; куда —
// другое расположение узла
const places = computed(() => (ready.value && station.value ? stationPlaceList(station.value) : []))
// вариант списка: в строке — название, вид расположения и сколько вагонов там стоит
function placeChoice(p: TransferPlace) {
  const id = placeCode(p)!
  const kind = dictManager.getValue('LocationKind', placeKind(p))
  const count = placeCounts.value[id] ?? 0
  return { id, text: transferPlaceText(p), group: kind, data: { name: placeName(p), count } }
}
const fromChoices = computed(() => places.value.map(placeChoice))
const toChoices = computed(() =>
  places.value
    .filter((p) => placeCode(p) !== fromCode.value)
    .map(placeChoice),
)

/**
 * Роль пользователя в акте: immediate — принимающая сторона или администратор, акт проводится сразу; pending —
 * передающая сторона, акт ждёт приёма; null — роль не участвует. На станцию и со станции работает приёмщик, в депо,
 * в парк отстоя и из них — мастер депо; обе стороны — в участке своего депо.
 */
const mode = computed<'immediate' | 'pending' | null>(() => {
  const u = currentUser.value
  if (hasRole(u, RoleType.ADMIN)) return 'immediate'
  if (!fromCode.value || !toCode.value || !sameNode(u?.depotStation ?? null, station.value)) return null
  if (hasRole(u, toRole.value)) return 'immediate'
  return hasRole(u, fromRole.value) ? 'pending' : null
})
const immediate = computed(() => mode.value === 'immediate')

const giverRoleName = computed(() => (from.value.station !== null ? 'приёмщик' : 'мастер депо'))
const takerName = computed(() => (to.value.station !== null ? 'приёмщик' : 'мастер депо'))
// кто кому сдаёт, кусками: роли — жирным
const modeParts = computed<{ text: string; bold?: boolean }[]>(() => {
  if (act.value) {
    // акт из списка: принимающему — его роль; просмотр акта, который ещё не принят, — когда будет указан принявший
    if (kind.value === 'accept') {
      return [
        { text: t('Вы принимаете вагоны как') + ' ' },
        { text: t(isAdmin.value ? 'администратор' : takerName.value), bold: true },
        { text: '.' },
      ]
    }
    return act.value.receivedByUsr ? [] : [{ text: t('Принявший будет указан при приёме.') }]
  }
  if (mode.value === 'immediate') {
    return [
      { text: t('Вы принимаете вагоны как') + ' ' },
      { text: t(isAdmin.value ? 'администратор' : takerName.value), bold: true },
      { text: '. ' + t('Акт оформляется сразу принятым, вагоны перемещаются сразу.') },
    ]
  }
  if (mode.value === 'pending') {
    return [
      { text: t('Передача состоит из двух шагов, акт получит статус «Ожидает приёма». Вы сдаёте вагоны как') + ' ' },
      { text: t(giverRoleName.value), bold: true },
      { text: '.\n' + t('Когда вагоны примет') + ' ' },
      { text: t(takerName.value), bold: true },
      { text: ', ' + t('будет указан принявший, и изменится расположение вагонов.') },
    ]
  }
  return [
    { text: t('Ваша роль не участвует в такой передаче. Сдаёт со станции и принимает на станцию') + ' ' },
    { text: t('приёмщик'), bold: true },
    { text: ', ' + t('в депо и парк отстоя и из них') + ' — ' },
    { text: t('мастер депо'), bold: true },
    { text: '.' },
  ]
})

// заголовок: «Перемещение вагонов: станция → депо»; у акта из списка — «Акт № …»; пока «откуда» и «куда» не выбраны,
// без вида расположений
const title = computed<{ head: string; kinds: [string, string] | null }>(() => {
  const head = act.value ? t('Акт № {n}', { n: act.value.number }) : t('Перемещение вагонов')
  const kinds = [from.value, to.value].map((p) => placeKind(p))
  if (kinds[0] === null || kinds[1] === null) return { head, kinds: null }
  const [a, b] = kinds.map((k) => dictManager.getValue('LocationKind', k).toLowerCase()) as [string, string]
  return { head, kinds: [a, b] }
})

// кнопка — как в макете: кто оформляет и куда; у акта из списка — приём
const okText = computed(() => {
  if (act.value) return 'Принять вагоны'
  const take = immediate.value
  if (to.value.depot !== null) return take ? 'Принять вагоны в депо' : 'Передать вагоны в депо'
  if (to.value.yard !== null) return take ? 'Принять вагоны в парк отстоя' : 'Передать вагоны в парк отстоя'
  if (to.value.station !== null) return take ? 'Принять вагоны на станцию' : 'Передать вагоны на станцию'
  return take ? 'Принять вагоны' : 'Передать вагоны'
})

// колонки и их ширины — общие с составом поезда и экранами прицепки и отцепки (compositionColumns), и «Передача» /
// «Приём»: с имуществом или без, выбор отмечает вагон; ширина колонки — постоянная, чтобы колонки не прыгали по строкам
const columns = computed(() =>
  defineColumns<TransferWagon>([
    wagonColumn<TransferWagon>(),
    locationColumn<TransferWagon>(),
    stateColumn<TransferWagon>(),
    {
      field: 'pendingAct',
      title: to.value.station !== null ? 'Приём' : 'Передача',
      width: '16.2rem',
      cell: CellTransferProperty,
    },
  ]),
)

const wagonsText = (n: number) => (n > 0 ? t('{n} вагонов', n) : t('Вагонов нет'))

// «выбрано 1 из 15»; пока ничего не выбрано, количество не пишется
const selText = computed(() =>
  selected.value.length > 0 && !act.value
    ? t('выбрано {a} из {b}', { a: selected.value.length, b: wagons.value.length })
    : '',
)

const emptyText = computed(() => {
  if (!station.value) return t('Выберите участок')
  if (!fromCode.value) return t('Выберите, откуда передаются вагоны')
  return t('Вагонов нет')
})

// почему оформить нельзя — подсказка на кнопке; пусто — можно
const okHint = computed(() => {
  if (act.value) {
    return kind.value === 'accept' && receiver.value === null && !receiverName.value.trim()
      ? t('Укажите, кто принял вагоны')
      : ''
  }
  if (!fromCode.value || !toCode.value) return t('Выберите, откуда и куда передаются вагоны')
  if (!mode.value) return t('Ваша роль не участвует в такой передаче')
  if (!time.value) return t('Укажите время акта')
  if (selected.value.length === 0) return t('Отметьте вагоны')
  if (immediate.value && giver.value === null && !giverName.value.trim()) return t('Укажите, кто сдал вагоны')
  if (immediate.value && receiver.value === null && !receiverName.value.trim()) return t('Укажите, кто принял вагоны')
  return ''
})
const canSave = computed(() => !running.value && !okHint.value)

// откуда берутся ответственные за вагоны
const responsibleNote = computed(() =>
  t(
    'Ответственные за вагоны назначаются всем отмеченным вагонам. В списке — сотрудники участка: по принадлежности и по тому, где они находятся сейчас.',
  ),
)

const back = () => void router.push({ name: 'acts' })

// ответственные за вагоны акта; никого — не назначены
const responsible = ref<number[]>([])

// сдаёт и принимает: сотрудником из списка или ФИО строкой (одно из двух)
const receiver = ref<number | null>(null)
const giverName = ref('')
const receiverName = ref('')
// кто по умолчанию: сдающий — вы, если вы сдаёте (двухшаговый акт); принявший — вы, если вы принимаете (одношаговый
// акт или приём), кроме администратора: у него оба поля пустые и обязательны
const isAdmin = computed(() => hasRole(currentUser.value, RoleType.ADMIN))
const giverDefault = computed(() => (mode.value === 'pending' ? (currentUser.value?.id ?? null) : null))
const receiverDefault = computed(() =>
  mode.value === 'immediate' && !isAdmin.value ? (currentUser.value?.id ?? null) : null,
)
function applyDefaults() {
  // акт из списка: стороны заданы им самим
  if (act.value) return
  giver.value = giverDefault.value
  giverName.value = ''
  receiver.value = receiverDefault.value
  receiverName.value = ''
}
// другое «куда» или другая роль — другие стороны: выбор сбрасывается к значениям по умолчанию
watch([toCode, mode], applyDefaults)

// принявший показывается полем: в оформлении — если акт проводится сразу; у акта из списка — при приёме или если он уже
// принят; двухшаговый акт вместо поля показывает пояснение
const receiverShown = computed(() =>
  act.value ? kind.value === 'accept' || !!act.value.receivedByUsr : mode.value !== 'pending',
)

async function loadWagons() {
  if (!fromCode.value) {
    wagons.value = []
    return
  }
  wagonsBusy.value = true
  try {
    wagons.value = await fetchTransferWagons(from.value)
    if (only) wagons.value = wagons.value.filter((w) => only.has(w.number))
    if (listed && fromCode.value === listedFrom) wagons.value = wagons.value.filter((w) => listed.has(w.number))
    // отметки остаются только у вагонов, которые можно передать
    const shown = new Set(wagons.value.filter((w) => !w.pendingAct).map((w) => w.number))
    chosen.value = Object.fromEntries(Object.entries(chosen.value).filter(([n]) => shown.has(n)))
  } catch (e) {
    error.value = shownError(e)
  } finally {
    wagonsBusy.value = false
  }
}

function setNode(value: string | null) {
  node.value = value
  placeCounts.value = {}
  void placesLoad.run()
  setFrom(null)
}

// новое «откуда»: другие вагоны и другие сдающие; «куда», совпавшее с ним, сбрасывается
function setFrom(value: string | null) {
  fromCode.value = value
  if (!toChoices.value.some((p) => p.id === toCode.value)) toCode.value = null
  chosen.value = {}
  // другое «откуда» — другие сдающие: список сотрудников нового расположения, выбор — по умолчанию
  applyDefaults()
  void loadWagons()
}

/** Показать акт из списка: поля, вагоны с отметками, ответственные; принимающему — он сам принявший по умолчанию. */
async function openAct(a: Transfer) {
  act.value = a
  node.value = nodeCode(a.station)
  fromCode.value = placeCode(transferFrom(a))
  toCode.value = placeCode(transferTo(a))
  time.value = date.formatDate(new Date(a.transferredDt), 'YYYY-MM-DDTHH:mm')
  giver.value = a.transferredByName ? null : a.transferredByUsr.id
  giverName.value = a.transferredByName ?? ''
  if (a.canReceive) {
    receiver.value = receiverDefault.value
    receiverName.value = ''
  } else {
    receiver.value = a.receivedByName ? null : (a.receivedByUsr?.id ?? null)
    receiverName.value = a.receivedByName ?? ''
  }
  chosen.value = Object.fromEntries(a.wagons.map((w) => [w.number, w.withProperty]))
  responsible.value = (a.wagons[0]?.usrs ?? []).map((u) => u.id)
  wagons.value = await fetchTransferActWagons(a.id)
}

void busy
  .run(async () => {
    const [user, loadedAct] = await Promise.all([
      loadCurrentUser(),
      actId !== null ? fetchTransfer(actId) : Promise.resolve(null),
      dictManager.prepareDicts(
        'Station',
        'Section',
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
      await openAct(loadedAct)
      ready.value = true
      void placesLoad.run()
      return
    }
    // участок — по заданному «откуда», иначе участок депо сотрудника
    const start = (fromCode.value ? placeStation(from.value) : null) ?? user.depotStation
    node.value = start !== null && start !== undefined ? nodeCode(start) : null
    applyDefaults()
    ready.value = true
    void placesLoad.run()
    await loadWagons()
  })
  .catch((e: unknown) => (error.value = shownError(e)))

/** Принять вагоны акта из списка с указанным принявшим и ответственными. */
async function accept() {
  const a = act.value!
  await acceptTransfer(a.id, {
    responsibleUsrs: responsible.value,
    receivedByUsr: receiver.value,
    receivedByName: receiverName.value.trim() || null,
  })
  Notify.create({ message: t('Вагоны приняты'), type: 'positive', position: 'bottom' })
}

/** Отказать в приёме акта из списка: причина — в окне отказа. */
async function reject() {
  const done = await openDialog<Transfer>(ActRejectDialog, { actId: act.value!.id })
  if (!done) return
  Notify.create({ message: t('В приёме отказано'), position: 'bottom' })
  bus.emit('state-refresh')
  back()
}

async function save() {
  error.value = null
  running.value = true
  try {
    if (act.value) {
      await accept()
      bus.emit('state-refresh')
      back()
      return
    }
    const created = await createTransfer({
      fromStation: from.value.station,
      fromDepot: from.value.depot,
      fromYard: from.value.yard,
      toStation: to.value.station,
      toDepot: to.value.depot,
      toYard: to.value.yard,
      transferredByUsr: giver.value,
      transferredByName: giverName.value.trim() || null,
      receivedByUsr: receiver.value,
      receivedByName: receiverName.value.trim() || null,
      transferredDt: time.value!,
      wagons: selected.value.map((number) => ({
        wagon: wagons.value.find((w) => w.number === number)!.id,
        withProperty: chosen.value[number]!,
      })),
      responsibleUsrs: responsible.value,
    })
    Notify.create({
      message:
        created.actStatusType === ActStatus.DONE
          ? t('Акт оформлен, вагоны приняты')
          : t('Акт оформлен и ожидает приёма'),
      type: 'positive',
      position: 'bottom',
    })
    bus.emit('state-refresh')
    back()
  } catch (e) {
    error.value = shownError(e)
    // пока акт оформлялся, вагон мог уйти в другой акт или в другое расположение: список — заново, причина видна в строке
    if (!act.value) void loadWagons()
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
  color: $zs-text-muted;
  font-size: 0.8rem;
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
