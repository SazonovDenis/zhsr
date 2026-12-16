<template>
  <DesktopFrame :back="back">
    <template #header>
      <h1 class="desktop-frame__title">{{ t(title) }} – {{ trainName }}</h1>
    </template>

    <!-- ввод убирает ошибку -->
    <div class="coupling-frame column no-wrap" @input="dismiss">
      <!-- слева направо: поля, вагоны, ответственные -->
      <div class="coupling-frame__body row no-wrap q-gutter-x-md">
        <!-- поля с отступом от краёв: прокручиваемая колонка не обрезает рамку поля в фокусе -->
        <div class="coupling-frame__fields q-px-xs"><slot name="fields" /></div>
        <div class="coupling-frame__list col column no-wrap">
          <slot :view="view" />
          <!-- вагон, выделенный в списке: таймлайн под списком вместо предупреждений -->
          <WagonTimelinePanel
            v-if="view.mode === 'wagons' && timelineWagons.length > 0"
            :query="{ wagons: timelineWagons, candidate }"
            class="coupling-frame__timeline q-mt-sm"
          />
          <!-- расписание: таймлайн отмеченных вагонов с операцией окна или, пока никто не отмечен, всех вагонов списка -->
          <WagonTimelinePanel
            v-else-if="view.mode === 'schedule' && scheduleWagons.length > 0"
            :query="{ wagons: scheduleWagons, candidate: scheduleCandidate, candidateWagons: scheduleCandidateWagons }"
            :wagon-pick="schedulePick"
            period
            class="coupling-frame__schedule"
          />
        </div>
        <slot name="right" />
      </div>
      <WagonProblemList
        v-if="view.mode === 'wagons' && timelineWagons.length === 0 && problems.length > 0"
        :rows="problems"
        class="q-mt-sm"
      />
      <ErrorBox v-if="shown" :error="shown" closable class="q-mt-sm" @close="dismiss" />
      <!-- кнопки общие для всего экрана — в правом нижнем углу -->
      <div class="row items-center no-wrap q-gutter-x-md q-mt-md">
        <div class="coupling-frame__hint zs-hint col">{{ t(hint) }} {{ note ? t(note) : '' }}</div>
        <q-btn unelevated outline no-caps color="primary" class="zs-soft-border" :label="t('Отмена')" @click="back" />
        <q-btn unelevated no-caps color="primary" :label="t(okText)" :loading="running" @click="onOk" />
      </div>
    </div>
  </DesktopFrame>
</template>

<script setup lang="ts">
import { computed, provide, reactive, ref, watch } from 'vue'

import type { TimelineCandidate } from '@/api/timeline'
import type { PlanProblem } from '@/api/trains'
import { t } from '@/boot/i18n'
import type { ChoiceItem } from '@/shared/components/choice/choice'
import { DIALOG_EDIT } from '@/shared/components/dialog/dialogEdit'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import type { ShownError } from '@/shared/errors'
import WagonProblemList from '@/shared/trains/WagonProblemList.vue'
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
 * @prop trainName обозначение поезда: в заголовке после тире
 * @prop okText   текст кнопки основного действия на русском
 * @prop hint     пояснение на русском
 * @prop note     продолжение пояснения об ответственных, на русском; пусто — нет
 * @prop problems что будет мешать планам отмеченных вагонов; пока отмечены вагоны, вместо них показан таймлайн
 * @prop timelineWagons вагон, выделенный строкой (id), для таймлайна; пусто — таймлайна нет, показаны предупреждения
 * @prop candidate     операция окна для таймлайна: сервер раскладывает её по полосам, как записанные планы
 * @prop scheduleWagons    вагоны расписания (отмеченные или все вагоны списка); пусто — расписание не показывается
 * @prop scheduleCandidate операция окна расписания: у отмеченных вагонов; null — без операции
 * @prop scheduleCandidateWagons вагоны с операцией окна в расписании (отмеченные)
 * @prop schedulePick      отметка вагонов в расписании: тот же выбор, что в списке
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
    problems: PlanProblem[]
    timelineWagons?: number[]
    candidate?: TimelineCandidate | null
    scheduleWagons?: number[]
    scheduleCandidate?: TimelineCandidate | null
    scheduleCandidateWagons?: number[]
    schedulePick: TimelinePick
    back: () => void
  }>(),
  { timelineWagons: () => [], candidate: null, scheduleWagons: () => [], scheduleCandidate: null, scheduleCandidateWagons: () => [] },
)

// вид списка: «Вагоны» - выбор вагонов, «Расписание» - таймлайн; переключатель стоит в заголовке списка экрана (слот)
const view = reactive<{ mode: 'wagons' | 'schedule'; modes: ChoiceItem[] }>({
  mode: 'wagons',
  modes: [
    { id: 'wagons', text: 'Вагоны' },
    { id: 'schedule', text: 'Расписание' },
  ],
})
const emit = defineEmits<{ ok: [] }>()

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

.coupling-frame__body {
  flex: 1;
  min-height: 0;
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
</style>
