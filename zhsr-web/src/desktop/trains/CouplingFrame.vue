<template>
  <DesktopFrame :back="back">
    <template #header>
      <h1 class="desktop-frame__title">{{ t(title) }} – {{ trainName }}</h1>
    </template>

    <!-- ввод убирает ошибку -->
    <div class="coupling-frame column no-wrap" @input="dismiss">
      <!-- side: расписание и проблемы — справа от списка, панелью не уже 25rem, она не закрывается; иначе — под
           списком -->
      <div ref="main" class="coupling-frame__main no-wrap" :class="side ? 'row q-gutter-x-md' : 'column'">
        <!-- слева направо: поля, вагоны, ответственные -->
        <div class="coupling-frame__body row no-wrap q-gutter-x-md">
          <!-- поля с отступом от краёв: прокручиваемая колонка не обрезает рамку поля в фокусе -->
          <div class="coupling-frame__fields q-px-xs"><slot name="fields" /></div>
          <div class="coupling-frame__list col column no-wrap">
            <slot :view="view" />
            <!-- расписание: таймлайн отмеченных вагонов с операцией окна или, пока никто не отмечен, всех вагонов списка -->
            <WagonTimelinePanel
              v-if="view.mode === 'schedule' && scheduleWagons.length > 0"
              :query="{
                wagons: scheduleWagons,
                candidate: scheduleCandidate,
                candidateWagons: scheduleCandidateWagons,
                wagonCandidates: scheduleWagonCandidates,
                shownTripRoute: tripRoute,
                operationAt,
              }"
              :wagon-pick="schedulePick"
              :current-trip-route="tripRoute"
              :operation-at="operationAt"
              :arrival-at="arrivalAt"
              period
              class="coupling-frame__schedule"
            />
          </div>
          <slot name="right" />
        </div>
        <!-- side: разделитель — тянется мышью, меняет ширину правой панели -->
        <div v-if="side && asideShown" class="coupling-frame__splitter" @pointerdown="startResize" />
        <div
          v-if="asideShown"
          ref="aside"
          class="coupling-frame__aside column no-wrap"
          :class="{ 'coupling-frame__aside--side q-pa-sm': side }"
          :style="side ? { width: `${asideWidth}%` } : undefined"
        >
          <!-- side: вагон не выделен и вагоны не отмечены -->
          <div v-if="nothingChosen" class="coupling-frame__empty col column flex-center">
            {{ t('Выберите вагон') }}
          </div>
          <!-- расписание вагона — над панелью проблем, без заголовка: справа шеврон вниз, «Скрыть расписание» и крестик —
           закрывает расписание вместе с панелью проблем (у панели, пока расписание открыто, своего крестика нет) -->
          <div
            v-if="view.mode === 'wagons' && shownSchedule !== null"
            class="coupling-frame__schedule-box"
            :class="{ 'q-mt-sm q-px-md q-py-xs': !side }"
          >
            <!-- side: расписание выделенного вагона показано всегда, скрыть его нельзя -->
            <div v-if="!side" class="coupling-frame__schedule-hide row items-center no-wrap">
              <q-icon name="expand_more" class="coupling-frame__chevron" @click="schedule = null" />
              <SoftLink text="Скрыть расписание" @click="schedule = null" />
              <button
                type="button"
                class="coupling-frame__close q-pa-none q-ml-md"
                :title="t('Закрыть')"
                @click="closeAll"
              >
                ✕
              </button>
            </div>
            <WagonTimelinePanel
              :query="{
                wagons: [shownSchedule],
                candidate,
                wagonCandidates: wagonCandidates.filter((c) => c.wagon === shownSchedule),
                shownTripRoute: tripRoute,
                operationAt,
              }"
              :hide-wagon="side"
              :current-trip-route="tripRoute"
              :operation-at="operationAt"
              :arrival-at="arrivalAt"
              class="coupling-frame__timeline"
            />
          </div>
          <!-- панель проблем внизу: отмеченные вагоны или один вагон — одинаково: каждый вагон с новой строки, его
           проблемы под номером с отступом. У отмеченных у номера — «Расписание вагона»: панель переходит к этому
           вагону и над ней открывается его расписание. У одного вагона справа, пока расписание закрыто, шеврон вверх, «Расписание» и крестик -->
          <!-- side: расписание — вверху правой колонки, панели шагов и проблем — всегда внизу -->
          <div v-if="side && !nothingChosen" class="coupling-frame__spacer" />
          <!-- выбран один вагон, а отмечено больше — вернуться к отмеченным; выше всех панелей -->
          <SoftLink
            v-if="view.mode === 'wagons' && panel.kind === 'wagon' && problems.length > 1"
            text="Показать проблемы для всех отмеченных ({n})"
            :params="{ n: problems.length }"
            class="q-mt-sm self-end"
            @click="unfocus"
          />
          <!-- вагон уже в составе маршрута рейса окна — подробности своей информационной панелью -->
          <InfoPanel
            v-if="view.mode === 'wagons' && inTrainGroup"
            :subtitle="t('Уже в составе маршрута')"
            corner
            class="coupling-frame__steps q-mt-sm"
          >
            <div v-for="(line, i) in inTrainGroup.inTrain" :key="i" :class="[lineClass, problemClass]">
              <PhraseView :phrase="line" />
            </div>
          </InfoPanel>
          <!-- предварительные шаги перед основной операцией — своей информационной панелью, над проблемами; у
               отмеченных вагонов — по вагонам -->
          <InfoPanel
            v-if="view.mode === 'wagons' && stepGroups.length > 0"
            :subtitle="stepsTitle"
            :kind="stepsKind"
            corner
            class="coupling-frame__steps q-mt-sm"
          >
            <!-- у одного вагона — без номера вагона; у отмеченных — по вагонам -->
            <div v-for="g in stepGroups" :key="g.wagon" class="coupling-frame__picked">
              <PhraseView
                v-if="panel.kind === 'all'"
                :phrase="{ key: 'Вагон {n}:', params: { n: { bold: g.number } } }"
              />
              <!-- время шага, которое задаёт пользователь, — ссылкой в самой строке -->
              <div v-for="(line, i) in g.steps" :key="i" :class="[lineClass, problemClass]">
                <PhraseView :phrase="line" />
              </div>
              <!-- данных шага не хватает — блокер: панель целиком как блокер, строка — обычным шрифтом -->
              <div v-if="g.stepsUnset && isPicked(g.wagon)" :class="[lineClass, problemClass]">
                {{ t(g.stepsUnset) }}
              </div>
            </div>
          </InfoPanel>
          <!-- side: панель конфликтов — InfoPanel-предупреждение с заголовком: у неотмеченного выделенного вагона —
               «Потенциальный конфликт планов», иначе — «Конфликт планов после операции»; блокеры — в своей панели ниже;
               конфликтов нет (и вагоны не отмечены) — панели нет -->
          <component
            :is="side ? InfoPanel : 'div'"
            v-if="view.mode === 'wagons' && panelShown && (!side || conflictGroups.length > 0)"
            v-bind="side ? { kind: 'warning', corner: true, subtitle: problemsTitle } : {}"
            :class="side ? 'coupling-frame__problems q-mt-sm' : 'coupling-frame__panel q-mt-sm q-pa-md'"
          >
            <div class="row no-wrap q-gutter-x-md">
              <div class="col">
                <div v-for="g in conflictGroups" :key="g.wagon" class="coupling-frame__picked">
                  <!-- side: у одного вагона — без номера вагона, заголовок — у панели -->
                  <div v-if="!side || panel.kind === 'all'" class="row items-center no-wrap">
                    <PhraseView :phrase="{ key: 'Вагон {n}:', params: { n: { bold: g.number } } }" />
                    <SoftLink
                      v-if="panel.kind === 'all'"
                      text="Расписание вагона"
                      class="q-ml-sm"
                      @click="showSchedule(g.wagon)"
                    />
                  </div>
                  <div
                    v-for="(line, i) in side ? [] : (g.blockers ?? [])"
                    :key="'b' + i"
                    :class="[lineClass, problemClass]"
                    class="text-negative"
                  >
                    <PhraseView :phrase="line" />
                  </div>
                  <div v-for="(line, i) in g.notes" :key="i" :class="[lineClass, problemClass]">
                    <PhraseView :phrase="line" />
                  </div>
                  <div v-if="!side && !hasNotes(g)" :class="lineClass" class="coupling-frame__empty">
                    {{ t('Проблем нет') }}
                  </div>
                </div>
                <div v-if="!side && panelGroups.length === 0" class="coupling-frame__empty">
                  {{ t('Вагоны не отмечены') }}
                </div>
              </div>
              <!-- side: крестик плавает в правом верхнем углу панели, места в строке не занимают -->
              <span
                class="row items-center no-wrap self-start q-gutter-x-md"
                :class="{ 'coupling-frame__panel-actions': side }"
              >
                <span
                  v-if="!side && panel.kind === 'wagon' && schedule === null"
                  class="row items-center no-wrap self-start"
                >
                  <q-icon name="expand_less" class="coupling-frame__chevron" @click="showSchedule(panel.wagon)" />
                  <SoftLink text="Расписание" @click="showSchedule(panel.wagon)" />
                </span>
                <button
                  v-if="side ? panel.kind === 'wagon' : schedule === null"
                  type="button"
                  class="coupling-frame__close q-pa-none self-start"
                  :title="t('Закрыть')"
                  @click="closePanel"
                >
                  ✕
                </button>
              </span>
            </div>
          </component>
          <!-- side: то, что не даст выполнить операции, — красной панелью «Невозможно выполнить», в самом низу -->
          <InfoPanel
            v-if="side && view.mode === 'wagons' && blockerGroups.length > 0"
            kind="error"
            corner
            :subtitle="t('Невозможно выполнить')"
            class="coupling-frame__steps q-mt-sm"
          >
            <div v-for="g in blockerGroups" :key="g.wagon" class="coupling-frame__picked">
              <PhraseView
                v-if="panel.kind === 'all'"
                :phrase="{ key: 'Вагон {n}:', params: { n: { bold: g.number } } }"
              />
              <div v-for="(line, i) in g.blockers" :key="i" :class="[lineClass, problemClass]">
                <PhraseView :phrase="line" />
              </div>
            </div>
          </InfoPanel>
        </div>
      </div>
      <!-- кнопки общие для всего экрана — в правом нижнем углу; ошибка нажатия кнопки — на той же панели, слева от
           кнопок, вместо пояснения -->
      <div class="row items-center no-wrap q-gutter-x-md q-mt-md">
        <ErrorBox v-if="shown" :error="shown" closable class="col" @close="dismiss" />
        <div v-else class="coupling-frame__hint zs-hint col">{{ hint ? t(hint) : '' }} {{ note ? t(note) : '' }}</div>
        <q-btn unelevated outline no-caps color="primary" class="zs-soft-border" :label="t('Отмена')" @click="back" />
        <q-btn unelevated no-caps color="primary" :label="t(okText)" :loading="running" @click="onOk" />
      </div>
    </div>
  </DesktopFrame>
</template>

<script setup lang="ts">
import { computed, provide, reactive, ref, useTemplateRef, watch } from 'vue'

import type { TimelineCandidate, WagonCandidate } from '@/api/timeline'
import { t } from '@/boot/i18n'
import type { ChoiceItem } from '@/shared/components/choice/choice'
import { DIALOG_EDIT } from '@/shared/components/dialog/dialogEdit'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import InfoPanel from '@/shared/components/InfoPanel.vue'
import type { ShownError } from '@/shared/errors'
import SoftLink from '@/shared/components/form/SoftLink.vue'
import PhraseView from '@/shared/trains/PhraseView.vue'
import type { WagonNotes } from './couplingPanel'
import { COUPLING_PANEL } from './couplingPanel'
import { useAsideResize } from './useAsideResize'
import type { TimelinePick } from './timelineLayout'
import WagonTimelinePanel from './WagonTimelinePanel.vue'
import DesktopFrame from '../frame/DesktopFrame.vue'

/**
 * Оформление экранов «Прицепить вагоны» и «Отцепить вагоны», слева направо: поля столбиком (слот fields), список
 * вагонов (слот default), ответственные (слот right — CouplingResponsibles, он сам столбец). Под всеми колонками — предупреждения, ошибка, пояснение и в
 * правом нижнем углу кнопки «Отмена» и основного действия. Ошибку, как в диалогах,
 * убирают крестик и реальный ввод: набор текста и смена значения контролом (DIALOG_EDIT).
 *
 * @prop title     заголовок на русском
 * @prop trainName маршрут рейса операции словами: в заголовке после тире
 * @prop okText   текст кнопки основного действия на русском
 * @prop hint     пояснение на русском
 * @prop note     продолжение пояснения об ответственных, на русском; пусто — нет
 * @prop problems что будет мешать планам отмеченных вагонов, если сохранить, — по вагонам, те же фразы, что у вагона
 *                в строке (wagonNotes): панель проблем внизу
 * @prop wagonNotes проблемы вагонов списка: ссылка «Проблемы» в строке вагона (COUPLING_PANEL) показывает в той же
 *                  панели проблемы этого вагона; «Показать проблемы для всех отмеченных» — снова проблемы отмеченных вагонов;
 *                  «Расписание» открывает над панелью расписание вагона
 * @prop candidate     операция окна для таймлайна: сервер раскладывает её по полосам, как записанные планы
 * @prop scheduleWagons    вагоны расписания (отмеченные или все вагоны списка); пусто — расписание не показывается
 * @prop scheduleCandidate операция окна расписания: у отмеченных вагонов; null — без операции
 * @prop scheduleCandidateWagons вагоны с операцией окна в расписании (отмеченные)
 * @prop schedulePick      отметка вагонов в расписании: тот же выбор, что в списке
 * @prop wagonCandidates   операции окна отдельных вагонов списка (формирующие и основная): в расписании вагона
 * @prop scheduleWagonCandidates операции окна отдельных вагонов в расписании списка (у отмеченных)
 * @prop side              расписание вагона и панель проблем — справа от списка, в рамке, не уже 25rem, ширину меняет
 *                         разделитель слева от панели; панель не закрывается: без выбранного вагона — проблемы
 *                         отмеченных вагонов, без отмеченных — «Выберите вагон»; иначе — под списком
 * @prop focused           вагон, выделенный в списке: панель показывает его; null — проблемы отмеченных вагонов
 * @prop tripRoute         маршрут рейса окна: в расписании обведён рамкой цвета рейса; null — нет
 */
const props = withDefaults(
  defineProps<{
    title: string
    trainName: string
    okText: string
    hint: string
    note: string
    running: boolean
    error: ShownError | null
    problems: WagonNotes[]
    wagonNotes?: WagonNotes[]
    candidate?: TimelineCandidate | null
    /** время операции окна, ISO: выноска «Время операции» в расписании */
    operationAt?: string | null
    /** прибытие маршрута рейса на станцию операции, ISO: выноска «Время рейса на станции» в расписании */
    arrivalAt?: string | null | undefined
    scheduleWagons?: number[]
    scheduleCandidate?: TimelineCandidate | null
    scheduleCandidateWagons?: number[]
    schedulePick: TimelinePick
    wagonCandidates?: WagonCandidate[]
    scheduleWagonCandidates?: WagonCandidate[]
    side?: boolean
    focused?: number | null
    tripRoute?: number | null
    back: () => void
  }>(),
  {
    wagonNotes: () => [],
    wagonCandidates: () => [],
    scheduleWagonCandidates: () => [],
    side: false,
    focused: null,
    tripRoute: null,
    candidate: null,
    operationAt: null,
    arrivalAt: null,
    scheduleWagons: () => [],
    scheduleCandidate: null,
    scheduleCandidateWagons: () => [],
  },
)

// вид списка: «Вагоны» - выбор вагонов, «Расписание» - таймлайн; переключатель стоит в заголовке списка экрана (слот)
const view = reactive<{ mode: 'wagons' | 'schedule'; modes: ChoiceItem[] }>({
  mode: 'wagons',
  modes: [
    { id: 'wagons', text: 'Вагоны' },
    { id: 'schedule', text: 'Расписание' },
  ],
})
const emit = defineEmits<{ ok: []; 'update:focused': [wagon: null] }>()

/**
 * Панель проблем внизу: all — проблемы отмеченных вагонов (problems), wagon — проблемы вагона списка; closed —
 * закрыта крестиком: снова открывают ссылка «Проблемы» и новые проблемы отмеченных.
 */
const panel = reactive<{ kind: 'all' | 'wagon'; wagon: number; closed: boolean }>({
  kind: 'all',
  wagon: 0,
  closed: false,
})
/** Вагон, чьё расписание открыто над панелью проблем; null — закрыто. Панель при этом — проблемы этого вагона. */
const schedule = ref<number | null>(null)
/** Все отмеченные вагоны, и без проблем — «Проблем нет»; панель открыта, если проблемы есть хоть у одного. */
const pickedGroups = computed(() => props.problems)
/** У вагона есть блокеры или предупреждения. */
function hasNotes(g: WagonNotes): boolean {
  return g.notes.length > 0 || (g.blockers?.length ?? 0) > 0
}
const panelShown = computed(
  () => props.side || (!panel.closed && (panel.kind !== 'all' || pickedGroups.value.some(hasNotes))),
)
/** Расписание вагона или панель проблем открыты; правая панель — всегда. */
const asideShown = computed(() => view.mode === 'wagons' && (props.side || schedule.value !== null || panelShown.value))
/** Правая панель пуста: вагон не выделен и вагоны не отмечены. */
const nothingChosen = computed(() => props.side && panel.kind === 'all' && pickedGroups.value.length === 0)

const main = useTemplateRef<HTMLElement>('main')
const aside = useTemplateRef<HTMLElement>('aside')
const { asideWidth, startResize } = useAsideResize(main, aside)

// выделенный в списке вагон — в панели; выделение снято — снова отмеченные вагоны
watch(
  () => props.focused,
  (wagon) => {
    if (wagon === null) showAll()
    else {
      // открытое расписание переходит к выделенному вагону
      if (schedule.value !== null) schedule.value = wagon
      Object.assign(panel, { kind: 'wagon', wagon, closed: false })
    }
  },
)
// новые проблемы отмеченных (другие вагоны или другое число фраз) снова открывают закрытую панель
watch(
  () => pickedGroups.value.map((g) => `${g.wagon}:${g.notes.length}:${g.blockers?.length ?? 0}`).join(),
  () => {
    if (panel.kind === 'all') panel.closed = false
  },
)

/** Крестик расписания: закрыть расписание и панель проблем. */
function closeAll() {
  schedule.value = null
  closePanel()
}

function closePanel() {
  // правая панель не закрывается: крестик возвращает к отмеченным вагонам
  if (!props.side) panel.closed = true
  panel.kind = 'all'
}
/** Расписание вагона над панелью: панель — проблемы этого вагона. */
function showSchedule(wagon: number) {
  Object.assign(panel, { kind: 'wagon', wagon, closed: false })
  schedule.value = wagon
}
/** Снова все отмеченные вагоны: расписание одного вагона закрывается. */
function showAll() {
  panel.kind = 'all'
  schedule.value = null
}
/** «Показать проблемы для всех отмеченных»: снова все отмеченные вагоны, выбор строки в списке снимается. */
function unfocus() {
  showAll()
  emit('update:focused', null)
}
/** Вагон отмечен: он среди проблем отмеченных вагонов. */
function isPicked(wagon: number): boolean {
  return props.problems.some((g) => g.wagon === wagon)
}
/** Заголовок панели проблем справа: выделенный, но не отмеченный вагон — проблемы, которые будут, если его отметить. */
/**
 * Вид панели шагов: данных шага не хватает у отмеченного вагона — блокер; у неотмеченного — предупреждение; иначе —
 * пояснение.
 */
const stepsKind = computed(() => {
  const unset = stepGroups.value.filter((g) => g.stepsUnset)
  if (unset.some((g) => isPicked(g.wagon))) return 'error'
  return unset.length > 0 ? 'warning' : 'info'
})
/** Заголовок панели шагов: у неотмеченного выделенного вагона — «Потребуются предварительные шаги». */
const stepsTitle = computed(() =>
  panel.kind === 'wagon' && !isPicked(panel.wagon) ? t('Потребуются предварительные шаги') : t('Предварительные шаги'),
)
const problemsTitle = computed(() =>
  panel.kind === 'wagon' && !isPicked(panel.wagon)
    ? t('Потенциальный конфликт планов')
    : t('Конфликт планов после операции'),
)
/**
 * Строка шага или проблемы: под «Вагон N:» — с отступом; у одного вагона справа (без номера) — от начала заголовка
 * панели, межстрочный интервал меньше.
 */
const lineClass = computed(() =>
  props.side
    ? ['coupling-frame__line', 'coupling-frame__cap', panel.kind === 'all' ? 'q-pl-md' : '']
    : ['q-pl-md', 'coupling-frame__cap'],
)
/** Строка проблемы справа: небольшой отступ после каждой. */
const problemClass = computed(() => (props.side ? 'coupling-frame__problem' : ''))
/** Расписание над панелями: side — всегда у вагона панели (выделенного в списке); иначе — открытое пользователем. */
const shownSchedule = computed(() => (props.side ? (panel.kind === 'wagon' ? panel.wagon : null) : schedule.value))
/** Вагоны панели с предварительными шагами: для панели шагов. */
/** Выделенный вагон уже в составе маршрута рейса окна: подробности для панели; иначе null. */
const inTrainGroup = computed(() =>
  panel.kind === 'wagon' ? (panelGroups.value.find((g) => (g.inTrain?.length ?? 0) > 0) ?? null) : null,
)
const stepGroups = computed(() => panelGroups.value.filter((g) => (g.steps?.length ?? 0) > 0))
/** Вагоны панели: отмеченные или один вагон списка. */
const panelGroups = computed(() =>
  panel.kind === 'all' ? pickedGroups.value : props.wagonNotes.filter((g) => g.wagon === panel.wagon),
)
/** Вагоны панели конфликтов: side — только с конфликтами планов; иначе — все вагоны панели. */
const conflictGroups = computed(() =>
  props.side ? panelGroups.value.filter((g) => g.notes.length > 0) : panelGroups.value,
)
/** Вагоны панели с блокерами: панель «Невозможно выполнить». */
const blockerGroups = computed(() => panelGroups.value.filter((g) => (g.blockers?.length ?? 0) > 0))
provide(COUPLING_PANEL, {
  has: (wagon) => props.wagonNotes.some((g) => g.wagon === wagon && hasNotes(g)),
  // показ расписания не меняется: открыто — теперь это расписание выбранного вагона
  show: (wagon) => {
    if (schedule.value !== null) schedule.value = wagon
    Object.assign(panel, { kind: 'wagon', wagon, closed: false })
  },
})

// ошибку убрал пользователь; новая ошибка показывается снова
const dismissed = ref(false)
watch(
  () => props.error,
  () => (dismissed.value = false),
)
const shown = computed(() => (dismissed.value ? null : props.error))
function dismiss() {
  if (props.error) dismissed.value = true
}
provide(DIALOG_EDIT, dismiss)

function onOk() {
  if (props.running) return
  // та же ошибка после повторного нажатия показывается снова
  dismissed.value = false
  emit('ok')
}
</script>

<style scoped lang="scss">
.coupling-frame {
  flex: 1;
  min-height: 0;
}

.coupling-frame__main {
  flex: 1;
  min-height: 0;
}

.coupling-frame__body {
  flex: 1;
  min-width: 0;
  min-height: 0;
}

.coupling-frame__aside {
  flex: none;
}

// ссылки панели поверх её содержимого в правом верхнем углу, на фоне панели
.coupling-frame__panel-actions {
  position: absolute;
  top: 0.6rem;
  right: 0.6rem;
  z-index: 1;
  padding-left: 0.4rem;
  background: $zs-warning-bg;
}

// разделитель занимает весь промежуток между списком и правой панелью, при наведении закрашен целиком
.coupling-frame__splitter {
  flex: none;
  width: 1rem;
  margin-left: 0;
  cursor: col-resize;
  touch-action: none;

  &:hover,
  &:active {
    background: $zs-splitter-hover-bg;
  }
}

// справа от списка: в рамке, ширина — от разделителя (asideWidth), не уже 25rem, на всю высоту, своя прокрутка
.coupling-frame__aside--side {
  min-width: 25rem;
  margin-left: 0;
  border: $zs-gray-border;
  border-radius: 0.3rem;
  min-height: 0;
  overflow-y: auto;

  .coupling-frame__panel {
    max-height: none;
  }
}

.coupling-frame__blocker {
  color: $zs-error-fg;
}

.coupling-frame__fields {
  flex: none;
  width: 18rem;
  min-height: 0;
  overflow-y: auto;
}

.coupling-frame__list {
  min-width: 0;
  min-height: 0;
}

.coupling-frame__schedule {
  flex: 1;
}

// панель проблем внизу — как прежний список проблем: фон предупреждения, своя прокрутка; расписание — без фона
// предварительные шаги — информационная панель (InfoPanel)
.coupling-frame__steps {
  flex: none;
}

// строки шагов и проблем справа: межстрочный интервал меньше, чем у InfoPanel
.coupling-frame__line {
  line-height: 1.4;
}

// после каждой проблемы — небольшой отступ, как между вагонами
.coupling-frame__problem + .coupling-frame__problem {
  margin-top: 0.4rem;
}

// панель проблем справа — InfoPanel-предупреждение; плавающие ссылки — от её угла
.coupling-frame__problems {
  position: relative;
  flex: none;
}

.coupling-frame__spacer {
  flex: 1 0 0;
}

.coupling-frame__panel {
  position: relative;
  flex: none;
  max-height: 40vh;
  overflow-y: auto;
  border-radius: 0.3rem;
  background: $zs-warning-bg;
  font-size: 0.9rem;
}

// расписание вагона над панелью проблем — по высоте содержимого
.coupling-frame__schedule-box {
  flex: none;
  position: relative;
  font-size: 0.9rem;
}

// «Скрыть расписание» — поверх расписания в правом верхнем углу, строку не занимает
.coupling-frame__schedule-hide {
  position: absolute;
  top: 0.8rem;
  right: 0.8rem;
  z-index: 1;
  padding: 0 0.2rem;
  background: $zs-bg-panel;
}

.coupling-frame__chevron {
  color: $zs-text-muted;
  font-size: 1.2rem;
  cursor: pointer;
}

.coupling-frame__picked + .coupling-frame__picked {
  margin-top: 0.4rem;
}

.coupling-frame__panel-title {
  font-weight: 600;
}

.coupling-frame__empty {
  color: $zs-text-muted;
}

.coupling-frame__close {
  border: 0;
  background: none;
  color: $zs-text-muted;
  font-size: 0.8rem;
  line-height: 1;
  cursor: pointer;
}

// таймлайн по высоте содержимого, без прокрутки: список над ним занимает остальное место
.coupling-frame__timeline {
  flex: none;

  // сам таймлайн не сжимается и по вертикали не прокручивается
  :deep(.wt-panel__view) {
    flex: none;
  }

  :deep(.wt) {
    overflow-y: hidden;
  }
}

// на экране уже 1300px колонка полей уже на 20%, как правая панель
@media (max-width: 1299px) {
  .coupling-frame__fields {
    width: 14.4rem;
  }
}

// причины, проблемы и шаги - каждая строка с большой буквы
.coupling-frame__cap::first-letter {
  text-transform: uppercase;
}
</style>
