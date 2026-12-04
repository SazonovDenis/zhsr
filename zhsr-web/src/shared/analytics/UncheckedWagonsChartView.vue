<template>
  <ChartView
    :chart="view"
    :empty="data?.length ? '' : t('Вагонов в эксплуатации нет')"
    class="unchecked"
    :class="{ 'unchecked--detailed': detailed }"
  >
    <template v-if="detailed" #tools>
      <div class="q-mb-md">
        <div class="unchecked__tools">
          <DatePicker
            :model-value="atDay"
            label="По состоянию на:"
            date-text="По состоянию на"
            :nullable="false"
            :quick="DAYS"
            :presets="monthEnds"
            :short-count="3"
            @update:model-value="setDay"
          />
          <CbSegment v-model="rides" single required :values="RIDES_ITEMS" />
        </div>
        <div v-if="future" class="unchecked__future q-mt-xs">{{ t('Дата не может быть в будущем') }}</div>
      </div>
    </template>

    <template #default>
      <div v-if="detailed" class="unchecked__legend q-mb-md">
        <span v-for="band in LEGEND" :key="band.id" class="unchecked__legend-item">
          <i class="unchecked__swatch" :class="'unchecked--b' + band.id" />{{ t(band.text) }}
        </span>
        <span class="unchecked__legend-item"> <i class="unchecked__sample" />{{ t(RIDES_TEXT) }} </span>
        <span class="unchecked__legend-item">
          <i class="unchecked__sample unchecked__sample--stands" />{{ t(STANDS_TEXT) }}
        </span>
      </div>

      <div class="unchecked__charts">
        <section v-for="chart in charts" :key="chart.id" :class="{ unchecked__all: detailed && chart.id === 0 }">
          <div v-if="detailed" class="unchecked__title q-mb-sm">
            {{ chart.name }}
          </div>
          <div class="unchecked__pies">
            <figure v-for="line in chart.lines" :key="line.title" class="unchecked__pie q-ma-none">
              <svg v-if="line.sectors.length" class="unchecked__svg" viewBox="-50 -50 100 100">
                <a
                  v-for="sector in line.sectors"
                  :key="sector.key"
                  :href="linked ? router.resolve(listLocation(sector, line.route, line.code)).href : undefined"
                  :class="'unchecked--b' + sector.band"
                  @click="open($event, sector, line.route, line.code)"
                >
                  <title>{{ sectorTitle(sector) }}</title>
                  <path
                    :d="sector.path"
                    class="unchecked__sector"
                    :class="{ 'unchecked__sector--stands': !sector.rides }"
                  />
                  <text
                    v-if="sector.labeled"
                    :x="sector.x"
                    :y="sector.y"
                    class="unchecked__count"
                    font-size="7"
                    :class="{ 'unchecked__count--stands': !sector.rides }"
                  >
                    {{ sector.ids.length }}
                  </text>
                </a>
              </svg>
              <figcaption class="unchecked__name q-mt-xs">{{ t(line.title) }}</figcaption>
            </figure>
            <div v-if="!detailed && minis.length" class="unchecked__minis">
              <figure v-for="mini in minis" :key="mini.id" class="unchecked__mini q-ma-none" :title="mini.name">
                <svg class="unchecked__svg" viewBox="-50 -50 100 100">
                  <g v-for="sector in mini.sectors" :key="sector.key" :class="'unchecked--b' + sector.band">
                    <title>{{ sectorTitle(sector) }}</title>
                    <path
                      :d="sector.path"
                      class="unchecked__sector"
                      :class="{ 'unchecked__sector--stands': !sector.rides }"
                    />
                  </g>
                </svg>
                <figcaption class="unchecked__mini-name">{{ mini.name }}</figcaption>
              </figure>
            </div>
          </div>
        </section>
      </div>
    </template>
  </ChartView>
</template>

<script setup lang="ts">
import { date } from 'quasar'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import type { UncheckedWagonRow } from '@/api/analytics'
import { fetchUncheckedWagons } from '@/api/analytics'
import { CheckTemplateCode } from '@/api/checks'
import { t } from '@/boot/i18n'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import DatePicker from '@/shared/components/period/DatePicker.vue'
import type { DatePreset, QuickDate } from '@/shared/components/period/quickDates'
import { isMobile } from '@/shared/device'
import { dictManager } from '@/shared/dict/DictManager'
import { isoDateTime } from '@/shared/format'
import ChartView from './ChartView.vue'
import { useChart } from './useChart'

/**
 * Диаграмма «Вагоны без проверки»: две круговые диаграммы — по чек-листам вагона и по описям. Сектор — вагоны одной
 * давности проверки (цвет), угол пропорционален числу вагонов. В секторе вагоны в рейсе за последние 14 суток — внутри,
 * с основной заливкой, вагоны без рейса — снаружи, с бледной заливкой; размеры частей пропорциональны, но самая малая
 * не вырождается в точку. Внутри частей — число вагонов. Секторы идут от давно не проверенных к недавно проверенным.
 *
 * На десктопе в обоих видах клик по сектору открывает список чек-листов или описей вагонов сектора за год.
 *
 * detailed = false — ячейка дашборда: две линии по всем депо. detailed = true — окно раскрытой диаграммы:
 * дата, на которую показано состояние, отбор по рейсам, легенда, диаграмма по всем депо и на каждое депо. Закономерность с цифрами — по всем депо — уходит владельцу
 * событием find.
 */
const props = defineProps<{ detailed: boolean }>()
const emit = defineEmits<{ find: [text: string] }>()

/** Давность проверки: max — верхняя граница в сутках; у последней — проверок не было. */
const BANDS = [
  { id: 0, text: 'до 7 суток без проверки', max: 7 },
  { id: 1, text: '8-30 суток без проверки', max: 30 },
  { id: 2, text: '31-90 суток без проверки', max: 90 },
  { id: 3, text: 'больше 90 суток без проверки', max: Infinity },
  { id: 4, text: 'не проверяли ни разу', max: null },
]
const NEVER = 4
/** Легенда — от худших к лучшим. */
const LEGEND = [...BANDS].reverse()
const RIDES_TEXT = 'вагон был в рейсе за последние 14 суток'
const STANDS_TEXT = 'рейсов за 14 суток не было'
const KINDS = [
  { title: 'Чек-лист вагона', field: 'lastCheckDt', route: 'checks', code: null },
  { title: 'Опись экипировки', field: 'lastEquipDt', route: 'checks', code: CheckTemplateCode.EQUIPMENT },
] as const
/** Проверка свежая, если она не старше стольких суток. */
const FRESH_DAYS = 30
/** Вагон ходит в рейсы, если отправлялся не раньше стольких суток назад. */
const TRIP_DAYS = 14
/** Отбор вагонов: был в рейсе, не был, все. */
const RIDES_YES = 1
const RIDES_NO = 2
const RIDES_ALL = 3
const RIDES_ITEMS = [
  { id: RIDES_YES, text: 'Был в рейсе' },
  { id: RIDES_NO, text: 'Не был в рейсе' },
  { id: RIDES_ALL, text: 'Все' },
]
/** Кнопки готовых дат в рамке: сейчас, конец прошлого и позапрошлого месяца. */
const DAYS: QuickDate[] = ['now', 'prevMonthEnd', 'prevPrevMonthEnd']
/** Концы месяцев в списке окна даты: подписи по номеру месяца. */
const MONTH_END_TEXTS = [
  'на конец января',
  'на конец февраля',
  'на конец марта',
  'на конец апреля',
  'на конец мая',
  'на конец июня',
  'на конец июля',
  'на конец августа',
  'на конец сентября',
  'на конец октября',
  'на конец ноября',
  'на конец декабря',
]
/** Сколько прошлых месяцев в списке окна даты. */
const MONTH_ENDS = 12
/** Группа вагонов без депо приписки. */
const NO_DEPOT = -1

interface Cell {
  row: UncheckedWagonRow
  /** полных суток с последней проверки; null — проверок не было */
  days: number | null
  band: number
  stale: boolean
  /** отправлялся в рейс за последние 14 суток */
  rides: boolean
}

const view = useChart(
  fetchRows,
  (text) => emit('find', text),
  (rows) => {
    at.value = requestedAt
    return findText(rows)
  },
)
const { data, load } = view

/** Момент, по состоянию на который показана диаграмма: от него считается давность. */
const at = ref(new Date())
// момент последнего запроса: at сменится вместе с данными — до ответа показана прежняя диаграмма
let requestedAt = at.value

/** Секторы — ссылки на списки десктопа, и в миниатюре, и в раскрытой диаграмме; на телефоне таких списков нет. */
const linked = computed(() => !isMobile.value)

/**
 * Клик по сектору открывает список группы. В миниатюре он не доходит до ячейки дашборда, которая открыла бы раскрытую
 * диаграмму; клик с Ctrl, Shift или средней кнопкой оставлен браузеру (новая вкладка).
 */
function open(event: MouseEvent, sector: Sector, name: string, code: string | null) {
  if (!linked.value) return
  event.stopPropagation()
  if (event.ctrlKey || event.metaKey || event.shiftKey || event.button !== 0) return
  event.preventDefault()
  void router.push(listLocation(sector, name, code))
}

const route = useRoute()
const router = useRouter()

function isoDay(d: Date): string {
  return date.formatDate(d, 'YYYY-MM-DD')
}

/**
 * День, на который показано состояние. Хранится в адресе (?at=), чтобы возврат из списка показал тот же день; без него —
 * сегодня.
 */
const queryDay = route.query.at
const atDay = ref(
  props.detailed && typeof queryDay === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(queryDay)
    ? queryDay
    : isoDay(new Date()),
)
const future = computed(() => atDay.value > isoDay(new Date()))

/** Сегодня — текущий момент, другой день — его конец. */
function dayMoment(day: string): Date {
  if (day === isoDay(new Date())) return new Date()
  const [y, m, d] = day.split('-').map(Number)
  return new Date(y!, m! - 1, d, 23, 59, 59)
}

/** Список окна даты: сейчас и концы прошлых месяцев; год — если не текущий. */
const monthEnds = computed<DatePreset[]>(() => {
  const now = new Date()
  const ends = Array.from({ length: MONTH_ENDS }, (_, i) => new Date(now.getFullYear(), now.getMonth() - i, 0))
  return [
    { value: isoDay(now), label: t('Сейчас') },
    ...ends.map((d) => ({
      value: isoDay(d),
      label: t(MONTH_END_TEXTS[d.getMonth()]!) + (d.getFullYear() === now.getFullYear() ? '' : ` ${d.getFullYear()}`),
    })),
  ]
})

function setDay(day: string | null) {
  if (!day || day === atDay.value) return
  atDay.value = day
  if (future.value) return
  void router.replace({ query: { ...route.query, at: day === isoDay(new Date()) ? undefined : day } })
  void load()
}

/** Переход в список чек-листов или описей: вагоны сектора и год до показанной даты. */
function listLocation(sector: Sector, name: string, code: string | null) {
  return {
    name,
    query: {
      ...(code ? { code } : {}),
      wagons: sector.ids.join(','),
      from: date.formatDate(date.subtractFromDate(at.value, { years: 1 }), 'YYYY-MM-DD'),
      to: date.formatDate(at.value, 'YYYY-MM-DD'),
    },
  }
}

function daysSince(dt: string): number {
  return (at.value.getTime() - new Date(dt).getTime()) / 86400000
}

function toCell(row: UncheckedWagonRow, dt: string | null): Cell {
  const days = dt === null ? null : Math.max(0, Math.floor(daysSince(dt)))
  const band = days === null ? NEVER : BANDS.findIndex((b) => b.max !== null && days <= b.max)
  const stale = days === null || days > FRESH_DAYS
  const rides = row.lastTripDt !== null && daysSince(row.lastTripDt) <= TRIP_DAYS
  return { row, days, band, stale, rides }
}

const depots = computed(() =>
  [...new Set((data.value ?? []).map((r) => r.depot ?? NO_DEPOT))]
    .map((id) => ({ id, text: id === NO_DEPOT ? t('Депо не задано') : dictManager.getValue('Depot', id) }))
    .sort((a, b) => a.text.localeCompare(b.text)),
)

/** Линии мозаики: вагоны по чек-листам и по описям, от давно не проверенных к недавно проверенным. */
function toLines(rows: UncheckedWagonRow[]) {
  return KINDS.map((kind) => ({
    title: kind.title,
    route: kind.route,
    code: kind.code,
    cells: rows
      .map((r) => toCell(r, r[kind.field]))
      .filter(ridesMatch)
      .sort((a, b) => (a.days === b.days ? 0 : (b.days ?? Infinity) - (a.days ?? Infinity))),
  })).map((line) => ({ ...line, ...toPie(line.cells) }))
}

/** Радиус круга в единицах viewBox (−50…50). */
const RADIUS = 47
/** Число — на этой доле радиуса от центра у сектора без кольца. */
const LABEL_AT = 0.62
/** Число помещается, если часть сектора не уже и не тоньше этого (единицы viewBox). */
const LABEL_MIN_SIZE = 6
/** Минимальные доли радиуса: внутренняя часть (в рейсе) и кольцо (без рейса) не сливаются в точку и в линию. */
const MIN_INNER = 0.2
const MIN_RING = 0.1

/** Часть сектора — то, на что можно нажать: вагоны одной давности, в рейсе (внутри) или без рейса (снаружи). */
interface Sector {
  key: string
  band: number
  rides: boolean
  /** вагоны части */
  ids: number[]
  path: string
  x: number
  y: number
  labeled: boolean
}

function point(turn: number, radius: number): [number, number] {
  const angle = turn * 2 * Math.PI - Math.PI / 2
  return [radius * Math.cos(angle), radius * Math.sin(angle)]
}

function circlePath(radius: number): string {
  return `M0 ${-radius}A${radius} ${radius} 0 1 1 0 ${radius}A${radius} ${radius} 0 1 1 0 ${-radius}Z`
}

/** Кольцевой сектор от доли круга start шириной share, между радиусами inner и outer; inner = 0 — обычный сектор. */
function ringPath(start: number, share: number, inner: number, outer: number): string {
  if (share >= FULL) return circlePath(outer) + (inner > 0 ? circlePath(inner) : '')
  const large = share > 0.5 ? 1 : 0
  const [x0, y0] = point(start, outer)
  const [x1, y1] = point(start + share, outer)
  if (inner === 0) return `M0 0L${x0} ${y0}A${outer} ${outer} 0 ${large} 1 ${x1} ${y1}Z`
  const [x2, y2] = point(start + share, inner)
  const [x3, y3] = point(start, inner)
  return `M${x0} ${y0}A${outer} ${outer} 0 ${large} 1 ${x1} ${y1}L${x2} ${y2}A${inner} ${inner} 0 ${large} 0 ${x3} ${y3}Z`
}

/** Доля, с которой сектор считается целым кругом. */
const FULL = 0.9999

function toSector(
  band: number,
  rides: boolean,
  ids: number[],
  start: number,
  share: number,
  inner: number,
  outer: number,
) {
  const middle = inner === 0 ? outer * LABEL_AT : (inner + outer) / 2
  const [x, y] = share >= FULL && inner === 0 ? [0, 0] : point(start + share / 2, middle)
  return {
    key: `${band}-${rides}`,
    band,
    rides,
    ids,
    path: ringPath(start, share, inner, outer),
    x,
    y,
    labeled: outer - inner >= LABEL_MIN_SIZE && share * 2 * Math.PI * middle >= LABEL_MIN_SIZE,
  }
}

/**
 * Круг: сектор на каждую давность проверки (от худшей к лучшей), угол пропорционален числу вагонов. Внутри сектора:
 * вагоны в рейсе — от центра, основная заливка; вагоны без рейса — снаружи, бледная заливка. Площадь частей
 * пропорциональна числу вагонов, но внутренняя часть не меньше MIN_INNER радиуса, кольцо — не тоньше MIN_RING.
 */
function toPie(cells: Cell[]): { sectors: Sector[] } {
  const sectors: Sector[] = []
  let start = 0
  for (const band of [...BANDS].reverse()) {
    const inBand = cells.filter((c) => c.band === band.id)
    if (!inBand.length) continue
    const share = inBand.length / cells.length
    const rides = inBand.filter((c) => c.rides).map((c) => c.row.wagon.id)
    const stands = inBand.filter((c) => !c.rides).map((c) => c.row.wagon.id)
    const part = rides.length / inBand.length
    let inner = RADIUS * Math.sqrt(part)
    if (rides.length === 0) inner = 0
    else if (stands.length === 0) inner = RADIUS
    else inner = Math.min(Math.max(inner, RADIUS * MIN_INNER), RADIUS * (1 - MIN_RING))
    if (rides.length) sectors.push(toSector(band.id, true, rides, start, share, 0, inner))
    if (stands.length) sectors.push(toSector(band.id, false, stands, start, share, inner, RADIUS))
    start += share
  }
  return { sectors }
}

/** Отбор по рейсам; хранится в адресе (?rides=), чтобы возврат из списка показал тот же отбор. */
const rides = ref(RIDES_ITEMS.find((x) => x.id === Number(route.query.rides) && props.detailed)?.id ?? RIDES_ALL)
watch(rides, (id) => {
  void router.replace({ query: { ...route.query, rides: id === RIDES_ALL ? undefined : String(id) } })
})

function ridesMatch(cell: Cell): boolean {
  return rides.value === RIDES_ALL || cell.rides === (rides.value === RIDES_YES)
}

/** Доля вагонов без проверки дольше 30 суток: по ней депо идут от худших к лучшим. */
function staleShare(lines: ReturnType<typeof toLines>): number {
  const cells = lines.flatMap((l) => l.cells)
  return cells.filter((c) => c.stale).length / cells.length
}

/** Сколько малых кругов по депо в ячейке дашборда. */
const MINIS = 6

function laterOf(a: string | null, b: string | null): string | null {
  if (a === null || b === null) return a ?? b
  return new Date(a) > new Date(b) ? a : b
}

/**
 * Малые круги ячейки дашборда: депо с наибольшей долей вагонов без проверки дольше 30 суток. Круг — все проверки: у вагона
 * берётся последняя из проверок, чек-листа или описи.
 */
const minis = computed(() => {
  if (props.detailed) return []
  const rows = data.value ?? []
  return depots.value
    .map((d) => {
      const cells = rows
        .filter((r) => (r.depot ?? NO_DEPOT) === d.id)
        .map((r) => toCell(r, laterOf(r.lastCheckDt, r.lastEquipDt)))
      return {
        id: d.id,
        name: d.text,
        sectors: toPie(cells).sectors,
        stale: cells.filter((c) => c.stale).length / cells.length,
      }
    })
    .filter((d) => d.sectors.length > 0)
    .sort((a, b) => b.stale - a.stale)
    .slice(0, MINIS)
})

/**
 * Ячейка дашборда — одна диаграмма по всем депо; раскрытая — по всем депо, затем по диаграмме на каждое депо, от худших
 * к лучшим.
 */
const charts = computed(() => {
  const rows = data.value ?? []
  if (!props.detailed) return [{ id: 0, name: '', lines: toLines(rows) }]
  const byDepot = depots.value
    .map((d) => ({
      id: d.id,
      name: d.text,
      lines: toLines(rows.filter((r) => (r.depot ?? NO_DEPOT) === d.id)),
    }))
    // депо без вагонов по отбору не показывается
    .filter((d) => d.lines.some((l) => l.cells.length > 0))
    .sort((a, b) => staleShare(b.lines) - staleShare(a.lines))
  return [{ id: 0, name: t('Все депо'), lines: toLines(rows) }, ...byDepot]
})

function sectorTitle(sector: Sector): string {
  return [
    t('Вагонов: {n}', { n: sector.ids.length }),
    t(BANDS[sector.band]!.text),
    t(sector.rides ? RIDES_TEXT : STANDS_TEXT),
  ].join('\n')
}

/** Закономерность: вагоны, которые ходят в рейсы без свежей проверки, и ни разу не проверенные — по каждой мозаике. */
function findText(rows: UncheckedWagonRow[]): string {
  if (!rows.length) return ''
  return KINDS.map((kind) => {
    const cells = rows.map((r) => toCell(r, r[kind.field]))
    return t(
      '{name}: ходят в рейсы без проверки дольше 30 суток - вагонов {blind}; не проверяли ни разу - вагонов {never}.',
      {
        name: t(kind.title),
        blind: cells.filter((c) => c.rides && c.stale).length,
        never: cells.filter((c) => c.days === null).length,
      },
    )
  }).join(' ')
}

async function fetchRows(): Promise<UncheckedWagonRow[]> {
  requestedAt = dayMoment(atDay.value)
  const [rows] = await Promise.all([
    fetchUncheckedWagons(isoDateTime(requestedAt)),
    dictManager.prepareDict('Depot'),
    dictManager.prepareDict('WagonType'),
  ])
  return rows
}
if (future.value) atDay.value = isoDay(new Date())
void load()
</script>

<style scoped lang="scss">
.unchecked {
  --pie: 11rem;

  &--detailed {
    --pie: 15rem;
  }
}

.unchecked__tools {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 1rem;
}

.unchecked__future {
  color: $zs-danger;
  font-size: 0.8rem;
}

.unchecked__legend {
  display: flex;
  flex-wrap: wrap;
  gap: 0.5rem 1rem;
  color: $zs-text;
  font-size: 0.8rem;
}

.unchecked__legend-item {
  display: inline-flex;
  align-items: center;
  gap: 0.4rem;
}

// цвет давности в легенде: полоска, значок не значит «ездит» или «стоит»
.unchecked__swatch {
  width: 1.4rem;
  height: 0.6rem;
  border-radius: 0.2rem;
  background: var(--band);
}

.unchecked__charts {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 1rem;
  min-height: 0;
}

.unchecked--detailed .unchecked__charts {
  gap: 2rem;
}

.unchecked__title {
  font-size: 1rem;
  font-weight: 600;
}

.unchecked__pies {
  display: flex;
  flex-wrap: wrap;
  gap: 1rem 2rem;
}

.unchecked__pie {
  width: var(--pie);
}

.unchecked__name {
  color: $zs-text-muted;
  font-size: 0.8rem;
  text-align: center;
}

// диаграмма «Все депо» раскрытого вида — на четверть крупнее остальных
.unchecked__all {
  --pie: 18.8rem;
}

// малые круги по депо: переносятся по ширине ячейки
.unchecked__minis {
  display: flex;
  flex: 1;
  flex-wrap: wrap;
  align-content: start;
  gap: 0.8rem 1rem;
}

.unchecked__mini {
  flex: none;
  width: 5.5rem;
  min-width: 0;
}

.unchecked__mini-name {
  overflow: hidden;
  color: $zs-text-muted;
  font-size: 0.7rem;
  text-align: center;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.unchecked__svg {
  display: block;
  width: 100%;
  height: auto;
}

// часть сектора: вагоны в рейсе — основная заливка, вагоны без рейса — бледная; внутри линий нет
.unchecked__sector {
  fill: var(--band);
  fill-rule: evenodd;
  cursor: pointer;

  &--stands {
    fill: color-mix(in srgb, var(--band) 25%, transparent);
  }
}

.unchecked__count {
  fill: var(--on);
  text-anchor: middle;
  dominant-baseline: central;
  pointer-events: none;

  &--stands {
    fill: $zs-text;
  }
}

// образцы в легенде: основная и бледная заливка, без цвета давности
.unchecked__sample {
  width: 1rem;
  height: 1rem;
  border: 0.1rem solid $zs-text-faint;
  border-radius: 50%;
  background: $zs-text-faint;
  box-sizing: border-box;

  &--stands {
    background: color-mix(in srgb, $zs-text-faint 25%, transparent);
  }
}

// давность проверки: от зелёного (свежая) через жёлтый к красному (проверок не было); --on — цвет числа на заливке
.unchecked--b0 {
  --band: #2e9d6a;
  --on: #fff;
}
.unchecked--b1 {
  --band: #a5d065;
  --on: #1f2d12;
}
.unchecked--b2 {
  --band: #f7d046;
  --on: #3a2f00;
}
.unchecked--b3 {
  --band: #ef8a3c;
  --on: #3b1d00;
}
.unchecked--b4 {
  --band: #c62828;
  --on: #fff;
}
</style>
