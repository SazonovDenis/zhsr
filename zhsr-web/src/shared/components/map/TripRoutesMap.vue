<template>
  <div class="trip-routes-map">
    <div ref="mapEl" class="trip-routes-map__map" />
    <!-- своя загрузка компонента: в ожидание фрейма не входит, спиннер и ошибка — поверх карты -->
    <div v-if="load.loading" class="trip-routes-map__overlay q-pa-md">
      <LoadSpinner />
    </div>
    <div v-else-if="load.error" class="trip-routes-map__overlay q-pa-md">
      <ErrorBox :error="load.error" :retry="load.retry" class="trip-routes-map__error" />
    </div>
  </div>
</template>

<script setup lang="ts">
import 'leaflet/dist/leaflet.css'

import type { LatLngBounds, LatLngExpression, LayerGroup, Map as LeafletMap } from 'leaflet'
import { circleMarker, latLngBounds, layerGroup, map as createMap, polyline, tileLayer } from 'leaflet'
import { onBeforeUnmount, onMounted, shallowRef, watch } from 'vue'

import type { StageLines } from '@/api/stages'
import { fetchStageLines } from '@/api/stages'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import LoadSpinner from '@/shared/components/LoadSpinner.vue'
import { dictManager } from '@/shared/dict/DictManager'
import { useLoad } from '@/shared/loadable'

/** Маршрут рейса на карте. */
export interface MapRoute {
  key: string
  /** все станции маршрута по порядку, с остановками и станциями следования — id справочника Station */
  stations: number[]
  /** остановки по порядку — id справочника Station */
  stops: number[]
  /** маршрут рейса отменён: линия пунктиром */
  cancelled: boolean
}

/**
 * Все маршруты рейса на одной карте OSM: линия каждого маршрута по перегонам и его остановки кружками. Подписаны
 * начальная и конечная станции каждого маршрута, название другой остановки — при наведении.
 *
 * Подсвеченный маршрут (selected) — толстой линией поверх остальных, подписаны все его остановки; остальные маршруты
 * на это время бледные. Подсветка масштаб и место карты не меняет.
 *
 * Карта вписывает маршруты, когда меняются их общие границы. Размер карты задаёт владелец. Перегоны и точки станций
 * компонент грузит сам (GET /stages/lines), каждый маршрут — один раз. Карта одного маршрута — RouteMap.
 */
const props = withDefaults(
  defineProps<{
    routes: MapRoute[]
    /** подсвеченный маршрут — MapRoute.key; null — подсветки нет */
    selected?: string | null
  }>(),
  { selected: null },
)

// вся республика — пока рисовать нечего
const DEFAULT_CENTER: LatLngExpression = [48.0, 67.0]
const DEFAULT_ZOOM = 5
// размеры, rem: Leaflet берёт их числом в пикселях (px)
const STOP_RADIUS = 0.3
const LABEL_OFFSET = 0.6
const FIT_PADDING = 1.6

const mapEl = shallowRef<HTMLElement | null>(null)
// рисунок пути — по станциям маршрута (stationsKey)
const lines = shallowRef(new Map<string, StageLines>())

let leaflet: LeafletMap | null = null
let drawing: LayerGroup | null = null
let bounds: LatLngBounds | null = null
let resizeObserver: ResizeObserver | null = null
// маршруты вписаны: до смены границ масштаб и место карты меняет только пользователь
let fitted = false

const stationsKey = (r: MapRoute) => r.stations.join(',')
const px = (rem: number) => rem * (parseFloat(getComputedStyle(document.documentElement).fontSize) || 16)

const load = useLoad(async () => {
  await dictManager.prepareDict('Station')
  // маршруты могли смениться, пока шла загрузка, — повторяется, пока не загружены все
  for (;;) {
    const missing = new Map(
      props.routes.filter((r) => !lines.value.has(stationsKey(r))).map((r) => [stationsKey(r), r.stations]),
    )
    if (missing.size === 0) return
    const loaded = await Promise.all(
      [...missing].map(async ([key, stations]) => [key, await fetchStageLines(stations)] as const),
    )
    lines.value = new Map([...lines.value, ...loaded])
  }
})

function draw() {
  const m = leaflet
  if (!m) return
  drawing?.remove()
  const group = layerGroup().addTo(m)
  drawing = group
  const all = latLngBounds([])
  const active = props.routes.some((r) => r.key === props.selected) ? props.selected : null
  // подсвеченный маршрут — последним: поверх остальных
  const ordered = [...props.routes].sort((a, b) => Number(a.key === active) - Number(b.key === active))
  for (const route of ordered) {
    const data = lines.value.get(stationsKey(route))
    if (!data) continue
    const selected = route.key === active
    const state = selected ? ' trip-routes-map--selected' : active === null ? '' : ' trip-routes-map--faded'
    const paths = data.lines
      .filter((l) => l.points.length > 1)
      .map((l) => l.points.map((p): [number, number] => [p.y, p.x]))
    polyline(paths, {
      className: `trip-routes-map__line${route.cancelled ? ' trip-routes-map__line--cancelled' : ''}${state}`,
      interactive: false,
    }).addTo(group)
    for (const path of paths) for (const p of path) all.extend(p)

    const stops = new Set(route.stops)
    const ends = new Set([route.stops[0], route.stops.at(-1)])
    for (const s of data.stations) {
      if (!stops.has(s.station)) continue
      const at: [number, number] = [s.point.y, s.point.x]
      all.extend(at)
      circleMarker(at, { className: `trip-routes-map__stop${state}`, radius: px(STOP_RADIUS) })
        .bindTooltip(dictManager.getValue('Station', s.station), {
          permanent: selected || (active === null && ends.has(s.station)),
          direction: 'right',
          offset: [px(LABEL_OFFSET), 0],
          className: 'trip-routes-map__label',
        })
        .addTo(group)
    }
  }

  const next = all.isValid() ? all : null
  if (next ? !bounds?.equals(next) : bounds !== null) fitted = false
  bounds = next
  if (!fitted) fit()
}

/**
 * Вписать маршруты в карту; маршрутов нет — вся республика. У карты нулевого размера (диалог ещё не разложен) масштаб
 * не считается: карта впишется, когда появится размер (ResizeObserver).
 */
function fit() {
  const m = leaflet
  if (!m) return
  const size = m.getSize()
  if (size.x === 0 || size.y === 0) return
  fitted = true
  if (bounds) m.fitBounds(bounds, { padding: [px(FIT_PADDING), px(FIT_PADDING)] })
  else m.setView(DEFAULT_CENTER, DEFAULT_ZOOM)
}

onMounted(() => {
  if (!mapEl.value) return
  const m = createMap(mapEl.value, { center: DEFAULT_CENTER, zoom: DEFAULT_ZOOM, doubleClickZoom: false })
  leaflet = m
  // без значка и ссылки Leaflet; ссылка на OSM обязательна
  m.attributionControl.setPrefix(false)
  tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
    maxZoom: 19,
    attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a>',
  }).addTo(m)
  draw()
  resizeObserver = new ResizeObserver(() => {
    m.invalidateSize()
    if (!fitted) fit()
  })
  resizeObserver.observe(mapEl.value)
})

onBeforeUnmount(() => {
  resizeObserver?.disconnect()
  resizeObserver = null
  leaflet?.remove()
  leaflet = null
  drawing = null
})

const drawnKey = () => props.routes.map((r) => `${r.key}:${r.cancelled}:${stationsKey(r)}`).join(';')
watch([lines, drawnKey, () => props.selected], draw)
watch(
  () => props.routes.map(stationsKey).join(';'),
  () => void load.run(),
  { immediate: true },
)
</script>

<style scoped lang="scss">
.trip-routes-map {
  position: relative;
  // слои Leaflet не выходят поверх выпадающих списков владельца
  isolation: isolate;
  min-height: 10em;
  overflow: hidden;
  border: $zs-gray-border;
  border-radius: 0.3rem;
  background: $zs-bg-header;
}

.trip-routes-map__map {
  position: absolute;
  inset: 0;
  font-family: $zs-font;
}

.trip-routes-map__overlay {
  position: absolute;
  inset: 0;
  z-index: 1000;
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgb(255 255 255 / 70%);
}

.trip-routes-map__error {
  max-width: 100%;
}

// линии и кружки — SVG-элементы Leaflet: стили важнее атрибутов, которые ставит Leaflet
.trip-routes-map :deep(.trip-routes-map__line) {
  fill: none;
  stroke: $primary;
  stroke-opacity: 0.85;
  stroke-width: 0.2rem;
}

.trip-routes-map :deep(.trip-routes-map__line--cancelled) {
  stroke-dasharray: 0.4rem 0.4rem;
}

.trip-routes-map :deep(.trip-routes-map__line.trip-routes-map--selected) {
  stroke-opacity: 1;
  stroke-width: 0.4rem;
}

.trip-routes-map :deep(.trip-routes-map__stop) {
  fill: $zs-route-dot;
  fill-opacity: 1;
  stroke: #fff;
  stroke-opacity: 1;
  stroke-width: 0.1rem;
}

.trip-routes-map :deep(.trip-routes-map__stop.trip-routes-map--selected) {
  fill: $primary;
}

.trip-routes-map :deep(.trip-routes-map--faded) {
  opacity: 0.35;
}

// подписи — подсказки Leaflet без рамки и стрелки; белая обводка — чтобы текст читался поверх карты
.trip-routes-map :deep(.trip-routes-map__label) {
  margin: 0;
  padding: 0;
  border: none;
  background: transparent;
  box-shadow: none;
  color: $zs-route-stop-name;
  font-size: $zs-route-name-size;
  font-weight: $zs-route-stop-weight;
  white-space: nowrap;
  text-shadow:
    0 0 0.2em #fff,
    0 0 0.2em #fff,
    0 0 0.2em #fff;

  &::before {
    display: none;
  }
}
</style>
