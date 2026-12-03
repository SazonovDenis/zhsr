<template>
  <PwaPage ref="page" :stale="stale">
    <CbSegment
      :model-value="choice === 'unsent' ? null : choice"
      single
      required
      :values="lists"
      :max-button-count="4"
      @update:model-value="pickList($event)"
    />
    <!-- «Не отправлено» — только пока есть что отправлять -->
    <CbSegment
      v-if="outbox.length > 0"
      :model-value="choice === 'unsent' ? 'unsent' : null"
      single
      :values="[{ id: 'unsent', text: 'Не отправлено' }]"
      @update:model-value="pickList($event)"
    />

    <ErrorBox v-if="error" :error="error" :retry="load" class="requests__error q-py-sm q-px-md" />
    <LoadSpinner v-if="busy.active.value" />

    <!-- «Мои», «Действующие» и «Завершённые» — группами; иначе — одним списком -->
    <template v-if="groups">
      <RequestSection
        v-for="g in groups"
        :key="g.key"
        :title="t(g.title)"
        :requests="g.requests"
        :queued="g.queued"
        :empty="t('Ничего не найдено')"
      />
    </template>
    <RequestSection
      v-else
      :title="t(LIST_TITLE[choice])"
      :requests="shown"
      :queued="queued"
      :empty="t('Ничего не найдено')"
    />

    <template #fab>
      <router-link :to="{ name: 'pwa-request-new' }" class="requests__fab" :title="t('Новая заявка')">
        <q-icon name="add" size="1.8rem" />
      </router-link>
    </template>
  </PwaPage>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, shallowRef, useTemplateRef, watch } from 'vue'
import { onBeforeRouteLeave, useRoute } from 'vue-router'

import { isNetworkError } from '@/api/http'
import type { RepairRequest } from '@/api/requests'
import { fetchRequests, requestFilter } from '@/api/requests'
import { t } from '@/boot/i18n'
import { bus } from '@/shared/bus'
import { dictManager } from '@/shared/dict/DictManager'
import { provideBusy } from '@/shared/busy'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import LoadSpinner from '@/shared/components/LoadSpinner.vue'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import { cachedRows, loadCached } from '@/shared/offline/cache'
import { outbox, outboxAsRequest, queuedRequests, withQueuedEdit } from '@/shared/offline/outbox'
import type { QueuedRequest } from '@/shared/offline/outbox'
import { RequestStatus } from '@/shared/constants/systemDicts'
import { seenByMe, waitsForMe } from '@/shared/requests/rights'
import type { RequestListId } from '@/shared/requests/requestLists'
import { ENDED_STATUSES, inList, listFilter } from '@/shared/requests/requestLists'
import { isRequestList, loadOffline } from '@/shared/requests/useRequestCard'
import { currentUser } from '@/shared/user'
import PwaPage from '../components/PwaPage.vue'
import type { MobileList } from './requestsListState'
import { listChoice as choice, listState } from './requestsListState'
import RequestSection from '../components/RequestSection.vue'

/**
 * Список заявок мобильной части (Ф-ЗАЯ-06): «Мои», «Для меня», «Действующие», «Завершённые» — те же списки и тот же
 * фильтр сервера, что на компьютере (shared/requests/requestLists.ts); период «Мои» и «Завершённых» — неделя, его здесь
 * не меняют. «Для меня» — группами «на исполнение» и «на приём», «Действующие» — группами «не назначенные», «ожидающие» и «в работе», «Завершённые» — группами по статусам (groups).
 * Выбор и прокрутка запоминаются в памяти приложения (requestsListState). Заявки из очереди на телефоне показываются
 * первыми в «Моих» и «Действующих». Без связи — сохранённый список, а если этот список ещё не открывали — заявки из
 * других сохранённых списков.
 *
 * «Не отправлено» — заявки, у которых что-то ждёт отправки; очередь своя, на телефоне. Открывается и со ссылки
 * ?filter=unsent — из меню «Выход».
 */

const lists: { id: RequestListId; text: string }[] = [
  { id: 'mine', text: 'Мои' },
  { id: 'todo', text: 'Для меня' },
  { id: 'open', text: 'Действующие' },
  { id: 'ended', text: 'Завершённые' },
]

const LIST_TITLE: Record<MobileList, string> = {
  mine: 'Открытые',
  todo: 'На исполнение',
  open: 'Действующие',
  ended: 'Завершённые за неделю',
  unsent: 'Не отправлено',
}

/** Группы «Завершённых»: заголовки во множественном числе, как список. */
const ENDED_GROUPS: { status: number; title: string }[] = [
  { status: RequestStatus.DONE, title: 'Выполненные за неделю' },
  { status: RequestStatus.CLOSED, title: 'Закрытые за неделю' },
  { status: RequestStatus.REJECTED, title: 'Отклонённые за неделю' },
  { status: RequestStatus.CANCELLED, title: 'Отменённые за неделю' },
]

function pickList(id: unknown) {
  if (typeof id === 'string') choice.value = id as MobileList
}

const route = useRoute()
// со ссылки ?filter=unsent — сразу «Не отправлено»; запомненного «Не отправлено» больше нет, если всё отправилось
if (route.query.filter === 'unsent') choice.value = 'unsent'
else if (choice.value === 'unsent' && outbox.value.length === 0) choice.value = 'todo'
watch(
  () => route.query.filter,
  (filter) => {
    if (filter === 'unsent') choice.value = 'unsent'
  },
)
// всё отправилось — список «Не отправлено» пуст, его кнопки больше нет
watch(
  () => outbox.value.length,
  (n) => {
    if (n === 0 && choice.value === 'unsent') choice.value = 'todo'
  },
)

const requests = shallowRef<RepairRequest[]>([])
const stale = ref(false)
const error = ref<ShownError | null>(null)

const queued = computed(() => {
  const u = currentUser.value
  if (!u || !(['mine', 'open', 'unsent'] as MobileList[]).includes(choice.value)) return []
  return queuedRequests.value.filter((x) => x.author === u.id).map((x) => outboxAsRequest(x, u.name))
})

// исправления, которые ждут отправки, видны сразу
const shown = computed(() => requests.value.map(withQueuedEdit))

/** Группа списка «Все» открытые. */
interface Group {
  key: string
  title: string
  requests: RepairRequest[]
  queued: QueuedRequest[]
}

/**
 * «Действующие» — группами по статусу: «Не назначенные» (новые), «Ожидающие» (назначенные, отложенные) и «В работе». «Завершённые» — группами по статусам.
 * Пустые группы не показываются. Остальные списки — null: один список.
 */
const groups = computed<Group[] | null>(() => {
  const u = currentUser.value
  if (!u) return null
  if (choice.value === 'ended') {
    const list: Group[] = ENDED_GROUPS.map((g) => ({
      key: `status-${g.status}`,
      title: g.title,
      requests: shown.value.filter((r) => r.requestStatusType === g.status),
      queued: [],
    }))
    const filled = list.filter((g) => g.requests.length > 0)
    return filled.length > 0 ? filled : [{ key: 'empty', title: LIST_TITLE.ended, requests: [], queued: [] }]
  }
  if (choice.value === 'todo') {
    // выполненные ждут приёмки, остальные — исполнения
    const list: Group[] = [
      {
        key: 'work',
        title: 'На исполнение',
        requests: shown.value.filter((r) => r.requestStatusType !== RequestStatus.DONE),
        queued: [],
      },
      {
        key: 'accept',
        title: 'Принять работу',
        requests: shown.value.filter((r) => r.requestStatusType === RequestStatus.DONE),
        queued: [],
      },
    ]
    const filled = list.filter((g) => g.requests.length > 0)
    return filled.length > 0 ? filled : [{ key: 'empty', title: LIST_TITLE.todo, requests: [], queued: [] }]
  }
  if (choice.value === 'mine') {
    const list: Group[] = [
      {
        key: 'open',
        title: 'Открытые',
        requests: shown.value.filter((r) => !ENDED_STATUSES.includes(r.requestStatusType)),
        queued: queued.value,
      },
      {
        key: 'ended',
        title: 'Завершённые за неделю',
        requests: shown.value.filter((r) => ENDED_STATUSES.includes(r.requestStatusType)),
        queued: [],
      },
    ]
    const filled = list.filter((g) => g.requests.length > 0 || g.queued.length > 0)
    return filled.length > 0 ? filled : [{ key: 'empty', title: LIST_TITLE.mine, requests: [], queued: [] }]
  }
  if (choice.value !== 'open') return null
  const list: Group[] = [
    {
      key: 'new',
      title: 'Не назначенные',
      requests: shown.value.filter((r) => r.requestStatusType === RequestStatus.NEW),
      queued: queued.value,
    },
    {
      key: 'waiting',
      title: 'Ожидающие',
      requests: shown.value.filter(
        (r) => r.requestStatusType === RequestStatus.ASSIGNED || r.requestStatusType === RequestStatus.DEFERRED,
      ),
      queued: [],
    },
    {
      key: 'work',
      title: 'В работе',
      requests: shown.value.filter((r) => r.requestStatusType === RequestStatus.IN_PROGRESS),
      queued: [],
    },
  ]
  const filled = list.filter((g) => g.requests.length > 0 || g.queued.length > 0)
  return filled.length > 0 ? filled : [{ key: 'empty', title: LIST_TITLE.open, requests: [], queued: [] }]
})

// общее ожидание страницы: спиннер на месте содержимого — на всю цепочку загрузок
const busy = provideBusy()

/** Заявки с сервера, к которым что-то ждёт отправки. */
const unsentIds = computed(() => [...new Set(outbox.value.flatMap((x) => (x.request === null ? [] : [x.request])))])

/** Подходит ли заявка списку: как на сервере, но по данным на телефоне. */
function matches(r: RepairRequest): boolean {
  const u = currentUser.value
  const list = choice.value
  if (list === 'unsent' || !u || !inList(list, r)) return false
  if (list === 'mine') return r.createdByUsr.id === u.id
  if (list === 'todo') return waitsForMe(u, r)
  return seenByMe(u, r)
}

/** Список по выбору: с сервера; нет связи — его копия, а нет копии — заявки из других сохранённых списков. */
async function loadList(list: RequestListId): Promise<{ data: RepairRequest[]; stale: boolean }> {
  const key = `requests:${list}`
  const lf = listFilter(list)
  const filter = requestFilter(lf.scope, lf)
  try {
    return await loadCached(key, () => fetchRequests(filter, null))
  } catch (e) {
    if (!isNetworkError(e)) throw e
    return { data: (await cachedRows<RepairRequest>(isRequestList)).filter(matches), stale: true }
  }
}

/** Заявки, к которым что-то ждёт отправки: заявка, которой нет ни на связи, ни на телефоне, не показывается. */
async function loadUnsent(): Promise<{ data: RepairRequest[]; stale: boolean }> {
  const results = await Promise.allSettled(unsentIds.value.map(loadOffline))
  const failed = results.find((x) => x.status === 'rejected' && !isNetworkError(x.reason))
  if (failed?.status === 'rejected') throw failed.reason
  const loaded = results.flatMap((x) => (x.status === 'fulfilled' ? [x.value] : []))
  return { data: loaded.map((x) => x.data), stale: loaded.some((x) => x.stale) }
}

let seq = 0
async function load() {
  const my = ++seq
  error.value = null
  try {
    // заявки и справочник неисправностей для строк — параллельно
    const [, result] = await busy.run(
      Promise.all([
        dictManager.prepareDicts('FaultType', 'WagonType'),
        choice.value === 'unsent' ? loadUnsent() : loadList(choice.value),
      ]),
    )
    if (my !== seq) return
    requests.value = result.data
    stale.value = result.stale
  } catch (e) {
    if (my !== seq) return
    requests.value = []
    error.value = shownError(e)
  }
}

// смена отбора — другой список, прокрутка с начала
watch(choice, () => {
  listState.scrollTop = 0
  void load()
})

const page = useTemplateRef<InstanceType<typeof PwaPage>>('page')
onBeforeRouteLeave(() => {
  listState.scrollTop = page.value?.body?.scrollTop ?? 0
})
// отправилось или встало в очередь — список «Не отправлено» другой
watch(
  () => unsentIds.value.join(),
  () => {
    if (choice.value === 'unsent') void load()
  },
)

const onRefresh = () => void load()
bus.on('requests-refresh', onRefresh)
bus.on('connection-restored', onRefresh)
onBeforeUnmount(() => {
  bus.off('requests-refresh', onRefresh)
  bus.off('connection-restored', onRefresh)
})

// загрузка — сразу в setup: спиннер виден с первой отрисовки; прокрутка — когда список уже на экране
void load().then(async () => {
  await nextTick()
  if (page.value?.body) page.value.body.scrollTop = listState.scrollTop
})
</script>

<style scoped lang="scss">
.requests__fab {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 3.5rem;
  height: 3.5rem;
  border-radius: 50%;
  background: $primary;
  box-shadow: 0 0.3rem 0.8rem rgba(0, 0, 0, 0.3);
  color: #fff;
  text-decoration: none;
}

.requests__error {
  border-radius: 0.3rem;
  background: $zs-error-bg;
  color: $zs-error-fg;
  font-size: 0.8rem;
}
</style>
