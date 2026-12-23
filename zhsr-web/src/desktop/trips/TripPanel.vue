<template>
  <SidePanel
    :empty="trip ? '' : 'Выберите рейс в списке'"
    :title="trip?.routeNumbers ?? ''"
    :edit-reason="trip && editAction ? editAction.reason : null"
    @close="emit('close')"
    @edit="editAction?.run()"
  >
    <template v-if="trip">
      <div class="trip-panel__section q-mb-md">
        <TripFields
          :trip-routes="trip.tripRoutes"
          :selected="selected"
          :wagon-types="wagonTypes"
          :notes="cancelNotes"
          :actions-of="(tr) => routeActionsOf(trip!, tr)"
          @select="pick(String($event))"
        />
      </div>
      <!-- готовность выбранного маршрута рейса с точки зрения ролей — под маршрутами, с заголовком, как у бригады;
           плашки — клик — подтверждение отметки или отмены -->
      <div v-if="routeCrew" class="trip-panel__section q-mb-md">
        <GroupTitle>
          <span>{{ t('Отметка готовности маршрута {number}', { number: routeCrew.tripRoute.routeNumber }) }}</span>
        </GroupTitle>
        <TripReadyMarks :ready="routeCrew.ready" :reason-of="readyReason" @pick="pickReady" />
      </div>
      <ErrorBox v-if="error" :error="error" :retry="load" class="q-mt-md" />
      <!-- экран состава: готовность и планы выделенного вагона -->
      <slot name="details" />

      <!-- бригада, проверки бригады, ответственные — одной группой: промежуток между ними меньше, чем у панели -->
      <div class="trip-panel__sections">
        <!-- поездная бригада: ЛНП, ПЭМ, проводники; «Изменить» у заголовка — диалог «Поездная бригада» (планировщики до
             отправления), «Изменить» напротив ФИО ЛНП и ПЭМ — диалог смены этой должности -->
        <div class="trip-panel__section">
          <GroupTitle>
            <span>{{ t('Поездная бригада') }}</span>
            <SoftLink
              text="Изменить"
              :disabled="!!crewReason || !crew"
              :title="crewReason || undefined"
              @click="editCrew"
            />
          </GroupTitle>
          <template v-if="crew">
            <div class="trip-panel__list trip-panel__list--crew">
              <template v-for="m in crewLines" :key="m.key">
                <span :class="{ 'trip-panel__muted': !m.usr }">
                  <UserName v-if="m.usr" :user="m.usr" /><template v-else>{{
                    m.notRequired ? t('не требуется') : t('не назначен')
                  }}</template>
                </span>
                <!-- должность и «Изменить» (ЛНП и ПЭМ) одним блоком, с переносом -->
                <span>
                  <span class="trip-panel__muted">{{ m.duty }}</span>
                  <template v-if="m.crewDutyType !== null">
                    {{ ' '
                    }}<SoftLink
                      text="Изменить"
                      :disabled="!!dutyReason"
                      :title="dutyReason || undefined"
                      @click="editDuty(m.crewDutyType)"
                    />
                  </template>
                </span>
              </template>
            </div>
          </template>
        </div>

        <!-- проверки бригады: медосмотр и инструктаж, ссылка в список проверок рейса -->
        <TripCrewChecks
          v-if="crew && trip"
          :trip-id="trip.id"
          :crew-not-checked="crew.crewNotChecked"
          :crew-trip-checks="crew.crewTripChecks"
          :trip-check-lists="crew.tripCheckLists"
          :crew="crew.crew"
          :trip-status-type="trip.tripStatusType"
          class="trip-panel__section"
        />

        <!-- ответственные за вагоны выбранного маршрута рейса: на маршрут или после маршрута; «Изменить» — диалог
             ответственных -->
        <div v-if="routeCrew" class="trip-panel__section">
          <GroupTitle>
            <span>{{ t('Ответственные: маршрут {number}', { number: routeCrew.tripRoute.routeNumber }) }}</span>
            <SoftLink
              text="Изменить"
              :disabled="!!respReason"
              :title="respReason || undefined"
              @click="editResponsibles"
            />
          </GroupTitle>
          <!-- переключатель «На маршрут» / «После маршрута» — строкой ниже подписи, в той же строке — «с …» -->
          <div class="row items-center q-gutter-x-md">
            <CbSegment v-model="layer" single required :values="layers" />
            <span v-if="resp" class="trip-panel__muted">{{ respCaption }}</span>
          </div>
          <template v-if="resp">
            <div class="trip-panel__list">
              <template v-for="r in respLines" :key="r.key">
                <span :class="{ 'trip-panel__muted': !r.usr }">
                  <UserName v-if="r.usr" :user="r.usr" /><template v-else>{{ r.empty }}</template>
                </span>
                <span>{{ t('вагон {n}', { n: r.number }) }}</span>
              </template>
            </div>
            <div v-if="respLines.length === 0" class="trip-panel__muted">{{ t('В составе маршрута нет вагонов') }}</div>
          </template>
        </div>
      </div>
      <!-- экран состава: карта маршрута рейса -->
      <slot name="bottom" />
    </template>
  </SidePanel>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'

import type { CrewMember, TripCard, TripCrew, TripResponsibles, TripRow } from '@/api/trips'
import { fetchTripCard, fetchTripResponsibles } from '@/api/trips'
import type { UserRef } from '@/api/requests'
import { t } from '@/boot/i18n'
import type { ChoiceItem } from '@/shared/components/choice/choice'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import { openDialog } from '@/shared/components/dialog/openDialog'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import SoftLink from '@/shared/components/form/SoftLink.vue'
import UserName from '@/shared/components/UserName.vue'
import { CrewDuty, RoleType, TripStatus } from '@/shared/constants/systemDicts'
import { TripResponsibleLayer } from '@/shared/constants/TripResponsibleLayer'
import { dictManager } from '@/shared/dict/DictManager'
import { crewDutyText } from '@/shared/wagons/responsible'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import { formatDateTime } from '@/shared/format'
import { tripRefDatedText, tripRouteRefText } from '@/shared/trips/tripRefText'
import { currentUser, hasRole, loadCurrentUser } from '@/shared/user'
import SidePanel from '../frame/SidePanel.vue'
import CrewDutiesDialog from './CrewDutiesDialog.vue'
import CrewPickDialog from './CrewPickDialog.vue'
import { nextRoute, routesInProgress, useTripActions } from './tripActions'
import TripCrewChecks from '../trains/TripCrewChecks.vue'
import TripFields from './TripFields.vue'
import TripReadyDialog from './TripReadyDialog.vue'
import TripReadyMarks from './TripReadyMarks.vue'
import TripResponsiblesDialog from './TripResponsiblesDialog.vue'
import { readyRoleReason } from '@/shared/trips/tripReady'

/**
 * Правая панель списка рейсов (Ф-РЕЙ-00): заголовок — номера маршрутов рейса, карандаш «Редактировать» после
 * заголовка; под ним — маршруты рейса по порядку с отметками (TripFields). Затем плашки готовности выбранного
 * маршрута рейса ролями (TripReadyMarks): клик — подтверждение отметки или отмены (TripReadyDialog). Ниже — «Поездная бригада» рейса — сотрудники с должностью;
 * «Изменить» — диалог «Поездная бригада» (CrewPickDialog). Затем ответственные выбранного маршрута рейса: подпись и
 * «Изменить», строкой ниже — переключатель «На маршрут» / «После маршрута» и подпись «с …», под ними строки «ФИО — вагон
 * N»; «Изменить» — диалог ответственных (TripResponsiblesDialog). Событие changed — рейс изменился.
 */
const props = withDefaults(
  defineProps<{
    trip: TripRow | null
    /** выбранный маршрут рейса задаёт владелец (экран состава); undefined — панель выбирает сама */
    tripRoute?: number | null | undefined
  }>(),
  { tripRoute: undefined },
)

const emit = defineEmits<{ close: []; changed: []; pick: [tripRoute: number] }>()

const { actionsOf, routeActionsOf } = useTripActions(() => emit('changed'))

const EDIT = 'Редактировать'
const actions = computed(() => (props.trip ? actionsOf(props.trip) : []))
const editAction = computed(() => actions.value.find((a) => a.label === EDIT))

const card = shallowRef<TripCard | null>(null)
const resp = shallowRef<TripResponsibles | null>(null)
const error = ref<ShownError | null>(null)

/** Выбранный маршрут рейса: в пути, иначе следующий, иначе первый. */
const selected = ref<number | null>(null)
function defaultRoute(trip: TripRow): number | null {
  return (
    (routesInProgress(trip)[0] ?? nextRoute(trip) ?? [...trip.tripRoutes].sort((a, b) => a.seq - b.seq)[0])?.id ?? null
  )
}

/** Бригада рейса и общие данные — у любого маршрута рейса карточки одинаковы. */
const crew = computed<TripCrew | null>(() => card.value?.tripRoutes[0] ?? null)
/** Выбранный маршрут рейса в карточке: готовность, вагоны. */
const routeCrew = computed<TripCrew | null>(
  () => card.value?.tripRoutes.find((c) => c.tripRoute.id === selected.value) ?? null,
)
/** Типы едущих вагонов каждого маршрута рейса. */
const wagonTypes = computed(
  () =>
    new Map(
      (card.value?.tripRoutes ?? []).map((c) => [
        c.tripRoute.id,
        c.wagons.filter((w) => w.riding).map((w) => w.wagonType),
      ]),
    ),
)

/** Кто и когда отменил маршруты рейса. */
const cancelNotes = computed(
  () =>
    new Map(
      (card.value?.tripRoutes ?? []).flatMap(({ tripRoute: r }): [number, string][] =>
        r.cancelledByUsr && r.cancelledDt
          ? [
              [
                r.id,
                t('Отменил(а) {name}, {time}', { name: r.cancelledByUsr.name, time: formatDateTime(r.cancelledDt) }),
              ],
            ]
          : [],
      ),
    ),
)

type Layer = 'trip' | 'after'
const layer = ref<Layer>('trip')
const layers: ChoiceItem[] = [
  { id: 'trip', text: 'На маршрут' },
  { id: 'after', text: 'После маршрута' },
]

function pick(key: string) {
  selected.value = Number(key)
  emit('pick', Number(key))
}
watch(
  () => props.tripRoute,
  (id) => {
    if (id !== undefined && id !== null) selected.value = id
  },
  { immediate: true },
)

async function loadResp() {
  const tripRoute = selected.value
  if (tripRoute === null) {
    resp.value = null
    return
  }
  const d = await fetchTripResponsibles(
    tripRoute,
    layer.value === 'after' ? TripResponsibleLayer.AFTER : TripResponsibleLayer.TRIP,
  )
  if (selected.value === tripRoute) resp.value = d
}

async function loadCard() {
  const trip = props.trip
  if (!trip) return
  const c = await fetchTripCard(trip.id)
  if (props.trip?.id === trip.id) card.value = c
}

async function load() {
  error.value = null
  try {
    await Promise.all([loadCard(), loadResp(), dictManager.prepareDicts('Station', 'WagonType', 'Role', 'TripState')])
  } catch (e) {
    error.value = shownError(e)
  }
}

// строка рейса перечитана списком (действие из меню строки или из панели) — панель перечитывается; другой рейс — сначала очищается
watch(
  () => props.trip,
  (trip, old) => {
    if (trip?.id !== old?.id) {
      card.value = null
      resp.value = null
      selected.value = props.tripRoute ?? (trip ? defaultRoute(trip) : null)
    } else if (trip && !trip.tripRoutes.some((r) => r.id === selected.value)) selected.value = defaultRoute(trip)
    void load()
  },
  { immediate: true },
)
watch([layer, selected], async () => {
  error.value = null
  resp.value = null
  try {
    await loadResp()
  } catch (e) {
    error.value = shownError(e)
  }
})

/** Подпись после переключателя: «с …» — с начала самых поздних показанных ответственных; ответственных нет — без даты. */
const respCaption = computed(() => {
  const starts = (resp.value?.wagons ?? []).map((w) => w.dbeg).filter((d): d is string => !!d)
  if (starts.length === 0) return t(layer.value === 'after' ? 'Плана после маршрута нет' : 'не назначены')
  const last = starts.reduce((a, b) => (new Date(b) > new Date(a) ? b : a))
  return t('с {at}', { at: formatDateTime(last) })
})

/** Строки ответственных: каждый сотрудник вагона — своей строкой; вагон без ответственных — одной строкой. */
const respLines = computed(() => {
  const res: { key: string; usr: UserRef | null; empty: string; number: string }[] = []
  for (const w of resp.value?.wagons ?? []) {
    if (w.usrs.length === 0) {
      const empty = t(layer.value === 'after' ? 'без плана' : 'не назначен')
      res.push({ key: `${w.wagon.id}`, usr: null, empty, number: w.wagon.number })
    }
    for (const u of w.usrs) res.push({ key: `${w.wagon.id}-${u.id}`, usr: u, empty: '', number: w.wagon.number })
  }
  return res
})

// бригада: ЛНП, ПЭМ, затем проводники
const DUTY_ORDER: number[] = [CrewDuty.LNP, CrewDuty.PEM, CrewDuty.CONDUCTOR]
const crewMembers = computed(() =>
  [...(crew.value?.crew ?? [])].sort((a, b) => DUTY_ORDER.indexOf(a.crewDutyType) - DUTY_ORDER.indexOf(b.crewDutyType)),
)
const dutyText = (m: CrewMember) => crewDutyText(m.crewDutyType, m.senior)

/**
 * Строки бригады: ЛНП и ПЭМ всегда (не назначен — тоже строка), затем проводники. У ЛНП и ПЭМ — crewDutyType для
 * ссылки «Изменить» напротив ФИО.
 */
const crewLines = computed(() => {
  const res: { key: string; usr: UserRef | null; notRequired: boolean; duty: string; crewDutyType: number | null }[] =
    []
  for (const duty of [CrewDuty.LNP, CrewDuty.PEM]) {
    const m = crewMembers.value.find((x) => x.crewDutyType === duty)
    res.push({
      key: `duty-${duty}`,
      usr: m?.usr ?? null,
      notRequired: !m && (crew.value?.notRequired ?? []).includes(duty),
      duty: m ? dutyText(m) : dictManager.getValue('CrewDuty', duty),
      crewDutyType: duty,
    })
  }
  for (const m of crewMembers.value.filter((x) => x.crewDutyType === CrewDuty.CONDUCTOR))
    res.push({ key: `usr-${m.usr.id}`, usr: m.usr, notRequired: false, duty: dutyText(m), crewDutyType: null })
  return res
})

/** Почему действие недоступно в статусе рейса; пусто — доступно. */
function statusReason(...allowed: number[]): string {
  const s = props.trip?.tripStatusType
  if (s !== undefined && allowed.includes(s)) return ''
  return t('Недоступно в статусе «{status}»', { status: dictManager.getValue('TripState', s) })
}

/** Почему ответственных не изменить: нет прав или рейс отменён; пусто — можно. */
const respReason = computed(() => {
  const u = currentUser.value
  const rights =
    isChief.value || [RoleType.ADMIN, RoleType.WAGON_PLANNER, RoleType.CREW_PLANNER].some((r) => hasRole(u, r))
  if (!rights) return t('Ответственных за вагоны меняют начальник поезда рейса и планировщики')
  return statusReason(TripStatus.PLANNED, TripStatus.IN_PROGRESS, TripStatus.DONE)
})

/** Пользователь — начальник поезда этого рейса: текущего или в бригаде рейса (в том числе рейса в плане). */
const isChief = computed(() => {
  const u = currentUser.value
  if (!u) return false
  if (u.trip?.id === props.trip?.id && u.trip?.crewDutyType === CrewDuty.LNP) return true
  return (crew.value?.crew ?? []).some((m) => m.usr.id === u.id && m.crewDutyType === CrewDuty.LNP)
})

/** Почему поездную бригаду не поменять целиком: нет прав или рейс не в статусе «План»; пусто — можно. */
const crewReason = computed(() => {
  if (![RoleType.ADMIN, RoleType.WAGON_PLANNER, RoleType.CREW_PLANNER].some((r) => hasRole(currentUser.value, r)))
    return t('Поездную бригаду меняют планировщик вагонов и планировщик проводников')
  return statusReason(TripStatus.PLANNED)
})

/** Почему ЛНП или ПЭМ не сменить: то же правило, что у пункта меню строки (tripActions); пусто — можно. */
const dutyReason = computed(() => actions.value.find((a) => a.label === 'Сменить ЛНП')?.reason ?? '')

/** Почему пользователь не отмечает готовность за роль: нет прав или маршрут рейса не в статусе «План»; пусто — отмечает. */
const readyReason = (role: number) => {
  const status = routeCrew.value?.tripRoute.tripStatusType
  return (
    readyRoleReason(role, currentUser.value, isChief.value) ||
    (status === TripStatus.PLANNED
      ? ''
      : t('Недоступно в статусе «{status}»', { status: dictManager.getValue('TripState', status) }))
  )
}

/** Отметить готовность маршрута рейса за роль или отменить отметку — после подтверждения; список перечитывается. */
async function pickReady(role: number, ready: boolean) {
  const c = routeCrew.value
  if (!c) return
  const saved = await openDialog<TripCrew>(TripReadyDialog, {
    tripRoute: c.tripRoute.id,
    tripName: tripRouteRefText(c.tripRoute),
    roles: [role],
    ready,
  })
  if (!saved) return
  emit('changed')
}

async function editResponsibles() {
  const tripRoute = selected.value
  if (tripRoute === null || !props.trip) return
  const saved = await openDialog<boolean>(TripResponsiblesDialog, {
    tripRoute,
    tripRoutes: props.trip.tripRoutes,
    after: layer.value === 'after',
  })
  // ответственные меняют норму проводников: список перечитывается ради колонки «Готовность», панель — вслед за строкой
  if (saved) emit('changed')
}

async function editCrew() {
  const c = crew.value
  const k = card.value
  if (!c || !k) return
  const saved = await openDialog<boolean>(CrewPickDialog, {
    tripId: k.trip.id,
    tripName: tripRefDatedText(k.trip),
    station: k.trip.departureStation ? dictManager.getValue('Station', k.trip.departureStation) : '',
    crew: c.crew,
    notRequired: c.notRequired,
  })
  // бригада меняет готовность (ПЭМ, ЛНП, проводники): список перечитывается, панель — вслед за строкой
  if (saved) emit('changed')
}

/** Сменить начальника поезда или ПЭМ: диалог одной должности. */
async function editDuty(duty: number) {
  const trip = props.trip
  if (!trip) return
  const saved = await openDialog<boolean>(CrewDutiesDialog, { tripId: trip.id, duty })
  // бригада меняет готовность (ПЭМ, ЛНП): список перечитывается, панель — вслед за строкой
  if (saved) emit('changed')
}

onMounted(() => void loadCurrentUser())
</script>

<style scoped lang="scss">
.trip-panel__sections {
  display: flex;
  flex-direction: column;
  gap: 1.2rem;
}

.trip-panel__section {
  display: flex;
  flex-direction: column;
  gap: 0.5rem;
  font-size: 0.8rem;
}

// ФИО — каждое своей строкой, вторая колонка (вагон, должность) — вровень
.trip-panel__list {
  display: grid;
  grid-template-columns: minmax(0, max-content) max-content;
  gap: 0.2rem 1.2rem;

  // бригада: ФИО — по содержимому, должность со ссылками — на остаток ширины, с переносом
  &--crew {
    grid-template-columns: max-content minmax(0, 1fr);
  }
}

.trip-panel__muted {
  color: $zs-text-muted;
}
</style>
