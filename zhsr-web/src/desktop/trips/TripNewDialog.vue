<template>
  <FormDialog
    v-model:show="show"
    :title="trip ? 'Редактирование рейса' : 'Создание рейса'"
    :ok-text="trip ? 'Сохранить' : 'Создать рейс'"
    width="96rem"
    min-height="lg"
    :running="running"
    :error="error"
    @ok="save"
  >
    <!-- слева — схема и маршруты рейса, справа — карта всех маршрутов -->
    <div class="trip-new">
      <div class="trip-new__main">
        <!-- схема рейса: начальные и конечные станции маршрутов, ответвления и параллельные маршруты -->
        <TripSchema v-if="schema.length > 0" :routes="schema" class="q-mb-md" />

        <!-- маршруты рейса по порядку: маршрут, плановое отправление, «Вверх», «Вниз», «Удалить»; в списке маршрутов
             строки — только те, что начинаются на остановке маршрутов перед ней; последняя строка — всегда пустая -->
        <div class="trip-new__routes" @focusin="onFocus">
          <template v-for="(r, index) in routes" :key="r.key">
            <span class="trip-new__seq">{{ index + 1 }}</span>
            <div :class="{ 'trip-new__locked': r.locked }" :data-route-key="r.key">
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
                :disable="r.locked || index === routes.length - 1"
                @click="remove(index)"
              />
            </span>
          </template>
        </div>
      </div>
      <TripRoutesMap :routes="mapRoutes" :selected="focused" class="trip-new__map" />
    </div>

    <!-- подсказка — в подвале, перед кнопкой «Создать рейс» -->
    <template v-if="!trip" #actions-left>
      <div class="trip-new__hint">
        {{
          t(
            'Рейс создаётся в статусе «План». Каждый следующий маршрут начинается на промежуточной или конечной остановке одного из маршрутов перед ним.',
          )
        }}
      </div>
    </template>

    <!-- ошибки рейса и предупреждения о сохранении — полосой над кнопками -->
    <template v-if="shownProblems.length > 0 || warnings.length > 0 || pastWarnings.length > 0" #warnings>
      <div v-for="p in shownProblems" :key="p" class="trip-new__problem">{{ p }}</div>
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
import type { MapRoute } from '@/shared/components/map/TripRoutesMap.vue'
import TripRoutesMap from '@/shared/components/map/TripRoutesMap.vue'
import DatePicker from '@/shared/components/period/DatePicker.vue'
import TripSchema from '@/shared/trips/TripSchema.vue'
import type { SchemaRoute } from '@/shared/trips/tripSchema'
import RouteSelect from '../routes/RouteSelect.vue'
import type { DraftRoute, RouteSchedule } from './tripDraftRules'
import {
  activeFor,
  compatibleOptions,
  defaultFirstTime,
  defaultTime,
  draftErrors,
  routeSchedule,
} from './tripDraftRules'

/**
 * Диалог «Создание рейса» и «Редактирование рейса» (задан trip, Ф-РЕЙ-01, Ф-РЕЙ-07): маршруты рейса по порядку — у
 * каждого маршрут и плановое отправление, кнопки «Вверх», «Вниз», «Удалить». Последняя строка — всегда пустая: после выбора
 * маршрута в ней появляется следующая. Строка без маршрута считается отсутствующей: не проверяется и не сохраняется.
 * Над списком — схема рейса, справа — карта всех маршрутов рейса: маршрут, в поле выбора которого стоит фокус, на ней
 * подсвечен. Добавленному маршруту время подставляется: первому маршруту нового рейса — завтра во время отправления по
 * маршруту, следующим — когда маршруты перед ними бывают на их начальной станции; правка времени первого маршрута сдвигает следующие на ту же разницу. Отправленные и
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
  return []
}

const routes = ref<DraftRoute[]>(initialRoutes())

/** Маршруты рейса без пустых строк: строка без маршрута считается отсутствующей. */
const filledRoutes = computed(() => routes.value.filter((r) => r.route !== null))

// последняя строка — пустая, и в конце списка она одна
watch(
  routes,
  (list) => {
    const count = list.findLastIndex((r) => r.route !== null) + 1
    if (list.length === count + 1) return
    routes.value = [
      ...list.slice(0, count),
      list[count] ?? { key: nextKey(), id: null, route: null, plannedDt: null, locked: false, cancelled: false },
    ]
  },
  { deep: true, immediate: true },
)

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
// маршруту без времени (окно открыто снова после создания нового маршрута) время подставляется
void loadSchedules().then(() => fillTimes(0))

const optionOf = (route: number | null) => routeOptions.value.find((r) => r.id === route) ?? null
const numberOf = (route: number) => optionOf(route)?.routeNumber ?? String(route)
const routeText = (route: number | null) => {
  const o = optionOf(route)
  return o ? `${o.routeNumber} • ${o.name}` : ''
}

/** Схема рейса по строкам с маршрутом и временем. */
const schema = computed<SchemaRoute[]>(() =>
  filledRoutes.value.map((r) => {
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

/** Маршруты рейса на карте: появляются, когда загружено расписание со всеми станциями. */
const mapRoutes = computed<MapRoute[]>(() =>
  filledRoutes.value.flatMap((r) => {
    const s = schedules.value.get(r.route!)
    return s ? [{ key: r.key, stations: s.stations, stops: s.stops, cancelled: r.cancelled }] : []
  }),
)

// строка, в поле маршрута которой стоит фокус, — её маршрут подсвечен на карте. Фокус вне списка маршрутов (на карте)
// подсветку не снимает: подсвеченный участок можно рассмотреть
const focused = ref<string | null>(null)

function onFocus(e: FocusEvent) {
  focused.value = (e.target as HTMLElement).closest<HTMLElement>('[data-route-key]')?.dataset.routeKey ?? null
}

/** Маршрут каждого записанного маршрута рейса — по id маршрута рейса: прежний маршрут не проверяется на действие. */
const savedRoutes = new Map((props.trip?.tripRoutes ?? []).map((r) => [r.id, r.route]))

/** Ошибки рейса: сохранение не выполняется. */
const problems = computed(() => {
  if (routeOptions.value.length === 0) return []
  const res = draftErrors(filledRoutes.value, schedules.value, numberOf)
  for (const r of filledRoutes.value) {
    if (r.cancelled || (r.id !== null && savedRoutes.get(r.id) === r.route)) continue
    const option = routeOptions.value.find((o) => o.id === r.route)
    if (option && !activeFor(option, r.plannedDt))
      res.push(t('Маршрут {number} не действует в период маршрута рейса', { number: option.routeNumber }))
  }
  return res
})

/** Ошибки полосой над кнопками; пока расписания загружаются, время ещё не подставлено — ошибок не показываем. */
const shownProblems = computed(() => (busy.active.value ? [] : problems.value))

/** Предупреждения о времени: плановое отправление уже прошло — маршрут рейса будет просроченным; сохранить можно. */
const pastWarnings = computed(() =>
  filledRoutes.value
    .filter((r) => !r.locked && !r.cancelled && r.plannedDt !== null)
    .filter((r) => new Date(r.plannedDt!).getTime() < Date.now())
    .map((r) =>
      t('Маршрут {number}: плановое отправление уже прошло — маршрут рейса будет просроченным', {
        number: numberOf(r.route!),
      }),
    ),
)

// строки, время которых подставлено, а не введено: пересчитываются, когда меняются маршруты перед ними
const autoTimeKeys = new Set<string>()

function setRoute(index: number, route: number | null) {
  const r = routes.value[index]!
  r.route = route
  void loadSchedules().then(() => {
    // пока расписание загружалось, строку могли передвинуть или удалить
    const at = routes.value.findIndex((x) => x.key === r.key)
    if (at >= 0) fillTimes(at)
  })
}

/** Время маршрута рейса, которое ввёл пользователь; подставленное время следующих пересчитывается. */
function setTime(index: number, value: string | null) {
  autoTimeKeys.delete(routes.value[index]!.key)
  assignTime(index, value)
  fillTimes(index + 1)
}

/**
 * Подставить время по цепочке, начиная со строки from: первому маршруту нового рейса — завтра во время отправления по
 * маршруту, следующему — когда маршрут перед ним бывает на его начальной станции; ответвления от одного маршрута идут
 * параллельно. Время, введённое пользователем, не заменяется.
 */
function fillTimes(from: number) {
  for (let i = from; i < routes.value.length; i++) {
    const r = routes.value[i]!
    if (r.route === null || r.locked || (r.plannedDt && !autoTimeKeys.has(r.key))) continue
    const isFirst = r === filledRoutes.value[0]
    const value = isFirst
      ? props.trip
        ? null
        : defaultFirstTime(schedules.value.get(r.route))
      : defaultTime(routes.value, i, schedules.value)
    if (value === null) continue
    autoTimeKeys.add(r.key)
    assignTime(i, typeof value === 'number' ? date.formatDate(value, 'YYYY-MM-DDTHH:mm') : value)
  }
}

/** Записать время маршрута рейса; у первого — следующие неотправленные сдвигаются на ту же разницу. */
function assignTime(index: number, value: string | null) {
  const r = routes.value[index]!
  const before = r.plannedDt
  r.plannedDt = value
  if (r !== filledRoutes.value[0] || !before || !value) return
  const delta = new Date(value).getTime() - new Date(before).getTime()
  for (const x of routes.value.slice(index + 1)) {
    if (x.locked || !x.plannedDt) continue
    x.plannedDt = date.formatDate(new Date(new Date(x.plannedDt).getTime() + delta), 'YYYY-MM-DDTHH:mm')
  }
}

/** Можно ли сдвинуть строку на step: обе строки не закреплены, последняя (пустая) остаётся последней. */
function canMove(index: number, step: number): boolean {
  const a = routes.value[index]
  const b = routes.value[index + step]
  const last = routes.value.length - 1
  return !!a && !!b && !a.locked && !b.locked && index < last && index + step < last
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

/** Тело запроса: строки с маршрутом по порядку. */
const draftOf = (): TripDraft => ({
  routes: filledRoutes.value.map((r) => ({ id: r.id, route: r.route, plannedDt: r.plannedDt })),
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
    if (!trip || filledRoutes.value.length === 0 || problems.value.length > 0) {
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
  if (filledRoutes.value.length === 0) {
    error.value = formError(t('Выберите маршрут рейса'))
    return
  }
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
.trip-new {
  display: flex;
  flex: 1 1 auto;
  gap: 1rem;
  min-height: 0;
}

// маршрутов много — прокручивается только левая часть, карта остаётся на месте
.trip-new__main {
  flex: 1 1 52rem;
  min-width: 0;
  overflow-y: auto;
}

.trip-new__map {
  flex: 1 1 38rem;
  min-width: 0;
}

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

// подсказка в подвале: занимает всё место между «Отмена» и «Создать рейс», прижата вправо, длинная — переносится
.trip-new__hint {
  flex: 1 1 0;
  min-width: 0;
  color: $zs-text-muted;
  font-size: 0.8rem;
  text-align: right;

  // распорка подвала забрала бы половину места
  & ~ :deep(.q-space) {
    display: none;
  }

  // «Создать рейс» — одной строкой: подсказка кнопку не сжимает
  & ~ :deep(.q-btn) {
    flex: none;
    white-space: nowrap;
  }
}

// второе предупреждение — с отступом от первого
.trip-new__warning + .trip-new__warning,
.trip-new__problem + .trip-new__warning {
  margin-top: 0.4rem;
}
</style>
