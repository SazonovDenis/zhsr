<template>
  <div class="board-map">
    <div ref="mapEl" class="board-map__map" />
  </div>
</template>

<script setup lang="ts">
import 'leaflet/dist/leaflet.css'

import type { LatLngBounds, LayerGroup, Map as LeafletMap } from 'leaflet'
import { divIcon, latLngBounds, layerGroup, map as createMap, marker, polyline, tileLayer } from 'leaflet'
import { computed, nextTick, onBeforeUnmount, onMounted, shallowRef, watch } from 'vue'

import type { BoardStation, BoardTrain, BoardTrip } from '@/api/board'
import { BoardTrainStatus } from '@/api/board'
import { t } from '@/boot/i18n'
import type { MapPoint } from '@/api/stages'
import type { PointMark } from '@/shared/components/map/mapMarks'
import { DEFAULT_CENTER, DEFAULT_ZOOM, thinnedMarks } from '@/shared/components/map/mapMarks'
import { isLate, stopTrainStatus, trainTone } from './boardText'

/**
 * Карта табло. Рейс открыт (trip) — линия маршрута, остановки и поезд; иначе — поезда в пути (trains) и станция табло.
 * Станции — кружки с подписью, как на других картах. Поезд — своё оформление: крупный синий кружок с обводкой,
 * подпись «№ 2/1» и название рейса полужирным на белой плашке; опаздывающий — оранжевый; поезд открытого рейса
 * пульсирует.
 */
const props = defineProps<{
  trip: BoardTrip | null
  trains: BoardTrain[]
  /** станция табло или станция пассажира в карточке */
  station: BoardStation | null
  /** остановка рейса, выбранная в карточке; null — рейс не открыт */
  seq: number | null
  /** момент показа, мс */
  now: number
}>()

interface TrainMark {
  id: number
  point: { x: number; y: number }
  text: string
  /** BoardTrainStatus */
  status: number
  /** поезд открытого рейса */
  open: boolean
  /** весь маршрут и сколько его первых точек поезд проехал (общая карта) */
  route: MapPoint[]
  passed: number
  /** точка маршрута впереди поезда: куда он направлен */
  ahead: MapPoint | null
}

/** Масштаб города: крупнее автомасштаб не подходит. */
const MAX_ZOOM = 11
/** Какую часть карты занимает остаток маршрута, как минимум. */
const REST_PART = 0.1

const mapEl = shallowRef<HTMLElement | null>(null)
let leaflet: LeafletMap | null = null
let layer: LayerGroup | null = null
let resizeObserver: ResizeObserver | null = null
// вписать, когда у карты появится размер: без него Leaflet не считает масштаб
let pending: LatLngBounds | null = null

/** Остановки рейса либо станция табло. */
const stations = computed<PointMark[]>(() => {
  if (props.trip) {
    return props.trip.stops
      .filter((stop) => stop.station.point)
      .map((stop) => ({ id: stop.station.id, point: stop.station.point!, text: stop.station.name }))
  }
  return props.station?.point ? [{ id: props.station.id, point: props.station.point, text: props.station.name }] : []
})

/** Подпись поезда: номер и название рейса. */
function trainText(trainNumber: string, routeName: string): string {
  return `${t('№ {n}', { n: trainNumber })} ${routeName}`
}

/** Поезд открытого рейса: на ходу — по GPS, не отправился — на начальной станции. */
const own = computed<TrainMark | null>(() => {
  const trip = props.trip
  if (!trip) return null
  const point = trip.position ?? trip.stops.find((stop) => stop.station.point)?.station.point ?? null
  if (!point) return null
  // цвет — по состоянию на выбранной станции, а не там, где рейс сейчас
  const status = props.seq === null ? trip.trainStatus : stopTrainStatus(trip, props.seq, props.now)
  return {
    id: trip.id,
    point,
    text: trainText(trip.trainNumber, trip.routeName),
    status,
    open: true,
    route: [],
    passed: 0,
    ahead: null,
  }
})

/** Поезда карты: рейс открыт — только он, иначе все поезда списка и в пути. */
const trains = computed<TrainMark[]>(() => {
  if (props.trip) return own.value ? [own.value] : []
  const others = props.trains
    .filter((train) => train.trip !== props.trip?.id)
    .map((train) => ({
      id: train.trip,
      point: train.point,
      text: trainText(train.trainNumber, train.routeName),
      status: train.status,
      open: false,
      route: train.route,
      passed: train.passed,
      ahead: train.ahead,
    }))
  return others
})

/** Станция: кольцо, как в шкале остановок; станция табло или пассажира — тёмный шарик крупнее. */
function stationIcon(text: string, label: 'left' | 'right' | null, selected: boolean) {
  const root = document.createElement('div')
  root.className = `board-station${selected ? ' board-station--mine' : ''}`
  root.append(Object.assign(document.createElement('span'), { className: 'board-station__dot' }))
  if (label) {
    root.append(
      Object.assign(document.createElement('span'), {
        className: `board-station__lab board-station__lab--${label}`,
        textContent: text,
      }),
    )
  }
  return divIcon({ html: root, className: 'board-station-icon', iconSize: [0, 0] })
}

/** Номер точки линии, ближайшей к точке; от from до to включительно. */
function nearest(line: MapPoint[], p: MapPoint, from: number, to: number): number {
  const k = Math.cos((p.y * Math.PI) / 180)
  let best = from
  let bestDistance = Infinity
  for (let i = from; i <= to; i++) {
    const d = ((line[i]!.x - p.x) * k) ** 2 + (line[i]!.y - p.y) ** 2
    if (d < bestDistance) {
      bestDistance = d
      best = i
    }
  }
  return best
}

/**
 * Номер точки линии для километра маршрута: по доле километра ищется ближайшая точка рядом — станция, которую маршрут
 * проходит дважды, не путается.
 */
function lineIndex(line: MapPoint[], p: MapPoint, km: number | null, total: number): number {
  if (km === null || total <= 0) return nearest(line, p, 0, line.length - 1)
  const guess = Math.round((km / total) * (line.length - 1))
  const window = Math.max(3, Math.round(line.length * 0.08))
  return nearest(line, p, Math.max(0, guess - window), Math.min(line.length - 1, guess + window))
}

/** Линия поезда открытого рейса до выбранной станции. */
interface Ride {
  /** пройденная часть маршрута: от начальной станции до поезда */
  segment: MapPoint[]
  /** остаток маршрута: от поезда до конечной станции */
  rest: MapPoint[]
  /** точки линии для направления движения: поезд и следующая за ним */
  from: MapPoint
  to: MapPoint
}

const ride = computed<Ride | null>(() => {
  const trip = props.trip
  const train = own.value
  if (!trip || !train || props.seq === null || trip.line.length < 2) return null
  const stop = trip.stops.find((s) => s.seq === props.seq)
  if (!stop?.station.point) return null
  const line = trip.line
  const total = trip.stops[trip.stops.length - 1]!.km
  const trainAt = lineIndex(line, train.point, trip.departed ? trip.positionKm : 0, total)
  // пройденная часть маршрута: от начальной станции до поезда; не отправился — пусто
  const segment = trip.departed ? [...line.slice(0, trainAt + 1), train.point] : []
  // поезд идёт по маршруту вперёд: стрелка смотрит на следующую точку линии, на станцию (до неё) или от неё (после)
  const next = line[Math.min(line.length - 1, trainAt + 2)]!
  const before = line[Math.max(0, trainAt - 2)]!
  const rest = trip.departed ? [train.point, ...line.slice(trainAt + 1)] : line
  return {
    segment,
    rest,
    from: trainAt === line.length - 1 ? before : train.point,
    to: trainAt === line.length - 1 ? train.point : next,
  }
})

/** Угол стрелки на экране, градусов по часовой от направления вверх. */
function arrowAngle(m: LeafletMap, from: MapPoint, to: MapPoint): number {
  const a = m.latLngToContainerPoint([from.y, from.x])
  const b = m.latLngToContainerPoint([to.y, to.x])
  return (Math.atan2(b.x - a.x, a.y - b.y) * 180) / Math.PI
}

function trainIcon(train: TrainMark, angle: number | null = null) {
  const root = document.createElement('div')
  root.className = `board-train board-train--${trainTone(train.status)}${train.open ? ' board-train--open' : ''}`
  if (train.open) root.append(Object.assign(document.createElement('span'), { className: 'board-train__pulse' }))
  // стрелка слита с кружком: основание — дуга окружности рейса, остриё наружу (1 единица = 0,1rem, центр 16;16)
  if (angle !== null) {
    const svgNs = 'http://www.w3.org/2000/svg'
    const arrow = document.createElementNS(svgNs, 'svg')
    arrow.setAttribute('class', 'board-train__arrow')
    arrow.setAttribute('viewBox', '0 0 32 32')
    arrow.style.transform = `rotate(${angle}deg)`
    const wedge = document.createElementNS(svgNs, 'path')
    wedge.setAttribute('d', 'M10.21 9.11 L16 0.5 L21.79 9.11 A9 9 0 0 0 10.21 9.11 Z')
    arrow.append(wedge)
    root.append(arrow)
  }
  // значок поезда — тот же, что в «Поезд здесь» в карточке
  root.append(
    Object.assign(document.createElement('span'), {
      className: 'board-train__dot q-icon notranslate material-icons',
      textContent: 'train',
    }),
  )
  // рейс открыт — подписан только он, остальные поезда просто кружки
  if (train.open || !props.trip) {
    root.append(
      Object.assign(document.createElement('span'), { className: 'board-train__lab', textContent: train.text }),
    )
  }
  // размер задаёт оформление: Leaflet помещает значок в точку по центру кружка
  return divIcon({ html: root, className: 'board-train-icon', iconSize: [0, 0] })
}

function draw() {
  const m = leaflet
  if (!m || !layer) return
  layer.clearLayers()
  if (props.trip && props.trip.line.length > 1) {
    // весь маршрут — тонкой серой линией
    polyline(
      props.trip.line.map((p): [number, number] => [p.y, p.x]),
      { className: 'board-route', interactive: false },
    ).addTo(layer)
  }
  // пройденная часть маршрута — оранжевым, если рейс опаздывает, иначе синим; оставшаяся — серая
  if (ride.value && props.trip && ride.value.segment.length > 1) {
    polyline(
      ride.value.segment.map((p): [number, number] => [p.y, p.x]),
      {
        className: `board-route-passed board-route-passed--${isLate(props.trip.delayMin) ? 'late' : 'ok'}`,
        interactive: false,
      },
    ).addTo(layer)
  }
  const selectedId = props.station?.id
  // станция пассажира важнее остальных
  const marks = [...stations.value].sort((a, b) => Number(b.id === selectedId) - Number(a.id === selectedId))
  const must = new Set(selectedId === undefined ? [] : [selectedId])
  for (const shown of thinnedMarks(m, marks, must)) {
    marker([shown.mark.point.y, shown.mark.point.x], {
      icon: stationIcon(shown.mark.text, shown.label, shown.mark.id === selectedId),
      interactive: false,
      keyboard: false,
    }).addTo(layer)
  }
  // общая карта: весь маршрут каждого поезда; пройденная часть — оранжевым у опаздывающего, иначе синим
  if (!props.trip) {
    for (const train of trains.value) {
      if (train.route.length < 2) continue
      polyline(
        train.route.map((p): [number, number] => [p.y, p.x]),
        { className: 'board-route', interactive: false },
      ).addTo(layer)
    }
    for (const train of trains.value) {
      if (train.passed < 1) continue
      polyline(
        [...train.route.slice(0, train.passed), train.point].map((p): [number, number] => [p.y, p.x]),
        {
          className: `board-route-passed board-route-passed--${train.status === BoardTrainStatus.LATE ? 'late' : 'ok'}`,
          interactive: false,
        },
      ).addTo(layer)
    }
  }
  // открытый рейс рисуется последним — поверх остальных
  for (const train of [...trains.value].sort((a, b) => Number(a.open) - Number(b.open))) {
    const angle = train.open
      ? ride.value
        ? arrowAngle(m, ride.value.from, ride.value.to)
        : null
      : train.ahead
        ? arrowAngle(m, train.point, train.ahead)
        : null
    marker([train.point.y, train.point.x], {
      icon: trainIcon(train, angle),
      interactive: false,
      keyboard: false,
    }).addTo(layer)
  }
}

function allBounds(): LatLngBounds | null {
  // рейс открыт — весь маршрут (линия, остановки, положение рейса); остаток — не меньше REST_PART карты; иначе — всё, что показано: станции, поезда и их маршруты целиком
  const points = props.trip
    ? [
        ...props.trip.line,
        ...props.trip.stops.flatMap((s) => (s.station.point ? [s.station.point] : [])),
        ...(own.value ? [own.value.point] : []),
      ]
    : [...stations.value.map((s) => s.point), ...trains.value.flatMap((tr) => [tr.point, ...tr.route])]
  return points.length === 0 ? null : latLngBounds(points.map((p) => [p.y, p.x]))
}

/** Зазор от подписи до края карты, rem. */
const LABEL_GAP_REM = 0.5
/** Сколько раз карта уточняет поля под подписи: после каждого вписывания подписи встают по-новому. */
const LABEL_PASSES = 3

/**
 * Подписи станций и поездов не выходят за край карты: карта вписывается заново с полями на ширину вылезших подписей.
 * Подписи рисуются при перемещении карты (moveend → draw), поэтому их размеры известны сразу после вписывания.
 */
function fitLabels(m: LeafletMap, full: LatLngBounds) {
  const el = mapEl.value
  if (!el) return
  const gap = LABEL_GAP_REM * parseFloat(getComputedStyle(document.documentElement).fontSize)
  const pad = { left: 0, top: 0, right: 0, bottom: 0 }
  for (let pass = 0; pass < LABEL_PASSES; pass++) {
    const box = el.getBoundingClientRect()
    const over = { left: 0, top: 0, right: 0, bottom: 0 }
    for (const lab of el.querySelectorAll('.board-station__lab, .board-train__lab')) {
      const r = lab.getBoundingClientRect()
      over.left = Math.max(over.left, box.left + gap - r.left)
      over.top = Math.max(over.top, box.top + gap - r.top)
      over.right = Math.max(over.right, r.right - box.right + gap)
      over.bottom = Math.max(over.bottom, r.bottom - box.bottom + gap)
    }
    if (over.left <= 0 && over.top <= 0 && over.right <= 0 && over.bottom <= 0) return
    pad.left += Math.max(0, over.left)
    pad.top += Math.max(0, over.top)
    pad.right += Math.max(0, over.right)
    pad.bottom += Math.max(0, over.bottom)
    // поля не съедают карту: на маршрут остаётся не меньше трети по каждой стороне
    const size = m.getSize()
    const shrinkX = Math.min(1, (size.x * 2) / 3 / (pad.left + pad.right || 1))
    const shrinkY = Math.min(1, (size.y * 2) / 3 / (pad.top + pad.bottom || 1))
    pad.left *= shrinkX
    pad.right *= shrinkX
    pad.top *= shrinkY
    pad.bottom *= shrinkY
    m.fitBounds(full, {
      maxZoom: MAX_ZOOM,
      animate: false,
      paddingTopLeft: [pad.left, pad.top],
      paddingBottomRight: [pad.right, pad.bottom],
    })
  }
}

function applyFit() {
  const m = leaflet
  if (!m || !pending) return
  const size = m.getSize()
  if (size.x === 0 || size.y === 0) return
  const bounds = pending
  pending = null
  const full = bounds.pad(0.1)
  // не крупнее масштаба города (MAX_ZOOM): короткий маршрут не растягивается до улиц
  m.fitBounds(full, { maxZoom: MAX_ZOOM, animate: false })
  fitLabels(m, full)
  // остаток маршрута занимает не меньше REST_PART карты: иначе карта приближается к остатку (но не крупнее города)
  const rest = props.trip ? ride.value?.rest : null
  if (!rest || rest.length < 2) return
  const part = latLngBounds(rest.map((p): [number, number] => [p.y, p.x]))
  const zoom = m.getZoom()
  const from = m.project(part.getSouthWest(), zoom)
  const to = m.project(part.getNorthEast(), zoom)
  const share = Math.max(Math.abs(to.x - from.x) / size.x, Math.abs(from.y - to.y) / size.y)
  if (share === 0 || share >= REST_PART) return
  m.setView(part.getCenter(), Math.min(MAX_ZOOM, zoom + Math.log2(REST_PART / share)), { animate: false })
}

/** Вписать в карту всё, что она показывает. */
function fit() {
  pending = allBounds()
  applyFit()
}

onMounted(() => {
  if (!mapEl.value) return
  const m = createMap(mapEl.value, {
    center: DEFAULT_CENTER,
    zoom: DEFAULT_ZOOM,
    doubleClickZoom: false,
    // дробный масштаб: автомасштаб подходит вплотную, а не к ближайшему целому уровню с большим запасом
    zoomSnap: 0.1,
  })
  leaflet = m
  m.attributionControl.setPrefix(false)
  tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
    maxZoom: 19,
    attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a>',
  }).addTo(m)
  layer = layerGroup().addTo(m)
  m.on('moveend', draw)
  draw()
  fit()
  resizeObserver = new ResizeObserver(() => {
    m.invalidateSize()
    applyFit()
  })
  resizeObserver.observe(mapEl.value)
})

onBeforeUnmount(() => {
  resizeObserver?.disconnect()
  resizeObserver = null
  leaflet?.remove()
  leaflet = null
  layer = null
})

watch([stations, trains, ride, () => props.trip?.line], draw)
// рейс открыт или закрыт — карта вписывает всё, что показывает
watch(
  () => props.trip?.id ?? null,
  async () => {
    await nextTick()
    fit()
  },
)
// набор показанных поездов изменился (другой вид табло, поезда загружены) — карта вписывает всё показанное
watch(
  () => props.trains.map((train) => train.trip).join(','),
  async () => {
    await nextTick()
    if (!props.trip) fit()
  },
)
</script>

<style scoped lang="scss">
.board-map {
  position: relative;
  // свой слой: кнопки карты (z-index Leaflet) не выходят поверх списков и меню
  z-index: 0;
  width: 100%;
  height: 100%;
  min-height: 0;
  border: 0.0625rem solid $zs-border;
  border-radius: 0.3rem;
  overflow: hidden;
  background: $zs-bg-header;
}

.board-map__map {
  position: absolute;
  inset: 0;
  font-family: $zs-font;
}
</style>

<style lang="scss">
// станции: чёрный кружок и чёрная подпись (значки рисует Leaflet вне компонента: стили не scoped)
.board-station-icon {
  overflow: visible;
  border: 0;
  background: transparent;
}

.board-station {
  position: relative;
  width: 0;
  height: 0;
}

.board-station__dot {
  position: absolute;
  top: -0.425rem;
  left: -0.425rem;
  box-sizing: border-box;
  width: 0.85rem;
  height: 0.85rem;
  border: 0.2rem solid var(--board-stop, #7d8798);
  border-radius: 50%;
  background: #fff;
}

.board-station--mine .board-station__dot {
  top: -0.525rem;
  left: -0.525rem;
  width: 1.05rem;
  height: 1.05rem;
  border-color: var(--board-mine, #2a3245);
  background: var(--board-mine, #2a3245);
}

.board-station__lab {
  position: absolute;
  top: -0.6rem;
  color: #000;
  font-size: 0.85rem;
  font-weight: 600;
  line-height: 1.2;
  white-space: nowrap;
  text-shadow:
    0 0 0.2em #fff,
    0 0 0.2em #fff,
    0 0 0.2em #fff;

  &--right {
    left: 0.8rem;
  }

  &--left {
    right: 0.8rem;
  }
}

// маршрут: серая тонкая линия, от станции до поезда — цветом поезда
.board-route {
  fill: none;
  stroke: var(--board-route, #8f99aa);
  stroke-opacity: 1;
  stroke-width: 0.2rem;
}

.board-route-passed {
  fill: none;
  stroke-width: 0.35rem;
  stroke-linecap: round;
  stroke-linejoin: round;
  // светлый оттенок: синий, у опаздывающего рейса оранжевый
  stroke: color-mix(in srgb, var(--board-blue, #1f4fd1) 45%, #fff);

  &--late {
    stroke: color-mix(in srgb, var(--board-late, #b54708) 45%, #fff);
  }
}

// значки поездов рисует Leaflet вне компонента: стили не scoped
.board-train-icon {
  overflow: visible;
  border: 0;
  background: transparent;
}

.board-train {
  // цвета те же, что у времени в списке: чёрный — не отправился, синий — посадка, оранжевый — с опозданием, зелёный — по графику
  --train: var(--board-fg, #101828);
  --train-soft: color-mix(in srgb, var(--train) 28%, transparent);

  position: relative;
  width: 0;
  height: 0;

  &--boarding {
    --train: var(--board-blue, #1f4fd1);
  }

  &--late {
    --train: var(--board-late, #b54708);
  }

  &--ok {
    --train: var(--board-green, #067647);
  }
}

// крупный белый кружок с цветным ободком и значком поезда: сразу отличим от станций
.board-train__dot {
  position: absolute;
  top: -0.9rem;
  left: -0.9rem;
  display: flex;
  align-items: center;
  justify-content: center;
  box-sizing: border-box;
  width: 1.8rem;
  height: 1.8rem;
  border: 0.2rem solid var(--train);
  border-radius: 50%;
  background: #fff;
  color: var(--train);
  font-size: 1rem;
}

// стрелка слита с ободком кружка: основание на краю, остриё наружу; поворачивается вокруг центра кружка
.board-train__arrow {
  position: absolute;
  top: -1.6rem;
  left: -1.6rem;
  width: 3.2rem;
  height: 3.2rem;
  fill: var(--train);
  transform-origin: 50% 50%;
}

// подпись — плашка с полужирным шрифтом слева от поезда: подписи станций стоят справа и не закрываются
.board-train__lab {
  position: absolute;
  top: -0.8rem;
  right: 1.2rem;
  padding: 0.1rem 0.5rem;
  border: 0.1rem solid var(--train);
  border-radius: 0.4rem;
  background: #fff;
  color: var(--train);
  font-size: 0.85rem;
  font-weight: 800;
  line-height: 1.3;
  white-space: nowrap;
}

// поезд открытого рейса отличают волна вокруг кружка и стрелка
.board-train__pulse {
  position: absolute;
  top: -0.9rem;
  left: -0.9rem;
  width: 1.8rem;
  height: 1.8rem;
  border-radius: 50%;
  background: var(--train-soft);
  animation: board-train-pulse 1.6s ease-out infinite;
}

@keyframes board-train-pulse {
  from {
    opacity: 1;
    transform: scale(0.8);
  }

  to {
    opacity: 0;
    transform: scale(3);
  }
}
</style>
