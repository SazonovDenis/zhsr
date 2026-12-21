<template>
  <!-- схема уже места — растягивается на всю ширину, шире — прокручивается по горизонтали -->
  <div ref="box" class="trip-schema">
    <div class="trip-schema__area" :style="{ width: `${shown.width}rem`, height: `${shown.lanes * LANE + 0.4}rem` }">
      <!-- сочленения маршрутов пунктиром: по полосе и между полосами -->
      <div
        v-for="(d, i) in shown.dashes"
        :key="`d-${i}`"
        :class="d.lane1 === d.lane2 ? 'trip-schema__dash-h' : 'trip-schema__dash-v'"
        :style="
          d.lane1 === d.lane2
            ? { left: `${d.x1}rem`, width: `${d.x2 - d.x1}rem`, top: `${laneY(d.lane1)}rem` }
            : {
                left: `${d.x1}rem`,
                top: `${Math.min(laneY(d.lane1), laneY(d.lane2))}rem`,
                height: `${Math.abs(laneY(d.lane2) - laneY(d.lane1))}rem`,
              }
        "
      />
      <!-- маршрут — черта с кружками на концах -->
      <div
        v-for="l in shown.lines"
        :key="l.route.key"
        class="trip-schema__bar"
        :class="{ 'trip-schema__bar--cancelled': l.route.cancelled }"
        :style="{ left: `${l.from}rem`, width: `${l.to - l.from}rem`, top: `${laneY(l.lane) - 0.1}rem` }"
        :title="lineTitle(l)"
      />
      <!-- развилка и слияние — кружок на маршруте; станция — в подсказке -->
      <div
        v-for="pt in shown.points"
        :key="pt.key"
        class="trip-schema__point"
        :style="{ left: `${pt.x}rem`, top: `${laneY(pt.lane)}rem` }"
        :title="station(pt.station)"
      />
      <!-- подписи по центру: над кружком — время, над маршрутом — номер, под кружком — станция -->
      <span
        v-for="lb in shown.labels"
        :key="lb.key"
        class="trip-schema__label"
        :class="{
          'trip-schema__label--top': lb.row === 'top',
          'trip-schema__label--number': lb.bold,
        }"
        :style="{ left: `${lb.x}rem`, top: `${laneY(lb.lane) + (lb.row === 'top' ? -0.5 : 0.5)}rem` }"
        >{{ lb.text }}</span
      >
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'

import { t } from '@/boot/i18n'
import { dictManager } from '@/shared/dict/DictManager'
import { formatDay } from '@/shared/format'
import type { SchemaLine, SchemaRoute } from './tripSchema'
import { layoutSchema } from './tripSchema'

/**
 * Схема рейса (Ф-РЕЙ-01): горизонтальный граф маршрутов рейса по порядку событий ({@link layoutSchema}) — у каждого
 * номер маршрута, начальная и конечная станции и время по расписанию над ними; ответвление от промежуточной остановки
 * — с новой полосы, слияние — пунктиром к маршруту, в который ветка вливается; у развилки и слияния — кружок и время.
 * Длины — по подписям, подписи не сокращаются; схема уже места растягивается на всю ширину (подписи — нет), шире —
 * прокручивается. Справочник Station загружает владелец.
 */
const props = defineProps<{ routes: SchemaRoute[] }>()

/** Высота полосы, rem. */
const LANE = 3.2
/** Размер шрифта подписей, rem: как в стиле .trip-schema. */
const FONT = 0.7

// день первого времени схемы: у времени в другой день — ещё и дата
const firstDay = computed(() => {
  const all = props.routes.flatMap((r) => r.times ?? [])
  return all.length === 0 ? '' : new Date(Math.min(...all)).toDateString()
})
const pad = (n: number) => String(n).padStart(2, '0')
/** Время по расписанию: «21:00»; в другой день, чем начало рейса, — «29 окт 21:00». */
const time = (ms: number | null) => {
  if (ms === null) return ''
  const d = new Date(ms)
  const hm = `${pad(d.getHours())}:${pad(d.getMinutes())}`
  return d.toDateString() === firstDay.value ? hm : `${formatDay(d)}\u00a0${hm}`
}

const station = (id: number | null) => (id === null ? '' : dictManager.getValue('Station', id))

// ширина подписи в rem — по шрифту страницы
let canvas: CanvasRenderingContext2D | null = null
function textWidth(text: string, bold: boolean): number {
  const root = parseFloat(getComputedStyle(document.documentElement).fontSize) || 16
  canvas ??= document.createElement('canvas').getContext('2d')
  if (!canvas) return text.length * FONT * 0.6
  canvas.font = `${bold ? 600 : 400} ${FONT * root}px ${getComputedStyle(document.body).fontFamily}`
  return canvas.measureText(text).width / root
}

const layout = computed(() => layoutSchema(props.routes, { station, time, width: textWidth }))

// ширина места, rem: по ней схема растягивается
const box = ref<HTMLElement | null>(null)
const room = ref(0)
let observer: ResizeObserver | null = null
onMounted(() => {
  const el = box.value
  if (!el) return
  const measure = () => {
    room.value = el.clientWidth / (parseFloat(getComputedStyle(document.documentElement).fontSize) || 16)
  }
  observer = new ResizeObserver(measure)
  observer.observe(el)
  measure()
})
onBeforeUnmount(() => observer?.disconnect())

/** Схема на всю ширину места: места маршрутов, пунктиров и подписей — пропорционально шире; подписи — те же. */
const shown = computed(() => {
  const l = layout.value
  if (l.width <= 0 || room.value <= l.width) return l
  const k = room.value / l.width
  return {
    ...l,
    width: room.value,
    lines: l.lines.map((x) => ({ ...x, from: x.from * k, to: x.to * k })),
    dashes: l.dashes.map((d) => ({ ...d, x1: d.x1 * k, x2: d.x2 * k })),
    points: l.points.map((p) => ({ ...p, x: p.x * k })),
    labels: l.labels.map((b) => ({ ...b, x: b.x * k })),
  }
})

/** Середина черты полосы, rem от верха. */
const laneY = (lane: number) => lane * LANE + 1.6

const lineTitle = (l: SchemaLine) =>
  [
    t('Маршрут {number}', { number: l.route.routeNumber }),
    `${station(l.route.stops[0] ?? null)} — ${station(l.route.stops.at(-1) ?? null)}`,
    ...(l.route.cancelled ? [t('отменён')] : []),
  ].join('\n')
</script>

<style scoped lang="scss">
.trip-schema {
  overflow-x: auto;
  font-size: 0.7rem;
}

.trip-schema__area {
  position: relative;
}

.trip-schema__dash-h {
  position: absolute;
  border-top: 0.1rem dashed $zs-text-muted;
}

.trip-schema__dash-v {
  position: absolute;
  border-left: 0.1rem dashed $zs-text-muted;
}

// кружок: концы маршрута, развилка, слияние
@mixin dot {
  position: absolute;
  width: 0.6rem;
  height: 0.6rem;
  border: 0.1rem solid $zs-route-dot;
  border-radius: 50%;
  background: $zs-bg-panel;
}

.trip-schema__point {
  @include dot;
  transform: translate(-50%, -50%);
}

.trip-schema__bar {
  position: absolute;
  height: 0.2rem;
  border-radius: 0.1rem;
  background: $zs-route-line;

  &::before,
  &::after {
    @include dot;
    top: -0.2rem;
    content: '';
  }

  &::before {
    left: -0.3rem;
  }

  &::after {
    right: -0.3rem;
  }

  &--cancelled {
    background: repeating-linear-gradient(90deg, $zs-route-line 0 0.4rem, transparent 0.4rem 0.7rem);
  }
}

// подпись — по центру точки left; над чертой — низом к ней, под чертой — верхом
.trip-schema__label {
  position: absolute;
  color: $zs-text-muted;
  line-height: 1;
  white-space: nowrap;
  transform: translateX(-50%);

  &--top {
    transform: translate(-50%, -100%);
  }

  &--number {
    color: inherit;
    font-weight: 600;
  }
}
</style>
