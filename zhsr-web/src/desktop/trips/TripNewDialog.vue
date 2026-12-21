<template>
  <FormDialog
    v-model:show="show"
    :title="trip ? 'Редактирование рейса' : 'Создание рейса'"
    :ok-text="trip ? 'Сохранить' : 'Создать рейс'"
    width="56rem"
    min-height="md"
    :hint="
      trip
        ? ''
        : 'Рейс создаётся в статусе «План». Каждый следующий маршрут начинается на промежуточной или конечной остановке одного из маршрутов перед ним.'
    "
    :running="running"
    :error="error"
    @ok="save"
  >
    <!-- схема рейса: начальные и конечные станции маршрутов, ответвления и параллельные маршруты -->
    <TripSchema v-if="schema.length > 0" :routes="schema" class="q-mb-md" />

    <!-- маршруты рейса по порядку: маршрут, плановое отправление, «Вверх», «Вниз», «Удалить»; в списке маршрутов
         строки — только те, что начинаются на остановке маршрутов перед ней -->
    <div class="trip-new__routes">
      <template v-for="(r, index) in routes" :key="r.key">
        <span class="trip-new__seq">{{ index + 1 }}</span>
        <div :class="{ 'trip-new__locked': r.locked }">
          <RouteSelect
            v-if="!r.locked"
            :model-value="r.route"
            :routes="compatibleOptions(routes, index, routeOptions)"
            compact
            class="full-width"
            @update:model-value="setRoute(index, $event as number | null)"
          />
          <span v-else
            >{{ routeText(r.route) }}<span v-if="r.cancelled" class="zs-sub"> • {{ t('отменён') }}</span></span
          >
        </div>
        <DatePicker
          v-if="!r.locked"
          :model-value="r.plannedDt"
          date-text="Плановое отправление"
          with-time
          :quick="index === 0 ? ['today', 'todayPlus1', 'todayPlus2', 'todayPlus3', 'inWeek'] : []"
          @update:model-value="setTime(index, $event)"
        />
        <span v-else class="trip-new__locked">{{ r.plannedDt ? formatDateTime(r.plannedDt) : '' }}</span>
        <span class="trip-new__buttons">
          <q-btn
            unelevated
            outline
            color="primary"
            class="zs-soft-border"
            icon="arrow_upward"
            padding="0.4rem"
            :title="t('Вверх')"
            :disable="!canMove(index, -1)"
            @click="move(index, -1)"
          />
          <q-btn
            unelevated
            outline
            color="primary"
            class="zs-soft-border"
            icon="arrow_downward"
            padding="0.4rem"
            :title="t('Вниз')"
            :disable="!canMove(index, 1)"
            @click="move(index, 1)"
          />
          <q-btn
            unelevated
            outline
            color="remove"
            class="zs-soft-border"
            icon="close"
            padding="0.4rem"
            :title="r.locked ? t('Отправленный маршрут рейса не удаляется') : t('Удалить')"
            :disable="r.locked || routes.length <= 1"
            @click="remove(index)"
          />
        </span>
      </template>
      <q-btn
        unelevated
        outline
        color="primary"
        class="zs-soft-border trip-new__add"
        icon="add"
        :label="t('Маршрут')"
        padding="0.4rem 0.8rem"
        no-caps
        @click="add"
      />
    </div>

    <!-- ошибки рейса и предупреждения о сохранении — полосой над кнопками -->
    <template v-if="problems.length > 0 || warnings.length > 0 || pastWarnings.length > 0" #warnings>
      <div v-for="p in problems" :key="p" class="trip-new__problem">{{ p }}</div>
      <div v-for="w in pastWarnings" :key="w" class="trip-new__warning">{{ w }}</div>
      <div v-for="w in warnings" :key="w.title" class="trip-new__warning">
        <div>{{ w.title }}</div>
        <ul class="q-my-none q-pl-lg">
          <li v-for="c in w.changes" :key="changeKey(c)">
            <ChangeTitle :change="c" />{{ ' • ' + formatDateTime(c.dt) }}
          </li>
        </ul>
      </div>
    </template>
  </FormDialog>
</template>

<script setup lang="ts">
import { date } from 'quasar'
import { computed, ref, shallowRef, watch } from 'vue'

import type { RouteOption } from '@/api/routes'
import { fetchRoute, fetchRouteOptions } from '@/api/routes'
import type { CompositionChange } from '@/api/composition'
import type { TripDraft, TripRow } from '@/api/trips'
import { createTrip, previewTripUpdate, updateTrip } from '@/api/trips'
import { t } from '@/boot/i18n'
import type { ShownError } from '@/shared/errors'
import { formError, shownError } from '@/shared/errors'
import { TripStatus } from '@/shared/constants/systemDicts'
import { provideBusy } from '@/shared/busy'
import FormDialog from '@/shared/components/dialog/FormDialog.vue'
import { dictManager } from '@/shared/dict/DictManager'
import { formatDateTime } from '@/shared/format'
import ChangeTitle from '@/shared/trains/ChangeTitle.vue'
import { changeKey } from '@/shared/trains/trainJournal'
import DatePicker from '@/shared/components/period/DatePicker.vue'
import TripSchema from '@/shared/trips/TripSchema.vue'
import type { SchemaRoute } from '@/shared/trips/tripSchema'
import RouteSelect from '../routes/RouteSelect.vue'
import type { DraftRoute, RouteSchedule } from './tripDraftRules'
import { activeFor, compatibleOptions, defaultTime, draftErrors, routeSchedule } from './tripDraftRules'

/**
 * Диалог «Создание рейса» и «Редактирование рейса» (задан trip, Ф-РЕЙ-01, Ф-РЕЙ-07): маршруты рейса по порядку — у
 * каждого маршрут и плановое отправление, кнопки «Вверх», «Вниз», «Удалить»; под кнопками — «+ Маршрут». Над списком — схема рейса. Добавленному маршруту время подставляется: когда маршруты перед ним бывают
 * на его начальной станции; правка времени первого маршрута сдвигает следующие на ту же разницу. Отправленные и
 * отменённые маршруты рейса не правятся и не переставляются. Ошибки рейса и при правке — планы, которые будут
 * отменены, — полосой над кнопками; при ошибке «Сохранить» не сохраняет. Открывается через openDialog, результат —
 * созданный или исправленный рейс.
 */
const props = withDefaults(
  defineProps<{
    trip?: TripRow | null
    /** введённое раньше: окно открыто снова после создания нового маршрута */
    draft?: TripDraft | null
  }>(),
  { trip: null, draft: null },
)

const show = defineModel<boolean>('show', { default: false })
// ожидание диалога: спиннер в подвале (FormDialog) — на всю цепочку загрузок формы
const busy = provideBusy()
const emit = defineEmits<{ done: [trip: TripRow] }>()

let lastKey = 0
const nextKey = () => `n${++lastKey}`
const localTime = (iso: string) => date.formatDate(iso, 'YYYY-MM-DDTHH:mm')

/** Строки диалога из рейса или из введённого раньше. */
function initialRoutes(): DraftRoute[] {
  const items = [...(props.trip?.tripRoutes ?? [])].sort((a, b) => a.seq - b.seq)
  const byId = new Map(items.map((r) => [r.id, r]))
  if (props.draft)
    return props.draft.routes.map((r) => {
      const item = r.id === null ? undefined : byId.get(r.id)
      return {
        key: r.id === null ? nextKey() : String(r.id),
        id: r.id,
        route: r.route,
        plannedDt: r.plannedDt,
        locked: !!item && item.tripStatusType !== TripStatus.PLANNED,
        cancelled: item?.tripStatusType === TripStatus.CANCELLED,
      }
    })
  if (items.length > 0)
    return items.map((r) => ({
      key: String(r.id),
      id: r.id,
      route: r.route,
      plannedDt: localTime(r.departedDt ?? r.plannedDt),
      locked: r.tripStatusType !== TripStatus.PLANNED,
      cancelled: r.tripStatusType === TripStatus.CANCELLED,
    }))
  return [{ key: nextKey(), id: null, route: null, plannedDt: null, locked: false, cancelled: false }]
}

const routes = ref<DraftRoute[]>(initialRoutes())
const routeOptions = shallowRef<RouteOption[]>([])
// расписания выбранных маршрутов — по id маршрута
const schedules = shallowRef(new Map<number, RouteSchedule>())

const running = ref(false)
// ошибка формы: проверки (formError) или запроса (shownError, запрос второй строкой); null — ошибки нет
const error = ref<ShownError | null>(null)

// в списке — маршруты всех видов, и завершённые: строка показывает те, что действуют в период маршрута рейса
// (activeFor), текущая дата не участвует
void busy.run(async () => {
  try {
    const [all] = await Promise.all([fetchRouteOptions({ kinds: [], states: [] }), dictManager.prepareDict('Station')])
    routeOptions.value = all
  } catch (e) {
    error.value = shownError(e)
  }
})

/** Загрузить расписания маршрутов, которых ещё нет. */
async function loadSchedules() {
  const missing = [...new Set(routes.value.map((r) => r.route))].filter(
    (id): id is number => id !== null && !schedules.value.has(id),
  )
  if (missing.length === 0) return
  try {
    const cards = await busy.run(Promise.all(missing.map((id) => fetchRoute(id))))
    const next = new Map(schedules.value)
    for (const c of cards) next.set(c.id, routeSchedule(c.points))
    schedules.value = next
  } catch (e) {
    error.value = shownError(e)
  }
}
void loadSchedules()

const optionOf = (route: number | null) => routeOptions.value.find((r) => r.id === route) ?? null
const numberOf = (route: number) => optionOf(route)?.routeNumber ?? String(route)
const routeText = (route: number | null) => {
  const o = optionOf(route)
  return o ? `${o.routeNumber} • ${o.name}` : ''
}

/** Схема рейса по строкам с маршрутом и временем. */
const schema = computed<SchemaRoute[]>(() =>
  routes.value
    .filter((r) => r.route !== null)
    .map((r) => {
      const s = schedules.value.get(r.route!)
      const dep = r.plannedDt ? new Date(r.plannedDt).getTime() : null
      return {
        key: r.key,
        routeNumber: numberOf(r.route!),
        stops: s?.stops ?? optionOf(r.route)?.stops ?? [],
        // время остановок по расписанию от планового отправления
        times: dep !== null && s ? s.arrivals.map((m) => dep + m * 60_000) : null,
        cancelled: r.cancelled,
      }
    }),
)

/** Маршрут каждого записанного маршрута рейса — по id маршрута рейса: прежний маршрут не проверяется на действие. */
const savedRoutes = new Map((props.trip?.tripRoutes ?? []).map((r) => [r.id, r.route]))

/** Ошибки рейса: показываются полосой над кнопками, сохранение не выполняется. */
const problems = computed(() => {
  if (routeOptions.value.length === 0) return []
  const res = draftErrors(routes.value, schedules.value, numberOf)
  for (const r of routes.value) {
    if (r.cancelled || r.route === null || (r.id !== null && savedRoutes.get(r.id) === r.route)) continue
    const option = routeOptions.value.find((o) => o.id === r.route)
    if (option && !activeFor(option, r.plannedDt))
      res.push(t('Маршрут {number} не действует в период маршрута рейса', { number: option.routeNumber }))
  }
  return res
})

/** Предупреждения о времени: плановое отправление уже прошло — маршрут рейса будет просроченным; сохранить можно. */
const pastWarnings = computed(() =>
  routes.value
    .filter((r) => !r.locked && !r.cancelled && r.route !== null && r.plannedDt !== null)
    .filter((r) => new Date(r.plannedDt!).getTime() < Date.now())
    .map((r) =>
      t('Маршрут {number}: плановое отправление уже прошло — маршрут рейса будет просроченным', {
        number: numberOf(r.route!),
      }),
    ),
)

function setRoute(index: number, route: number | null) {
  const r = routes.value[index]!
  r.route = route
  void loadSchedules().then(() => {
    // время не задано — время по умолчанию: когда маршруты перед ним бывают на его начальной станции
    if (r.plannedDt || index === 0) return
    const at = defaultTime(routes.value, index, schedules.value)
    if (at !== null) r.plannedDt = date.formatDate(new Date(at), 'YYYY-MM-DDTHH:mm')
  })
}

/** Время маршрута рейса; у первого — следующие неотправленные сдвигаются на ту же разницу. */
function setTime(index: number, value: string | null) {
  const r = routes.value[index]!
  const before = r.plannedDt
  r.plannedDt = value
  if (index !== 0 || !before || !value) return
  const delta = new Date(value).getTime() - new Date(before).getTime()
  for (const x of routes.value.slice(1)) {
    if (x.locked || !x.plannedDt) continue
    x.plannedDt = date.formatDate(new Date(new Date(x.plannedDt).getTime() + delta), 'YYYY-MM-DDTHH:mm')
  }
}

/** Можно ли сдвинуть строку на step: обе строки не закреплены. */
function canMove(index: number, step: number): boolean {
  const a = routes.value[index]
  const b = routes.value[index + step]
  return !!a && !!b && !a.locked && !b.locked
}

function move(index: number, step: number) {
  if (!canMove(index, step)) return
  const list = [...routes.value]
  const [item] = list.splice(index, 1)
  list.splice(index + step, 0, item!)
  routes.value = list
}

function remove(index: number) {
  routes.value = routes.value.filter((_, i) => i !== index)
}

function add() {
  routes.value = [
    ...routes.value,
    { key: nextKey(), id: null, route: null, plannedDt: null, locked: false, cancelled: false },
  ]
}

/** Тело запроса: все строки по порядку. */
const draftOf = (): TripDraft => ({
  routes: routes.value.map((r) => ({ id: r.id, route: r.route, plannedDt: r.plannedDt })),
})

/** Предупреждение: подпись и записи журнала под ней. */
interface Warning {
  title: string
  changes: CompositionChange[]
}

// правка рейса: планы, которые сохранение отменит или сдвинет, — по маршрутам рейса
const preview = shallowRef<CompositionChange[]>([])
let previewSeq = 0
watch(
  () => JSON.stringify(draftOf()),
  async () => {
    const trip = props.trip
    if (!trip || problems.value.length > 0) {
      preview.value = []
      return
    }
    const seq = ++previewSeq
    try {
      const list = await previewTripUpdate(trip.id, draftOf())
      if (seq === previewSeq) preview.value = list
    } catch {
      // предварительный показ — без ошибки: сохранение покажет её
      if (seq === previewSeq) preview.value = []
    }
  },
  { immediate: true },
)

/** Предупреждения: планы маршрутов рейса, которые будут отменены, — по маршрутам. */
const warnings = computed<Warning[]>(() => {
  const groups = new Map<string, CompositionChange[]>()
  for (const c of preview.value) {
    const number = c.tripRoute?.routeNumber ?? ''
    groups.set(number, [...(groups.get(number) ?? []), c])
  }
  return [...groups].map(([number, changes]) => ({
    title: t('Будут отменены планы маршрута {number}:', { number }),
    changes,
  }))
})

async function save() {
  if (problems.value.length > 0) {
    error.value = formError(problems.value[0]!)
    return
  }
  error.value = null
  running.value = true
  try {
    const draft = draftOf()
    emit('done', props.trip ? await updateTrip(props.trip.id, draft) : await createTrip(draft))
  } catch (e) {
    error.value = shownError(e)
  } finally {
    running.value = false
  }
}
</script>

<style scoped lang="scss">
// строки маршрутов: номер, маршрут, время, кнопки — колонками
.trip-new__routes {
  display: grid;
  grid-template-columns: max-content minmax(0, 1fr) max-content max-content;
  align-items: center;
  gap: 0.5rem 0.8rem;
}

.trip-new__seq {
  color: $zs-text-muted;
  font-size: 0.8rem;
}

.trip-new__locked {
  color: $zs-text-muted;
  font-size: 0.8rem;
}

.trip-new__buttons {
  display: flex;
  gap: 0.4rem;
}

// «+ Маршрут» — под кнопками строк
.trip-new__add {
  grid-column: 4;
  justify-self: stretch;
}

// второе предупреждение — с отступом от первого
.trip-new__warning + .trip-new__warning,
.trip-new__problem + .trip-new__warning {
  margin-top: 0.4rem;
}
</style>
