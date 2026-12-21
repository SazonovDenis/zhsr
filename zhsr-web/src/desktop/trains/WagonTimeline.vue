<template>
  <div class="wt">
    <div v-if="layout.count === 0" class="wt__empty zs-hint q-pa-md">{{ t('Нет данных о расположении вагонов') }}</div>
    <div
      v-else
      class="wt__grid"
      :class="{ 'wt__grid--single': timeline.wagons.length === 1 }"
      :style="{
        // ширина колонок точная, без растяжения на свободное место: участок не шире, чем нужно его тексту
        // колонки растут вместе с окном пропорционально, но не больше чем в MAX_STRETCH раз; положение отметок - в долях
        gridTemplateColumns: `${leftWidth} ${layout.widths.map((w) => `minmax(${w}rem, ${w}fr)`).join(' ')}`,
        minWidth: `calc(${leftWidth} + ${layout.total}rem)`,
        maxWidth: `calc(${leftWidth} + ${layout.total * MAX_STRETCH}rem)`,
      }"
      @mousemove="onMove"
      @mouseleave="lineAt = null"
    >
      <!-- маршрут рейса окна — первой строкой, над всеми вагонами, контуром без заливки, цветом статуса: весь или только части, в которых нет
           ни одного вагона, с вырезами на месте участков вагонов; времена — у отправления и у прибытия рейса -->
      <template v-if="layout.route">
        <div
          v-if="!hideWagon"
          class="wt__head wt__head--first q-pr-sm"
          :style="{ gridRow: `${layout.route.row}`, width: labelWidth }"
        >
          {{ t('Маршрут рейса') }}
        </div>
        <div
          v-for="p in layout.route.segments"
          :key="p.seg.dbeg"
          class="wt__seg"
          :class="{ 'wt__seg--edge': p.from === 0 }"
          :style="{
            gridColumn: `${p.from + 2} / ${p.to >= layout.count ? -1 : p.to + 2}`,
            gridRow: layout.route.row,
            ...factColors(p.seg),
          }"
        >
          <!-- начало и конец маршрута рейса окна: по факту, если отмечен, иначе по плану -->
          <div class="wt__time" :class="{ 'wt__time--fact-trip': p.seg.fact }">
            <span v-if="p.seg.departureStation !== null" class="wt__at">{{ formatDateTime(p.seg.dbeg) }}</span>
            <span v-if="p.seg.dend && p.seg.arrivalStation !== null" class="wt__at wt__at--end">{{
              formatDateTime(p.seg.dend)
            }}</span>
          </div>
          <div
            class="wt__bar wt__bar--trip wt__bar--outline"
            :class="[
              p.seg.fact ? 'wt__bar--fact' : 'wt__bar--plan',
              {
                'wt__bar--open-left': p.seg.departureStation === null,
                'wt__bar--open-right': p.seg.arrivalStation === null,
              },
            ]"
            @click="p.seg.tripRoute && openTrip(p.seg.tripRoute)"
          >
            <HintTooltip><TimelineHint :hint="hintOf(timeline.route ?? p.seg, true)" /></HintTooltip>
            <b class="wt__from">{{ dictManager.getValue('Station', p.seg.departureStation) }}</b>
            <span class="wt__trip">{{ t('Маршрут {trip}', { trip: p.seg.tripRoute?.routeNumber ?? '' }) }}</span>
            <b class="wt__to">{{ dictManager.getValue('Station', p.seg.arrivalStation) }}</b>
          </div>
        </div>
      </template>

      <template v-for="(w, wi) in layout.wagons" :key="w.wagon.wagon.id">
        <!-- вагон: номер, тип и модель; прикреплён к левому краю при прокрутке -->
        <div
          v-if="!hideWagon"
          class="wt__head q-pr-sm"
          :class="{ 'wt__head--first': wi === 0 && !layout.route }"
          :style="{ gridRow: `${w.row} / span ${w.lanes.length}`, width: labelWidth }"
          @click="emit('select', w.wagon.wagon.id, null)"
        >
          <div class="row items-center no-wrap">
            <!-- отметка вагона: тот же выбор, что в списке вагонов экрана -->
            <q-icon
              v-if="pick?.locked?.(w.wagon.wagon.id)"
              name="lock"
              size="1.2rem"
              class="wt__lock q-mr-xs"
              :title="pick.locked(w.wagon.wagon.id)"
            />
            <q-checkbox
              v-else-if="pick"
              class="q-mr-xs"
              dense
              :model-value="pick.checked(w.wagon.wagon.id)"
              :disable="!!pick.block(w.wagon.wagon.id)"
              :color="pick.block(w.wagon.wagon.id) ? 'grey-6' : undefined"
              :title="pick.block(w.wagon.wagon.id) || undefined"
              @click.stop
              @update:model-value="pick.toggle(w.wagon.wagon.id)"
            />
            <div class="zs-mono text-weight-bold">{{ w.wagon.wagon.number }}</div>
          </div>
          <div>{{ dictManager.getValue('WagonType', w.wagon.wagon.wagonType) }}</div>
          <div class="zs-sub">{{ dictManager.getValue('WagonModel', w.wagon.modelType) }}</div>
          <!-- свой контрол вагона под всеми его данными (слот экрана) -->
          <slot name="wagon" :wagon="w.wagon.wagon.id" />
        </div>

        <template v-for="(lane, li) in w.lanes" :key="lane.row">
          <div
            v-for="(p, pi) in lane.segments"
            :key="p.seg.dbeg"
            class="wt__seg"
            :class="{
              'wt__seg--first': li === 0 && (wi > 0 || !!layout.route),
              'wt__seg--branch': li > 0,
              'wt__seg--edge': p.from === 0,
              'wt__seg--flat': !hasTrip(lane),
            }"
            :style="{
              gridColumn: `${p.from + 2} / ${p.to >= layout.count ? -1 : p.to + 2}`,
              gridRow: lane.row,
              ...factColors(p.seg),
            }"
            @click="emit('select', w.wagon.wagon.id, p.seg)"
          >
            <!-- событие открывает участок чертой; время события — цветом по состоянию, у просроченного плана красное -->
            <div
              class="wt__time"
              :class="{
                'wt__time--event': !!p.seg.event,
                'wt__time--event-fact': !!p.seg.event && eventsOf(p.seg).every((e) => e.fact),
                'wt__time--candidate': eventsOf(p.seg).some((e) => e.candidate || e.marked),
                'wt__time--fact-trip': !p.seg.event && p.seg.fact && p.seg.locationType === LocationType.TRIP,
                'wt__time--fact-place': !p.seg.event && p.seg.fact && p.seg.locationType !== LocationType.TRIP,
              }"
            >
              <span class="wt__at"
                ><q-icon v-if="late(p.seg)" name="schedule" color="red-10" class="wt__late" />{{
                  formatDateTime(p.seg.event?.dt ?? p.seg.dbeg)
                }}<HintTooltip v-if="p.seg.event"><TimelineHint :hint="eventHint(eventsOf(p.seg))" /></HintTooltip
              ></span>
            </div>

            <div class="wt__track">
              <!-- событие открывает участок чертой по границе колонок, чуть выше и ниже блока; события одного времени —
                   черты подряд вокруг границы, по порядку выполнения; блоки пребывания отступают от черт -->
              <span
                v-for="(e, i) in eventsOf(p.seg)"
                :key="i"
                class="wt__event"
                :class="{ 'wt__event--fact': e.fact, 'wt__event--candidate': e.candidate, 'wt__event--op': isOp(e) }"
                :style="{ left: `${eventLeft(p, i)}rem`, width: `${EVENT_WIDTH}rem` }"
                ><HintTooltip><TimelineHint :hint="eventHint([e])" /></HintTooltip
              ></span>
              <div
                class="wt__bar"
                :style="barMargins(p, lane.segments[pi + 1])"
                :class="[
                  p.seg.fact ? 'wt__bar--fact' : 'wt__bar--plan',
                  p.seg.locationType === LocationType.TRIP ? 'wt__bar--trip' : 'wt__bar--place',
                  { 'wt__bar--tail': !p.seg.dend },
                  { 'wt__bar--train': p.seg.inTrain && p.seg.locationType !== LocationType.TRIP },
                  { 'wt__bar--joined': isJoined(lane, p.seg) },
                  { 'wt__bar--current': !isJoined(lane, p.seg) && isCurrent(p.seg) },
                  frameClass(p.seg),
                ]"
                @click="p.seg.tripRoute && p.seg.locationType === LocationType.TRIP && openTrip(p.seg.tripRoute)"
              >
                <!-- подсказка: расклад участка — план и факт, начало и конец, где -->
                <HintTooltip><TimelineHint :hint="hintOf(p.seg, false)" /></HintTooltip>
                <template v-if="p.seg.locationType === LocationType.TRIP">
                  <b class="wt__from">{{ dictManager.getValue('Station', p.seg.departureStation) }}</b>
                  <span class="wt__trip">{{ t('Маршрут {trip}', { trip: p.seg.tripRoute?.routeNumber ?? '' }) }}</span>
                  <b class="wt__to">{{ dictManager.getValue('Station', p.seg.arrivalStation) }}</b>
                </template>
                <span v-else-if="p.seg.place === null" class="zs-hint">{{ unsetText(p.seg) }}</span>
                <span v-else
                  >{{ placeKind(p.seg.locationType) }} <b>{{ placeName(p.seg.locationType, p.seg.place) }}</b></span
                >
              </div>
            </div>

            <div
              v-if="lane.captions"
              class="wt__caption"
              :class="{
                'wt__caption--fact': !!p.seg.event && eventsOf(p.seg).every((e) => e.fact),
                'wt__caption--candidate': eventsOf(p.seg).some((e) => e.candidate || e.marked),
              }"
            >
              <span v-if="p.seg.event" class="wt__at"
                >{{ captionText(p.seg) }}<HintTooltip><TimelineHint :hint="eventHint(eventsOf(p.seg))" /></HintTooltip
              ></span>
            </div>
          </div>
          <!-- весь рейс, когда вагон в нём не с отправления или не до прибытия: прямоугольник с подписями поверх участка,
               залит только участок вагона; мышь не перехватывает -->
          <div
            v-for="g in lane.ghosts"
            :key="'g' + g.from"
            class="wt__seg wt__ghost"
            :class="{
              'wt__seg--first': li === 0 && (wi > 0 || !!layout.route),
              'wt__seg--branch': li > 0,
              'wt__seg--edge': g.from === 0,
            }"
            :style="{
              gridColumn: `${g.from + 2} / ${g.to >= layout.count ? -1 : g.to + 2}`,
              gridRow: lane.row,
              ...factColors(g.seg),
            }"
          >
            <div class="wt__time">
              <span v-if="g.at" class="wt__at">{{ formatDateTime(g.at) }}</span>
            </div>
            <div class="wt__track">
              <div
                class="wt__bar wt__bar--trip wt__bar--ghost"
                :class="[g.seg.fact ? 'wt__bar--fact' : 'wt__bar--plan', { 'wt__bar--current': isCurrent(g.seg) }]"
              >
                <b class="wt__from">{{ dictManager.getValue('Station', g.seg.departureStation) }}</b>
                <span class="wt__trip">{{ t('Маршрут {trip}', { trip: g.seg.tripRoute?.routeNumber ?? '' }) }}</span>
                <b class="wt__to">{{ dictManager.getValue('Station', g.seg.arrivalStation) }}</b>
              </div>
            </div>
          </div>
        </template>
      </template>

      <!-- общие лёгкие вертикальные линии границ колонок и настоящий момент; мышь не перехватывают -->
      <div ref="over" class="wt__over" :style="{ left: leftWidth }">
        <!-- линия времени — только та, мимо которой идёт курсор; проходит по середине черты события -->
        <span
          v-for="(x, i) in layout.starts"
          :key="i"
          class="wt__line"
          :class="{ 'wt__line--on': lineAt === i }"
          :style="{ left: pct(x) }"
        />
        <!-- прибытие маршрута рейса на станцию операции: как «Текущее время», фиолетовым -->
        <template v-if="layout.arrival !== null && arrivalAt && !opIsArrival">
          <span class="wt__now wt__now--arrival" :style="{ left: pct(layout.arrival), '--wt-now-bottom': nowBottom }" />
          <span
            class="wt__now-label wt__now-label--arrival"
            :style="{ left: labelPlace.arrival?.left, alignItems: labelPlace.arrival?.align }"
          >
            <span>{{ t('Время рейса на станции') }}</span>
            <b>{{ formatDateTime(arrivalAt) }}</b>
          </span>
        </template>
        <template v-if="layout.now !== null && !opIsNow">
          <span class="wt__now" :style="{ left: pct(layout.now), '--wt-now-bottom': nowBottom }" />
          <span class="wt__now-label" :style="{ left: labelPlace.now?.left, alignItems: labelPlace.now?.align }">
            <span>{{ t('Текущее время') }}</span>
            <b>{{ formatDateTime(timeline.now) }}</b>
          </span>
        </template>
        <!-- операция окна: подпись на уровне «Текущего времени» и пунктир от неё вниз к черте операции. Последней:
             её пунктир рисуется поверх сплошной линии того же времени -->
        <template v-if="opMark">
          <span
            class="wt__op-line"
            :style="
              opMark.stripe
                ? { left: `calc(${pct(opMark.x)} + ${opMark.center}rem)`, height: opLineHeight }
                : { left: pct(opMark.x), bottom: nowBottom }
            "
          />
          <span
            class="wt__now-label wt__now-label--op"
            :style="{ left: labelPlace.op?.left, alignItems: labelPlace.op?.align }"
          >
            <!-- текущее время тогда же: одна выноска, названия своими цветами -->
            <span
              >{{ t('Время операции')
              }}<template v-if="opNowTitle"
                >, <span class="wt__title--now">{{ opNowTitle }}</span></template
              ></span
            >
            <b>{{ formatDateTime(opMark.at) }}</b>
          </span>
        </template>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { date } from 'quasar'
import { computed, nextTick, onBeforeUnmount, onMounted, ref, useTemplateRef, watch } from 'vue'
import { useRouter } from 'vue-router'

import type { TimelineEvent, TimelineSegment, WagonTimeline } from '@/api/timeline'
import { TimelineCause } from '@/api/timeline'
import { tripRouteRefDatedText } from '@/shared/trips/tripRefText'
import HintTooltip from '@/shared/components/HintTooltip.vue'
import type { Phrase } from '@/shared/trains/phrase'
import TimelineHint from './TimelineHint.vue'
import type { SegmentHint } from './TimelineHint.vue'
import type { TripRouteRef } from '@/api/wagons'
import { DICT_COLORS } from '@/shared/dict/dictColors'
import { t } from '@/boot/i18n'
import { spanText } from '@/shared/since'
import { LocationType, WagonStatus } from '@/shared/constants/systemDicts'
import { dictManager } from '@/shared/dict/DictManager'
import { formatDateTime } from '@/shared/format'
import type { Measure } from './timelineLayout'
import type { CalloutKind, PlacedLane, PlacedSegment, TimelinePick } from './timelineLayout'
import {
  barInsets,
  CALLOUT_GAP,
  calloutShifts,
  EVENT_INSET,
  EVENT_WIDTH,
  eventLeft,
  eventsCenter,
  layoutTimeline,
  sameMinute,
  timelineTimes,
  tripWalls,
} from './timelineLayout'

/**
 * Таймлайн событий (прицепка, отцепка, передача) и расположений вагонов (в рейсе, на станции, в депо, в парке отстоя):
 * один вагон или несколько на общей шкале. Это диаграмма Ганта без масштаба: колонки одной ширины, по одной на каждый
 * момент, порядок событий соблюдается. Вагон — одна или несколько полос: первая от факта, следующие — планы, которые
 * нельзя продолжить от предыдущего события. Зелёное — выполнено, серое — план; тёмно-серое — в рейсе, светлое — вне
 * рейса; красное время — просроченный план. Полупрозрачная фиолетовая полоса — настоящий момент; тонкая серая линия времени через весь компонент видна только у границы, мимо которой идёт курсор. Справочники Station,
 * Depot, Yard, WagonType и WagonModel готовит вызывающий.
 *
 * @prop timeline данные GET /wagon-timeline
 * @prop reserve  операция, которую готовит окно, но которой в данных ещё нет: тексты её блока и подписи; таймлайн
 *               оставляет для них место справа и внизу, чтобы при её появлении остальное не сдвинулось
 * @prop hideWagon без колонки вагона (номер, тип, модель): расписание одного вагона, чьи данные уже видны рядом
 * @prop currentTripRoute маршрут рейса окна: его участки «в рейсе» обведены тонкой рамкой цвета рейса; null — нет
 * Клик по участку в рейсе — список рейсов с этим рейсом выбранным; курсор-указатель — только над участком в рейсе.
 *
 * @event select  клик по вагону (участок null) или по участку: id вагона и участок
 */
const props = defineProps<{
  timeline: WagonTimeline
  reserve?: { segment: string; caption: string; at?: string } | undefined
  pick?: TimelinePick | undefined
  hideWagon?: boolean
  currentTripRoute?: number | null | undefined
  /** время операции окна, ISO: выноска «Время операции» есть всегда, даже без операции на ленте */
  operationAt?: string | null | undefined
  /** прибытие маршрута рейса на станцию операции, ISO: выноска «Время рейса на станции»; null — выноски нет */
  arrivalAt?: string | null | undefined
}>()
const emit = defineEmits<{ select: [wagon: number, segment: TimelineSegment | null] }>()

const router = useRouter()

/** Список рейсов за день планового отправления маршрута рейса, все состояния, рейс выбран (TripsPage). */
function openTrip(tripRoute: TripRouteRef) {
  void router.push({
    name: 'trips',
    query: {
      trip: String(tripRoute.trip),
      day: date.formatDate(tripRoute.plannedDt, 'YYYY-MM-DD'),
    },
  })
}

const LABEL_WIDTH = '9rem'
/** Ширина колонки вагона; без колонки — 0. */
const labelWidth = computed(() => (props.hideWagon ? '0rem' : LABEL_WIDTH))
/** Всё, что левее ленты: колонка вагона и поле под подпись выноски, которая стоит на самом начале ленты. */
const leftWidth = computed(() => `calc(${labelWidth.value} + ${startPad.value}rem)`)
// во сколько раз колонки могут вырасти, если окно шире таймлайна
const MAX_STRETCH = 1.5
// верх пунктира операции окна от верха таблицы без --wt-top, rem: сразу под подписью «Время операции»
const LINE_TOP = 1
// на сколько верх времени операции выше верха её черты, rem: пунктир идёт до верха времени, не до черты
const DATE_ABOVE_STRIPE = 0.8

/** Отступы блока пребывания от черт событий: своих слева и следующего участка справа. */
function barMargins(p: PlacedSegment, next: PlacedSegment | undefined): Record<string, string> {
  const { left, right } = barInsets(p, next)
  return { marginLeft: `${left}rem`, marginRight: `${right}rem` }
}

/** Положение от начала колонок, rem, в процентах ширины колонок. */
const pct = (x: number) => `${(x / layout.value.total) * 100}%`

// ширина текста в rem - по настоящим размерам букв (canvas с шрифтом страницы), а не по числу знаков
let canvas: CanvasRenderingContext2D | null = null
function textRem(text: string, size: number, bold = false): number {
  canvas ??= document.createElement('canvas').getContext('2d')
  if (!canvas || !text) return 0
  const rem = parseFloat(getComputedStyle(document.documentElement).fontSize)
  canvas.font = `${bold ? 'bold ' : ''}${size * rem}px ${getComputedStyle(document.body).fontFamily}`
  return canvas.measureText(text).width / rem
}

// поля блока по бокам и запас на округление
const BAR_PAD = 0.8
const CAPTION_PAD = 0.3
// наименьшая ширина ячейки с расположением (станция, депо, парк), rem
const PLACE_MIN = 7

const measure: Measure = {
  // в рейсе станции и номер стоят друг под другом: нужна ширина самой длинной строки
  segment: (s) =>
    s.locationType === LocationType.TRIP
      ? Math.max(
          textRem(dictManager.getValue('Station', s.departureStation), 0.8, true),
          textRem(dictManager.getValue('Station', s.arrivalStation), 0.8, true),
          textRem(t('Маршрут {trip}', { trip: s.tripRoute?.routeNumber ?? '' }), 0.9),
        ) + BAR_PAD
      : Math.max(
          PLACE_MIN,
          s.place === null
            ? textRem(unsetText(s), 0.8) + BAR_PAD
            : // вид и название переносятся сами, когда не помещаются в строку: ширина по более длинной из двух строк
              Math.max(
                textRem(placeKind(s.locationType), 0.9),
                textRem(placeName(s.locationType, s.place), 0.9, true),
              ) + BAR_PAD,
        ),
  time: (iso) => textRem(formatDateTime(iso), 0.7),
  caption: (seg) => textRem(captionText(seg), 0.85) + CAPTION_PAD,
  callout: (kind) => 2 * calloutHalf(kind),
}

const over = useTemplateRef<HTMLElement>('over')
// граница колонок (момент времени), мимо которой идёт курсор; null — курсор далеко от линий
const lineAt = ref<number | null>(null)
// на каком расстоянии от линии курсор считается идущим мимо, в rem
const NEAR = 1.5

function onMove(e: MouseEvent) {
  const box = over.value?.getBoundingClientRect()
  const { starts, total } = layout.value
  if (!box || box.width <= 0 || starts.length === 0) return
  const rem = parseFloat(getComputedStyle(document.documentElement).fontSize)
  // ближайшая линия к курсору
  let best = -1
  let dist = Infinity
  starts.forEach((x, i) => {
    const d = Math.abs(e.clientX - (box.left + (x / total) * box.width))
    if (d < dist) {
      dist = d
      best = i
    }
  })
  lineAt.value = dist <= NEAR * rem ? best : null
}

/** Время операции окна, ISO: заданное окном, иначе — новой операции на ленте; null — операции нет. */
const opAt = computed<string | null>(() => {
  if (props.operationAt) return props.operationAt
  for (const w of props.timeline.wagons)
    for (const lane of w.lanes)
      for (const seg of lane.segments) {
        const e = eventsOf(seg).find((x) => x.candidate)
        if (e) return e.dt
      }
  return null
})

/** Время операции совпадает с текущим до минуты: выноска одна — операции, с двумя названиями. */
const opIsNow = computed(() => sameMinute(opAt.value, props.timeline.now))
/** Время операции совпадает со временем рейса на станции: выноски «Время рейса на станции» нет, только операция. */
const opIsArrival = computed(() => sameMinute(opAt.value, props.arrivalAt ?? null))
/** Второе название в подписи операции — «текущее время», когда оно с ней совпало; иначе пусто. */
const opNowTitle = computed(() => (opIsNow.value ? lowerFirst(t('Текущее время')) : ''))

const layoutBase = computed(() => layoutTimeline(props.timeline, measure, opAt.value, props.arrivalAt ?? null))

// операции окна в данных нет, а окно её готовит: место под неё резервируется (в данных ничего не меняется)
const hasCandidate = computed(() =>
  props.timeline.wagons.some((w) => w.lanes.some((l) => l.segments.some((p) => eventsOf(p).some((e) => e.candidate)))),
)
const reserved = computed(() => (props.reserve && !hasCandidate.value ? props.reserve : null))

/**
 * Место под будущую операцию: справа - блок расположения в конце ленты и его подпись; внизу - строка описаний у первой
 * полосы каждого вагона, если описаний у неё нет (операция продолжит первую полосу). Новая полоса под операцию не
 * резервируется.
 */
const layout = computed(() => {
  const base = layoutBase.value
  const r = reserved.value
  if (!r || base.count === 0) return base
  // справа место нужно, только если операция позже всех моментов ленты: иначе она делит уже занятый участок
  const times = timelineTimes(props.timeline, props.operationAt ?? null, props.arrivalAt ?? null)
  const appended = r.at === undefined || Date.parse(r.at) >= times[times.length - 1]!
  // блок будущей операции: ширина, как у участка, по более длинной из двух строк
  const [kindText = '', ...nameWords] = r.segment.split(' ')
  // и место под её черту: отступ блока до черты и после неё
  const extra = appended
    ? Math.max(textRem(kindText, 0.9), textRem(nameWords.join(' '), 0.9, true)) + BAR_PAD + 2 * EVENT_INSET
    : 0
  const widths = [...base.widths]
  widths[widths.length - 1]! += extra
  const wagons = base.wagons.map((w) => ({
    ...w,
    lanes: w.lanes.map((lane, i) => (i === 0 && !lane.captions ? { ...lane, captions: true } : lane)),
  }))
  return { ...base, widths, total: base.total + extra, wagons }
})

/** Низ полосы «сейчас»: ниже ленты самой нижней полосы на 0,2rem, как у черт событий; под лентой строка описаний (1,5rem) и запас снизу (0,4rem). */
const nowBottom = computed(() => {
  const last = layout.value.wagons.at(-1)?.lanes.at(-1)
  return last?.captions ? '1.7rem' : '0.2rem'
})

/** Операция окна: положение её черты от начала колонок, rem; null - операции нет. */
/**
 * Основная операция окна (прицепка или отцепка): новая операция во время операции окна. Предварительные шаги — тоже новые
 * операции, но раньше: выноска «Время операции» к ним не относится. Время операции не передано — любая новая операция.
 */
function isOp(e: TimelineEvent): boolean {
  if (!e.candidate) return false
  return !props.operationAt || Date.parse(e.dt) === Date.parse(props.operationAt)
}

const opMark = computed(() => {
  for (const w of layout.value.wagons)
    for (const lane of w.lanes)
      for (const p of lane.segments) {
        const e = eventsOf(p.seg).find(isOp)
        // выноска — по середине черт: несколько черт одного времени стоят вокруг неё
        if (e) return { x: layout.value.starts[p.from]!, center: eventsCenter(p), at: e.dt, stripe: true }
      }
  // операции на ленте нет (вагон не отмечен) - выноска по времени операции, пунктир до низа ленты
  const { op } = layout.value
  return op === null || !props.operationAt ? null : { x: op, center: 0, at: props.operationAt, stripe: false }
})

// верх черты операции окна от верха таблицы, px: пунктир тянется к ней от подписи
const opTop = ref<number | null>(null)
// во сколько раз лента сейчас растянута против расчётной ширины: места подписей выносок считаются по настоящей
const stretch = ref(1)
const opLineHeight = computed(() =>
  opTop.value === null
    ? '0'
    : `max(0px, calc(${opTop.value}px - var(--wt-top) + var(--wt-lift) - (${LINE_TOP}rem) - ${DATE_ABOVE_STRIPE}rem))`,
)

function measureOp() {
  const box = over.value
  const stripe = box?.parentElement?.querySelector('.wt__event--op')
  const width = box?.getBoundingClientRect().width ?? 0
  const rem = parseFloat(getComputedStyle(document.documentElement).fontSize)
  stretch.value = width > 0 ? width / rem / layout.value.total : 1
  opTop.value = box && stripe ? stripe.getBoundingClientRect().top - box.getBoundingClientRect().top : null
}

let observer: ResizeObserver | null = null
onMounted(() => {
  if (over.value?.parentElement) {
    observer = new ResizeObserver(measureOp)
    observer.observe(over.value.parentElement)
  }
})
onBeforeUnmount(() => observer?.disconnect())
watch(layout, () => void nextTick(measureOp), { flush: 'post' })

function lowerFirst(text: string): string {
  return text.charAt(0).toLocaleLowerCase() + text.slice(1)
}

/** Полуширина подписи выноски: название и время под ним, rem. */
function calloutHalf(kind: CalloutKind): number {
  const [title, iso] = {
    arrival: [t('Время рейса на станции'), props.arrivalAt],
    op: [[t('Время операции'), opNowTitle.value].filter(Boolean).join(', '), opAt.value],
    now: [t('Текущее время'), props.timeline.now],
  }[kind]
  return Math.max(textRem(title!, 0.85), iso ? textRem(formatDateTime(iso), 0.85) : 0) / 2
}

/** Выноски слева направо: линия и полуширина подписи, rem; совпавшие с операцией — в её подписи. */
const calloutLabels = computed(() => {
  const { now, arrival } = layout.value
  const lines: [CalloutKind, number | null][] = [
    ['arrival', opIsArrival.value ? null : arrival],
    ['op', opMark.value?.x ?? null],
    ['now', opIsNow.value ? null : now],
  ]
  return lines.flatMap(([key, x]) => (x === null ? [] : [{ key, x, half: calloutHalf(key) }])).sort((a, b) => a.x - b.x)
})

/**
 * Поле слева от ленты, rem: выноска стоит на самом начале ленты — вся лента сдвигается вправо на часть подписи левее
 * линии, а линия остаётся точно на своём времени. Нет такой выноски — 0.
 */
const startPad = computed(() => {
  const items = calloutLabels.value.filter((l) => l.x === 0)
  if (items.length <= 1) return items[0]?.half ?? 0
  // несколько на одной линии: справа от неё только последняя
  return items.slice(0, -1).reduce((sum, l) => sum + 2 * l.half + CALLOUT_GAP, 0) - CALLOUT_GAP / 2
})

/**
 * Подписи выносок: left — положение середины (CSS), align — к какому краю прижат текст. Подпись стоит над своей линией, а
 * рядом с другой подписью или краем — со сдвигом. Линии совпали — подписи по обе стороны линии и прижаты к ней (текущее
 * время, совпавшее с операцией, — одной подписью с ней, opNowTitle); от них отодвигается соседняя подпись, место для них есть в раскладке.
 */
const labelPlace = computed(() => {
  const labels = calloutLabels.value.map((l) => ({ ...l, x: l.x * stretch.value }))
  // подписи одной линии — одним блоком: последняя справа от линии, остальные слева
  const blocks = [...new Set(labels.map((l) => l.x))].map((line) => {
    const items = labels.filter((l) => l.x === line)
    const half = items.reduce((sum, l) => sum + l.half, 0) + ((items.length - 1) * CALLOUT_GAP) / 2
    // линия — посередине просвета перед последней подписью
    const x = items.length > 1 ? line + CALLOUT_GAP / 2 + 2 * items.at(-1)!.half - half : line
    return { line, items, half, x, fixed: items.length > 1 }
  })
  const shifts = calloutShifts(blocks, CALLOUT_GAP, -startPad.value, layout.value.total * stretch.value)
  const res: Record<string, { left: string; align: string }> = {}
  blocks.forEach((b, i) => {
    let edge = b.x + shifts[i]! - b.half
    b.items.forEach((l, k) => {
      const shift = edge + l.half - b.line
      const align = b.items.length === 1 ? 'center' : k === b.items.length - 1 ? 'flex-start' : 'flex-end'
      res[l.key] = { left: `calc(${pct(b.line / stretch.value)} + ${shift}rem)`, align }
      edge += 2 * l.half + CALLOUT_GAP
    })
  })
  return res
})

/** В полосе есть рейс: блоки полосы — высотой под три строки рейса; без рейса — по тексту, от одной строки. */
const hasTrip = (lane: { segments: { seg: TimelineSegment }[] }) =>
  lane.segments.some((p) => p.seg.locationType === LocationType.TRIP)

const overdue = (e: TimelineEvent) => !e.fact && Date.parse(e.dt) < Date.parse(props.timeline.now)

/** Участок помечается часами: просрочен план события или неотмеченный рейс. */
function late(s: TimelineSegment): boolean {
  if (s.event) return eventsOf(s).some((e) => !e.candidate && !e.marked && overdue(e))
  return !s.fact && s.locationType === LocationType.TRIP && Date.parse(s.dbeg) < Date.parse(props.timeline.now)
}

/** Вид расположения словом: «Станция», «Депо», «Парк отстоя». */
function placeKind(type: number): string {
  if (type === LocationType.DEPOT) return t('Депо')
  if (type === LocationType.YARD) return t('Парк отстоя')
  return t('Станция')
}

function placeName(type: number, id: number | null): string {
  if (type === LocationType.DEPOT) return dictManager.getValue('Depot', id)
  if (type === LocationType.YARD) return dictManager.getValue('Yard', id)
  return dictManager.getValue('Station', id)
}

/** Место ещё не выбрано: вместо названия - просьба его указать. */
function unsetText(seg: TimelineSegment): string {
  // у передачи не выбрано «куда»
  if (seg.event?.cause === TimelineCause.TRANSFER) return t('Выберите куда')
  if (seg.locationType === LocationType.DEPOT) return t('Укажите депо')
  if (seg.locationType === LocationType.YARD) return t('Укажите парк отстоя')
  return t('Укажите станцию')
}

/** Цвета факта - как у плашек состояния вагона: в рейсе «В пути», на станции, в депо и в парке «В простое». */
/** Участок — маршрут рейса окна. */
function isCurrent(seg: TimelineSegment): boolean {
  return (
    props.currentTripRoute != null &&
    seg.locationType === LocationType.TRIP &&
    Number(seg.tripRoute?.id ?? seg.place) === Number(props.currentTripRoute)
  )
}

/** Участок нарисован внутри всего рейса: подписи и рамку рисует прямоугольник рейса. */
function isJoined(lane: PlacedLane, seg: TimelineSegment): boolean {
  return lane.ghosts.some((g) => g.seg === seg)
}

/** Рамка участка маршрута рейса окна (у других рейсов рамки нет): боковая стенка — только там, где вагон в рейсе с отправления и до прибытия. */
function frameClass(seg: TimelineSegment): Record<string, boolean> {
  if (!isCurrent(seg)) return {}
  const walls = tripWalls(props.timeline, seg)
  return { 'wt__bar--framed': true, 'wt__bar--open-left': !walls.left, 'wt__bar--open-right': !walls.right }
}

function factColors(seg: TimelineSegment): Record<string, string> {
  if (!seg.fact) return {}
  const c = DICT_COLORS.WagonState![seg.locationType === LocationType.TRIP ? WagonStatus.IN_TRIP : WagonStatus.IN_IDLE]!
  const trip = DICT_COLORS.WagonState![WagonStatus.IN_TRIP]!
  return {
    '--wt-bg': String(c.bg),
    '--wt-fg': String(c.fg),
    '--wt-trip': String(trip.bg),
  }
}

/** Подпись передачи без названия места (оно в блоке рядом): «Передача в депо»; куда не выбрано - «Передача». Не передача - пусто. */
function transferCaption(e: TimelineEvent): string {
  if (e.cause !== TimelineCause.TRANSFER) return ''
  if (e.place === null) return t('Передача')
  if (e.locationType === LocationType.DEPOT) return t('Передача в депо')
  if (e.locationType === LocationType.YARD) return t('Передача в парк отстоя')
  return t('Передача на станцию')
}

/** Подпись прицепки и отцепки - на станции. */
function captionKey(e: TimelineEvent): string {
  return e.cause === TimelineCause.ATTACH ? 'Прицепка' : 'Отцепка'
}

/** События участка по порядку выполнения; у старого ответа без events — одно event. */
function eventsOf(seg: TimelineSegment): TimelineEvent[] {
  if (seg.events?.length) return seg.events
  return seg.event ? [seg.event] : []
}

const tripsById = computed(() => new Map((props.timeline.trips ?? []).map((x) => [x.id, x])))

/**
 * Подсказка участка: маршрут рейса (номер и название, план и факт отправления и прибытия) и сам участок — где вагон, с
 * какого и до какого времени. Операции — своей подсказкой при наведении на операцию (eventHint). route — строка нашего маршрута рейса:
 * без строки участка вагона.
 */
function hintOf(seg: TimelineSegment, route: boolean): SegmentHint {
  const lines: Phrase[] = []
  // где вагон, факт или план, с какого и до какого времени и сколько; без конца — «без даты окончания»
  const stayOf = (where: Phrase): Phrase => {
    const params: Record<string, Phrase> = { where, beg: { bold: formatDateTime(seg.dbeg) } }
    if (!seg.dend)
      return {
        key: seg.fact
          ? '{where} по факту: с {beg}, без даты окончания'
          : '{where} по плану: с {beg}, без даты окончания',
        params,
      }
    params.end = { bold: formatDateTime(seg.dend) }
    // в конце — время пребывания: «, 23 час 25 мин»
    params.span = spanText(Date.parse(seg.dend) - Date.parse(seg.dbeg))
    return {
      key: seg.fact ? '{where} по факту: с {beg} до {end}, {span}' : '{where} по плану: с {beg} до {end}, {span}',
      params,
    }
  }
  if (seg.locationType === LocationType.TRIP && seg.tripRoute) {
    const trip = tripsById.value.get(seg.tripRoute.id)
    const station = (id: number | null) => ({ bold: placeName(LocationType.STATION, id) })
    const tripHint = {
      title: tripRouteRefDatedText(seg.tripRoute),
      rows: trip
        ? [
            {
              label: { key: 'Отправление, {station}', params: { station: station(seg.departureStation) } },
              plan: formatDateTime(trip.plannedDt),
              fact: trip.departedDt ? formatDateTime(trip.departedDt) : null,
            },
            {
              label: { key: 'Прибытие, {station}', params: { station: station(seg.arrivalStation) } },
              plan: formatDateTime(trip.plannedArrival),
              fact: trip.arrivedDt ? formatDateTime(trip.arrivedDt) : null,
            },
          ]
        : [],
    }
    const stay: Phrase | null = route ? null : stayOf(t('Вагон в рейсе'))
    return { trip: tripHint, lines, stay }
  }
  const name: Phrase = { bold: placeName(seg.locationType, seg.place) }
  const where: Phrase =
    seg.place === null
      ? unsetText(seg)
      : seg.locationType === LocationType.DEPOT
        ? { key: 'Вагон в депо {name}', params: { name } }
        : seg.locationType === LocationType.YARD
          ? { key: 'Вагон в парке отстоя {name}', params: { name } }
          : { key: 'Вагон на станции {name}', params: { name } }
  const stay = stayOf(where)
  return { trip: null, lines, stay }
}

/** Подсказка операций: что, план или факт (у операции окна — без пометки), когда, где и маршрут рейса — по каждой операции. */
function eventHint(events: TimelineEvent[]): SegmentHint {
  const lines: Phrase[] = []
  for (const e of events) {
    const kind = e.candidate
      ? null
      : e.marked
        ? 'план, будет отмечен выполненным'
        : e.fact
          ? 'факт'
          : overdue(e)
            ? 'план, просрочен'
            : 'план'
    const params: Record<string, Phrase> = {
      what: transferCaption(e) || t(captionKey(e)),
      ...(kind ? { kind: t(kind) } : {}),
      time: { bold: formatDateTime(e.dt) },
    }
    if (e.cause === TimelineCause.TRANSFER && e.place === null) {
      lines.push({ key: kind ? '{what} ({kind}): {time}' : '{what}: {time}', params })
    } else {
      const type = e.cause === TimelineCause.TRANSFER ? e.locationType : LocationType.STATION
      params.place = {
        key: '{kind} {name}',
        params: { kind: placeKind(type), name: { bold: placeName(type, e.place) } },
      }
      lines.push({ key: kind ? '{what} ({kind}): {time}, {place}' : '{what}: {time}, {place}', params })
    }
    // прицепка — «к маршруту …», отцепка — «от маршрута …»
    if (e.tripRoute)
      lines.push({
        key: e.cause === TimelineCause.ATTACH ? 'к маршруту {trip}' : 'от маршрута {trip}',
        params: { trip: { bold: tripRouteRefDatedText(e.tripRoute) } },
      })
  }
  return { trip: null, lines, stay: null }
}

/** Подпись событий участка через запятую, со второй — строчными: «Отцепка, прицепка». */
function captionText(seg: TimelineSegment): string {
  return eventsOf(seg)
    .map((e, i) => {
      const text = transferCaption(e) || t(captionKey(e))
      return i > 0 ? text.charAt(0).toLocaleLowerCase() + text.slice(1) : text
    })
    .join(', ')
}
</script>

<style scoped lang="scss">
// цвета — по макету таймлайна
// цвета плана - из палитры Quasar; цвета факта - у участка (--wt-bg, --wt-fg), как у плашек состояния вагона
$wt-plan-event-dark: $grey-8;
$wt-plan-trip: $grey-5;
$wt-plan-place: $grey-3;
$wt-plan-text: $grey-9;
$wt-plan-event: $grey-6;
$wt-now: $primary;
$wt-arrival: $purple-8;
// толщина полосы «сейчас» и выноски операции окна: 2px, в rem
$wt-line-width: 0.125rem;
// линии всех трёх выносок полупрозрачны: блоки и тексты под ними видны
$wt-line-opacity: 0.4;
// «Время рейса на станции» - прозрачнее двух других
$wt-arrival-opacity: 0.3;
// размер подписей «Текущее время» и «Время операции»
$wt-label-size: 0.85rem;
$wt-line: rgb(0 0 0 / 8%);

.wt {
  overflow: auto;
  min-width: 0;
}

.wt__grid {
  position: relative;
  display: grid;
  // запас внизу: черты событий и полоса «сейчас» выходят за ленту и не обрезаются
  padding-bottom: 0.4rem;
  // место над строкой времени первой полосы - под подпись «Текущее время»; полоса идёт от неё вниз
  --wt-top: 2.2rem;
  padding-top: var(--wt-top);
  // на сколько подписи выносок и верх их линий подняты над обычным местом
  --wt-lift: 0rem;

  // один вагон: выноски выше, дальше от времени событий
  &--single {
    --wt-lift: 0.8rem;
  }
}

.wt__head {
  position: sticky;
  left: 0;
  // над линиями «Текущее время» и «Время операции» и временем начала состояния: при прокрутке они уходят под колонку
  z-index: 6;
  grid-column: 1;
  margin-top: 0.8rem;
  background: $zs-bg-panel;
  cursor: default;

  &--first {
    margin-top: 0;
  }
}

.wt__seg {
  position: relative;
  display: flex;
  flex-direction: column;
  min-width: 0;
  margin-top: 0.4rem;

  &--first {
    margin-top: 1.2rem;
  }

  // ветка того же вагона - вплотную под предыдущей строкой
  &--branch {
    margin-top: 0;
  }
}

// черты событий и блок пребывания: черты стоят на своём месте, блок отступает от них (barMargins)
.wt__track {
  position: relative;
  display: flex;
  flex: none;

  .wt__bar {
    flex: 1 1 0;
    min-width: 0;
  }
}

// черта события: чуть выше и ниже блока; время над ней и подпись под ней - по центру черты
.wt__event {
  position: absolute;
  top: -0.2rem;
  bottom: -0.2rem;
  // место по горизонтали (left) - eventLeft; над линией времени
  z-index: 2;
  border-radius: 0.15rem;
  background: $wt-plan-event;

  &--fact {
    background: var(--wt-fg);
  }
}

.wt__time {
  position: relative;
  // время начала состояния - прямо над блоком
  display: flex;
  align-items: flex-end;
  min-height: 1.6rem;
  padding-bottom: 0.1rem;
  padding-left: 0.2rem;
  // дата начала состояния - того же цвета, что дата события: факт - цвет состояния, план серый
  color: $wt-plan-event-dark;
  font-size: 0.7rem;
  line-height: 1.1rem;
  white-space: nowrap;

  &--fact-trip,
  &--fact-place {
    color: var(--wt-fg);
  }

  // время события - по центру над чертой, не жирным, в цвет черты, но темнее
  &--event {
    padding-left: 0;
    color: $wt-plan-event-dark;
  }

  &--event-fact {
    color: var(--wt-fg);
  }

  // операция окна - вся зелёная (green-9)
  &--candidate {
    color: $green-9;
  }
}

// время и подпись события: центр - на границе колонок; у первой колонки - от её края
.wt__at {
  position: absolute;
  left: 0;
  white-space: nowrap;
  text-align: center;
  transform: translateX(-50%);
}

.wt__time .wt__at {
  // время события - на уровне даты начала состояния, сразу над концом черты
  bottom: 0.1rem;
}

// просроченный план: маленькие часы перед временем, строку не увеличивают
.wt__late {
  margin-right: 0.15rem;
  font-size: 0.7rem;
  line-height: 0;
  vertical-align: -0.1em;
}

.wt__seg--edge .wt__at {
  text-align: left;
  transform: none;
}

.wt__time:not(.wt__time--event) .wt__at {
  // время начала состояния - на своём месте в строке, поверх линий «Текущее время» и «Время операции»
  position: relative;
  z-index: 5;
  background: $zs-bg-panel;
  transform: none;
}

// конец нашего маршрута рейса - над концом его блока, прижат вправо; место под оба времени - в timelineLayout
.wt__time .wt__at.wt__at--end {
  position: absolute;
  // на одном уровне со временем начала: оно в строке (отступ 0.1rem снизу) и поднято ещё на 0.1rem
  bottom: 0.2rem;
  right: 0.2rem;
  left: auto;
  transform: none;
}

// маршрут рейса окна - тонкая рамка цвета рейса (--wt-frame) внутри блока, поверх заливки и штриховки: размеры не меняются
.wt__bar.wt__bar--current {
  z-index: 1;
}

.wt__bar {
  position: relative;
  display: flex;
  flex: none;
  align-items: center;
  justify-content: center;
  height: 3.2rem;
  padding: 0 0.3rem;
  font-size: 0.9rem;
  line-height: 1.1;
  text-align: center;
  background: var(--wt-hatch), var(--wt-fill);
  // штриховка - одна диагональ в плитке 1rem: плитки одинаковы, и линии везде одной толщины
  background-size:
    1rem 1rem,
    auto;
  // по умолчанию штриховки нет
  --wt-hatch: linear-gradient(transparent, transparent);

  // в рейсе - ссылка на рейс в списке рейсов
  &--trip {
    cursor: pointer;
  }

  &--fact {
    color: var(--wt-fg);
    --wt-frame: color-mix(in srgb, var(--wt-fg), white 40%);
  }

  &--plan {
    color: $wt-plan-text;
    --wt-frame: #{$wt-plan-event};
  }

  &--fact {
    --wt-fill: var(--wt-bg);
  }

  &--plan.wt__bar--trip {
    --wt-fill: color-mix(in srgb, #{$wt-plan-trip}, white 40%);
  }

  // не в рейсе (станция, депо, парк) - бледнее заливки рейса
  &--fact.wt__bar--place {
    --wt-fill: color-mix(in srgb, var(--wt-bg), white 75%);
  }

  &--plan.wt__bar--place {
    --wt-fill: color-mix(in srgb, #{$wt-plan-place}, white 75%);
  }

  // вагон в проезде (в поезде, но не в рейсе): редкая тонкая штриховка цветом рейса
  &--train {
    --wt-hatch: linear-gradient(
      135deg,
      transparent calc(50% - 0.0625rem),
      color-mix(in srgb, var(--wt-trip), black 6%) calc(50% - 0.0625rem) calc(50% + 0.0625rem),
      transparent calc(50% + 0.0625rem)
    );
  }

  &--plan.wt__bar--train {
    --wt-trip: color-mix(in srgb, #{$wt-plan-trip}, white 25%);
    --wt-hatch: linear-gradient(
      135deg,
      transparent calc(50% - 0.0625rem),
      var(--wt-trip) calc(50% - 0.0625rem) calc(50% + 0.0625rem),
      transparent calc(50% + 0.0625rem)
    );
  }

  // последний участок уходит в будущее без конца: его заливка плавно растворяется справа, текст и черта остаются
  &--tail {
    background: none;
    isolation: isolate;

    &::before {
      content: '';
      position: absolute;
      inset: 0;
      z-index: -1;
      border-radius: inherit;
      background: var(--wt-hatch), var(--wt-fill);
      background-size:
        1rem 1rem,
        auto;
      mask-image: linear-gradient(to right, #000 calc(100% - 3rem), transparent);
    }
  }
}

// полоса без рейса: блок по высоте текста — одна строка, при нехватке ширины текст переносится; блоки полосы — по
// самому высокому из них
.wt__seg--flat .wt__track {
  flex: auto;
}

.wt__seg--flat .wt__bar {
  height: auto;
  min-height: 1.8rem;
  padding: 0.4rem 0.3rem;
}

// рейс: станция отправления слева вверху, станция прибытия справа внизу, номер по центру
.wt__from {
  position: absolute;
  top: 0.1rem;
  left: 0.3rem;
  font-size: 0.8rem;
}

.wt__to {
  position: absolute;
  right: 0.3rem;
  bottom: 0.1rem;
  font-size: 0.8rem;
}

.wt__caption {
  position: relative;
  min-height: 1.5rem;
  font-size: 0.85rem;
  line-height: 1.15;

  // описание - сразу под концом черты события
  .wt__at {
    top: 0.25rem;
  }

  // описание события - в цвет его времени
  color: $wt-plan-event-dark;

  &--fact {
    color: var(--wt-fg);
  }

  // операция окна - вся зелёная (green-9)
  &--candidate {
    color: $green-9;
  }
}

.wt__over {
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  pointer-events: none;
}

.wt__line {
  position: absolute;
  top: var(--wt-top);
  bottom: 0;
  // над блоком состояния, под чертой события
  z-index: 1;
  width: 0.1rem;
  background: $wt-line;
  opacity: 0;
  transform: translateX(-50%);
  transition: opacity 0.15s;

  &--on {
    opacity: 1;
  }
}

// полоса сплошная, скруглённая, заметно тоньше черты события
.wt__now {
  position: absolute;
  z-index: 4;
  // на полстроки выше даты событий первой полосы
  top: calc(var(--wt-top) + 1rem - var(--wt-lift));
  bottom: var(--wt-now-bottom, 0);
  // 2 пикселя при обычном размере шрифта; центр - отрицательным отступом, а не transform: без transform браузер
  // привязывает края к пикселям экрана, и толщина везде одна
  width: $wt-line-width;
  margin-left: -$wt-line-width * 0.5;
  background: $wt-now;
  opacity: $wt-line-opacity;

  // прибытие на станцию
  &--arrival {
    background: $wt-arrival;
    opacity: $wt-arrival-opacity;
  }
}

// операция, которую готовит окно: та же черта события, но пунктиром
// операция окна - вся зелёная (green-9)
.wt__lock {
  color: $zs-text-muted;
}

// основная операция окна - над сплошными линиями выносок того же времени
.wt__event--op {
  z-index: 5;
}

.wt__event--candidate {
  background: repeating-linear-gradient(to bottom, $green-9 0 0.3rem, transparent 0.3rem 0.5rem);
}

.wt__now-label {
  position: absolute;
  z-index: 4;
  // дата - на полстроки выше времени событий, «Текущее время» над ней
  top: calc(var(--wt-top) + 0.8rem - var(--wt-lift));
  display: flex;
  flex-direction: column;
  align-items: center;
  color: $wt-now;
  // нежирным, ещё на 10% крупнее прежнего; тот же размер, что у подписи операции окна
  font-size: $wt-label-size;
  line-height: 1.1;
  white-space: nowrap;
  transform: translate(-50%, -100%);

  &--arrival {
    color: $wt-arrival;
  }

  &--op {
    color: $green-9;
  }

  b {
    font-weight: normal;
  }
}

// название текущего времени в подписи операции
.wt__title--now {
  color: $wt-now;
}

// пунктир от подписи операции окна вниз к её черте: начинается сразу под подписью «Время операции»; цвета черты, толщины полосы «сейчас»
.wt__op-line {
  position: absolute;
  z-index: 4;
  top: calc(var(--wt-top) + 1rem - var(--wt-lift));
  width: $wt-line-width;
  margin-left: -$wt-line-width * 0.5;
  opacity: $wt-line-opacity;
  background: repeating-linear-gradient(to bottom, $green-9 0 0.3rem, transparent 0.3rem 0.5rem);
}

// весь рейс поверх участка вагона: без заливки, тонкая рамка цветом заливки рейса, подписи; мышь не перехватывает
.wt__ghost {
  z-index: 2;
  pointer-events: none;
}

.wt__bar.wt__bar--ghost {
  background: none;
  box-shadow: inset 0 0 0 0.1rem var(--wt-fill);
}

// рамка рейса - поверх блока, размеры не меняются
.wt__bar--framed::after,
.wt__bar--outline::after {
  content: '';
  position: absolute;
  inset: 0;
  border: 0.15rem solid var(--wt-frame);
  border-radius: inherit;
  pointer-events: none;
}

// углы рамки и заливки под ней скруглены; со стороны без стенки - прямые
.wt__bar--framed,
.wt__bar--outline {
  border-radius: 0.3rem;
}

// в ленте вагона рамка плана темнее, чем у верхней строки: она стоит на серой заливке
.wt__bar--framed.wt__bar--plan {
  --wt-frame: #{$wt-plan-event-dark};
}

// маршрут рейса окна верхней строкой: только контур, чуть толще
.wt__bar.wt__bar--outline {
  background: none;

  &::after {
    border-width: 0.2rem;
  }
}

// вагон в рейсе не с отправления или не до прибытия; вырез в маршруте рейса окна - стенки с этой стороны нет
.wt__bar.wt__bar--open-left {
  border-top-left-radius: 0;
  border-bottom-left-radius: 0;

  &::after {
    border-left-width: 0;
  }
}

.wt__bar.wt__bar--open-right {
  border-top-right-radius: 0;
  border-bottom-right-radius: 0;

  &::after {
    border-right-width: 0;
  }
}

// участок внутри всего рейса: подписи - у прямоугольника рейса
.wt__bar--joined {
  .wt__from,
  .wt__trip,
  .wt__to {
    visibility: hidden;
  }
}
</style>
