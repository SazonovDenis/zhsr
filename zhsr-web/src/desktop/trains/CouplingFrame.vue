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
        <div class="coupling-frame__list col column no-wrap"><slot /></div>
        <div class="coupling-frame__right column no-wrap q-pl-md"><slot name="right" /></div>
      </div>
      <WagonProblemList v-if="problems.length > 0" :rows="problems" class="q-mt-sm" />
      <ErrorBox v-if="shown" :error="shown" closable class="q-mt-sm" @close="dismiss" />
      <!-- кнопки общие для всего экрана — в правом нижнем углу -->
      <div class="row items-center no-wrap q-gutter-x-md q-mt-md">
        <div class="coupling-frame__hint col">{{ t(hint) }} {{ note ? t(note) : '' }}</div>
        <q-btn unelevated outline no-caps color="primary" class="zs-soft-border" :label="t('Отмена')" @click="back" />
        <q-btn unelevated no-caps color="primary" :label="t(okText)" :loading="running" @click="onOk" />
      </div>
    </div>
  </DesktopFrame>
</template>

<script setup lang="ts">
import { computed, provide, ref, watch } from 'vue'

import type { PlanProblem } from '@/api/trains'
import { t } from '@/boot/i18n'
import { DIALOG_EDIT } from '@/shared/components/dialog/dialogEdit'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import type { ShownError } from '@/shared/errors'
import WagonProblemList from '@/shared/trains/WagonProblemList.vue'
import DesktopFrame from '../frame/DesktopFrame.vue'

/**
 * Оформление экранов «Прицепить вагоны» и «Отцепить вагоны», слева направо: поля столбиком (слот fields), список
 * вагонов (слот default), ответственные (слот right). Под всеми колонками — предупреждения, ошибка, пояснение и в
 * правом нижнем углу кнопки «Отмена» и основного действия. Ошибку, как в диалогах,
 * убирают крестик и реальный ввод: набор текста и смена значения контролом (DIALOG_EDIT).
 *
 * @prop title     заголовок на русском
 * @prop trainName обозначение поезда: в заголовке после тире
 * @prop okText   текст кнопки основного действия на русском
 * @prop hint     пояснение на русском
 * @prop note     продолжение пояснения об ответственных, на русском; пусто — нет
 * @prop problems что будет мешать планам отмеченных вагонов
 */
const props = defineProps<{
  title: string
  trainName: string
  okText: string
  hint: string
  note: string
  running: boolean
  error: ShownError | null
  problems: PlanProblem[]
  back: () => void
}>()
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

.coupling-frame__right {
  flex: none;
  width: 22rem;
  min-height: 0;
  overflow-y: auto;
  border-left: 0.0625rem solid $zs-border;
}

.coupling-frame__hint {
  color: $zs-text-muted;
  font-size: 0.8rem;
}

// на экране уже 1300px крайние колонки уже на 20%, как правая панель
@media (max-width: 1299px) {
  .coupling-frame__fields {
    width: 14.4rem;
  }

  .coupling-frame__right {
    width: 17.6rem;
  }
}
</style>
