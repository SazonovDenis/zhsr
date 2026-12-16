<template>
  <div class="wt">
    <div v-if="layout.count === 0" class="wt__empty zs-hint q-pa-md">{{ t('Нет данных о расположении вагонов') }}</div>
    <div
      v-else
      class="wt__grid"
      :style="{
        // ширина колонок точная, без растяжения на свободное место: участок не шире, чем нужно его тексту
        // колонки растут вместе с окном пропорционально, но не больше чем в MAX_STRETCH раз; положение отметок - в долях
        gridTemplateColumns: `${LABEL_WIDTH} ${layout.widths.map((w) => `minmax(${w}rem, ${w}fr)`).join(' ')}`,
        minWidth: `calc(${LABEL_WIDTH} + ${layout.total}rem)`,
        maxWidth: `calc(${LABEL_WIDTH} + ${layout.total * MAX_STRETCH}rem)`,
      }"
      @mousemove="onMove"
      @mouseleave="lineAt = null"
    >
      <template v-for="(w, wi) in layout.wagons" :key="w.wagon.wagon.id">
        <!-- вагон: номер, тип и модель; прикреплён к левому краю при прокрутке -->
        <div
          class="wt__head q-pr-sm"
          :class="{ 'wt__head--first': wi === 0 }"
          :style="{ gridRow: `${w.row} / span ${w.lanes.length}` }"
          @click="emit('select', w.wagon.wagon.id, null)"
        >
          <div class="row items-center no-wrap">
            <!-- отметка вагона: тот же выбор, что в списке вагонов экрана -->
            <q-checkbox
              v-if="pick"
              class="q-mr-xs"
              dense
              :model-value="pick.checked(w.wagon.wagon.id)"
              :disable="!!pick.block(w.wagon.wagon.id)"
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
            v-for="p in lane.segments"
            :key="p.seg.dbeg"
            class="wt__seg"
            :class="{
              'wt__seg--first': li === 0 && wi > 0,
              'wt__seg--branch': li > 0,
              'wt__seg--edge': p.from === 0,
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
                'wt__time--event-fact': !!p.seg.event?.fact,
                'wt__time--candidate': !!p.seg.event?.candidate,
                'wt__time--fact-trip': !p.seg.event && p.seg.fact && p.seg.locationType === LocationType.TRIP,
                'wt__time--fact-place': !p.seg.event && p.seg.fact && p.seg.locationType !== LocationType.TRIP,
              }"
            >
              <span class="wt__at"
                ><q-icon
                  v-if="late(p.seg)"
                  name="schedule"
                  color="red-10"
                  class="wt__late"
                />{{ formatDateTime(p.seg.event?.dt ?? p.seg.dbeg) }}</span
              >
            </div>

            <div
              class="wt__bar"
              :class="[
                p.seg.fact ? 'wt__bar--fact' : 'wt__bar--plan',
                p.seg.locationType === LocationType.TRIP ? 'wt__bar--trip' : 'wt__bar--place',
                { 'wt__bar--tail': !p.seg.dend },
                { 'wt__bar--train': p.seg.inTrain && p.seg.locationType !== LocationType.TRIP },
              ]"
            >
              <!-- событие открывает участок чертой по границе колонок, чуть выше и ниже блока -->
              <span
                v-if="p.seg.event"
                class="wt__event"
                :class="{ 'wt__event--fact': p.seg.event.fact, 'wt__event--candidate': p.seg.event.candidate }"
              />
              <template v-if="p.seg.locationType === LocationType.TRIP">
                <b class="wt__from">{{ dictManager.getValue('Station', p.seg.departureStation) }}</b>
                <span class="wt__trip">{{ t('Рейс {trip}', { trip: p.seg.trip?.trainNumber ?? '' }) }}</span>
                <b class="wt__to">{{ dictManager.getValue('Station', p.seg.arrivalStation) }}</b>
              </template>
              <span v-else-if="p.seg.place === null" class="zs-hint">{{ unsetText(p.seg) }}</span>
              <span v-else
                >{{ placeKind(p.seg.locationType) }} <b>{{ placeName(p.seg.locationType, p.seg.place) }}</b></span
              >
            </div>

            <div
              v-if="lane.captions"
              class="wt__caption"
              :class="{
                'wt__caption--fact': !!p.seg.event?.fact,
                'wt__caption--candidate': !!p.seg.event?.candidate,
              }"
            >
              <span v-if="p.seg.event && transferCaption(p.seg.event)" class="wt__at">{{
                transferCaption(p.seg.event)
              }}</span>
              <span v-else-if="p.seg.event" class="wt__at">{{ t(captionKey(p.seg.event)) }}</span>
            </div>
          </div>
        </template>
      </template>

      <!-- общие лёгкие вертикальные линии границ колонок и настоящий момент; мышь не перехватывают -->
      <div ref="over" class="wt__over" :style="{ left: LABEL_WIDTH }">
        <!-- линия времени — только та, мимо которой идёт курсор; проходит по середине черты события -->
        <span
          v-for="(x, i) in layout.starts"
          :key="i"
          class="wt__line"
          :class="{ 'wt__line--on': lineAt === i }"
          :style="{ left: pct(x) }"
        />
        <!-- операция окна: подпись на уровне «Текущего времени» и пунктир от неё вниз к черте операции -->
        <template v-if="opMark">
          <span class="wt__op-line" :style="{ left: pct(opMark.x), height: opLineHeight }" />
          <span class="wt__op-label" :style="{ left: pct(opMark.x), '--wt-op-shift': `${labelShift.op}rem` }">
            {{ t('Время операции') }}
          </span>
        </template>
        <template v-if="layout.now !== null">
          <span class="wt__now" :style="{ left: pct(layout.now), '--wt-now-bottom': nowBottom }" />
          <span class="wt__now-label" :style="{ left: pct(layout.now), '--wt-now-shift': `${labelShift.now}rem` }">
            <span>{{ t('Текущее время') }}</span>
            <b>{{ formatDateTime(timeline.now) }}</b>
          </span>
        </template>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, useTemplateRef, watch } from 'vue'

import type { TimelineEvent, TimelineSegment, WagonTimeline } from '@/api/timeline'
import { TimelineCause } from '@/api/timeline'
import { DICT_COLORS } from '@/shared/dict/dictColors'
import { t } from '@/boot/i18n'
import { LocationType, WagonStatus } from '@/shared/constants/systemDicts'
import { dictManager } from '@/shared/dict/DictManager'
import { formatDateTime } from '@/shared/format'
import type { Measure } from './timelineLayout'
import type { TimelinePick } from './timelineLayout'
import { layoutTimeline, timelineTimes } from './timelineLayout'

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
 * @event select  клик по вагону (участок null) или по участку: id вагона и участок
 */
const props = defineProps<{
  timeline: WagonTimeline
  reserve?: { segment: string; caption: string; at?: string } | undefined
  pick?: TimelinePick | undefined
}>()
const emit = defineEmits<{ select: [wagon: number, segment: TimelineSegment | null] }>()

const LABEL_WIDTH = '9rem'
// во сколько раз колонки могут вырасти, если окно шире таймлайна
const MAX_STRETCH = 1.5
// верх пунктира операции окна от верха таблицы без --wt-top, rem: сразу под подписью «Время операции»
const LINE_TOP = -0.235
// на сколько верх времени операции выше верха её черты, rem: пунктир идёт до верха времени, не до черты
const DATE_ABOVE_STRIPE = 0.8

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
          textRem(t('Рейс {trip}', { trip: s.trip?.trainNumber ?? '' }), 0.9),
        ) + BAR_PAD
      : Math.max(
          PLACE_MIN,
          s.place === null
            ? textRem(unsetText(s), 0.8) + BAR_PAD
            : // вид и название переносятся сами, когда не помещаются в строку: ширина по более длинной из двух строк
              Math.max(textRem(placeKind(s.locationType), 0.9), textRem(placeName(s.locationType, s.place), 0.9, true)) +
                BAR_PAD,
        ),
  caption: (e) =>
    transferCaption(e)
      ? textRem(transferCaption(e), 0.85) + CAPTION_PAD
      : textRem(t(captionKey(e)), 0.85) + CAPTION_PAD,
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

const layoutBase = computed(() => layoutTimeline(props.timeline, measure))

// операции окна в данных нет, а окно её готовит: место под неё резервируется (в данных ничего не меняется)
const hasCandidate = computed(() =>
  props.timeline.wagons.some((w) => w.lanes.some((l) => l.segments.some((p) => p.event?.candidate))),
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
  const times = timelineTimes(props.timeline)
  const appended = r.at === undefined || Date.parse(r.at) >= times[times.length - 1]!
  // блок будущей операции: ширина, как у участка, по более длинной из двух строк
  const [kindText = '', ...nameWords] = r.segment.split(' ')
  const extra = appended
    ? Math.max(textRem(kindText, 0.9), textRem(nameWords.join(' '), 0.9, true)) + BAR_PAD
    : 0
  const widths = [...base.widths]
  widths[widths.length - 1]! += extra
  const wagons = base.wagons.map((w) => ({
    ...w,
    lanes: w.lanes.map((lane, i) => (i === 0 && !lane.captions ? { ...lane, captions: true } : lane)),
  }))
  return { ...base, widths, total: base.total + extra, wagons }
})

/** Низ полосы «сейчас»: ниже ленты самой нижней полосы на 0,3rem, как у черт событий; под лентой строка описаний (1,5rem) и запас снизу (0,4rem). */
const nowBottom = computed(() => {
  const last = layout.value.wagons.at(-1)?.lanes.at(-1)
  return last?.captions ? '1.6rem' : '0.1rem'
})

/** Операция окна: положение её черты от начала колонок, rem; null - операции нет. */
const opMark = computed(() => {
  for (const w of layout.value.wagons)
    for (const lane of w.lanes)
      for (const p of lane.segments) if (p.seg.event?.candidate) return { x: layout.value.starts[p.from]! }
  return null
})

// верх черты операции окна от верха таблицы, px: пунктир тянется к ней от подписи
const opTop = ref<number | null>(null)
const opLineHeight = computed(() =>
  opTop.value === null
    ? '0'
    : `max(0px, calc(${opTop.value}px - var(--wt-top) - (${LINE_TOP}rem) - ${DATE_ABOVE_STRIPE}rem))`,
)

function measureOp() {
  const box = over.value
  const stripe = box?.parentElement?.querySelector('.wt__event--candidate')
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

/**
 * Подписи «Текущее время» и «Время операции» не налезают друг на друга: левая сдвигается влево, правая вправо,
 * каждая на половину нехватки места, rem.
 */
const labelShift = computed(() => {
  const none = { now: 0, op: 0 }
  const nowX = layout.value.now
  const opX = opMark.value?.x ?? null
  if (nowX === null || opX === null) return none
  const nowW = Math.max(textRem(t('Текущее время'), 0.85), textRem(formatDateTime(props.timeline.now), 0.85))
  const need = (nowW + textRem(t('Время операции'), 0.85)) / 2 + 0.4
  const lack = need - Math.abs(opX - nowX)
  if (lack <= 0) return none
  // левая - влево, правая - вправо
  return opX < nowX ? { now: lack / 2, op: -lack / 2 } : { now: -lack / 2, op: lack / 2 }
})

const overdue = (e: TimelineEvent) => !e.fact && Date.parse(e.dt) < Date.parse(props.timeline.now)

/** Участок помечается часами: просрочен план события или неотмеченный рейс. */
function late(s: TimelineSegment): boolean {
  if (s.event) return !s.event.candidate && overdue(s.event)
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
// толщина полосы «сейчас» и выноски операции окна: 2px, в rem
$wt-line-width: 0.125rem;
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
}

.wt__head {
  position: sticky;
  left: 0;
  z-index: 3;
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

// черта события: чуть выше и ниже блока; время над ней и подпись под ней - по центру черты
.wt__event {
  position: absolute;
  top: -1rem;
  bottom: -0.45rem;
  left: 0;
  // над линией времени и блоком состояния; середина черты - на границе колонок
  z-index: 2;
  width: 0.3rem;
  border-radius: 0.15rem;
  background: $wt-plan-event;
  // середина - отрицательным отступом, а не transform: без transform края привязываются к пикселям экрана, и
  // толщина черты везде одна (с transform она на дробной позиции размывается и выглядит тоньше)
  margin-left: -0.15rem;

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
  // время события - выше конца черты
  top: -0.4rem;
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
  position: static;
  transform: none;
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
  cursor: pointer;
  background: var(--wt-hatch), var(--wt-fill);
  // штриховка - одна диагональ в плитке 1rem: плитки одинаковы, и линии везде одной толщины
  background-size: 1rem 1rem, auto;
  // по умолчанию штриховки нет
  --wt-hatch: linear-gradient(transparent, transparent);

  &--fact {
    color: var(--wt-fg);
  }

  &--plan {
    color: $wt-plan-text;
  }

  &--fact {
    --wt-fill: var(--wt-bg);
  }

  &--plan.wt__bar--trip {
    --wt-fill: color-mix(in srgb, #{$wt-plan-trip}, white 25%);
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
      background: var(--wt-hatch), var(--wt-fill);
      background-size: 1rem 1rem, auto;
      mask-image: linear-gradient(to right, #000 calc(100% - 3rem), transparent);
    }
  }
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

  .wt__at {
    top: 0.5rem;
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
  // как черта события: от чуть выше блока состояния
  top: calc(var(--wt-top) + 0.7rem);
  bottom: var(--wt-now-bottom, 0);
  // 2 пикселя при обычном размере шрифта; центр - отрицательным отступом, а не transform: без transform браузер
  // привязывает края к пикселям экрана, и толщина везде одна
  width: $wt-line-width;
  margin-left: -$wt-line-width * 0.5;
  background: color-mix(in srgb, #{$wt-now}, white 30%);
}

// операция, которую готовит окно: та же черта события, но пунктиром
// операция окна - вся зелёная (green-9)
.wt__event--candidate {
  background: repeating-linear-gradient(to bottom, $green-9 0 0.3rem, transparent 0.3rem 0.5rem);
}

.wt__now-label {
  position: absolute;
  z-index: 4;
  // дата - на уровне времени остальных событий, «Текущее время» над ней
  top: calc(var(--wt-top) + 0.5rem);
  display: flex;
  flex-direction: column;
  align-items: center;
  color: $wt-now;
  // нежирным, ещё на 10% крупнее прежнего; тот же размер, что у подписи операции окна
  font-size: $wt-label-size;
  line-height: 1.1;
  white-space: nowrap;
  transform: translate(calc(-50% + var(--wt-now-shift, 0rem)), -100%);

  b {
    font-weight: normal;
  }
}

// пунктир от подписи операции окна вниз к её черте: начинается сразу под подписью «Время операции»; цвета черты, толщины полосы «сейчас»
.wt__op-line {
  position: absolute;
  z-index: 4;
  top: calc(var(--wt-top) - 0.235rem);
  width: $wt-line-width;
  margin-left: -$wt-line-width * 0.5;
  background: repeating-linear-gradient(to bottom, $green-9 0 0.15rem, transparent 0.15rem 0.3rem);
}

// подпись операции окна: низ - там же, где низ слов «Текущее время» (они над временем, на строку выше низа подписи)
.wt__op-label {
  position: absolute;
  z-index: 4;
  top: calc(var(--wt-top) + 0.5rem - 0.935rem);
  color: $green-9;
  font-size: $wt-label-size;
  line-height: 1.1;
  white-space: nowrap;
  transform: translate(calc(-50% + var(--wt-op-shift, 0rem)), -100%);
}
</style>
