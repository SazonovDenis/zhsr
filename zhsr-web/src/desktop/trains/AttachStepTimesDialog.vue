<template>
  <DialogFrame
    v-model:show="show"
    :title="t('Вагон {n}', { n: number })"
    width="auto"
    :actions="actions"
    :actions-state-text="stateText"
    :action-running="running"
    :error="error"
    @error-close="error = null"
  >
    <FormField label="Операция">
      <div class="attach-step-time__text">
        <PhraseView
          :phrase="{
            key: 'прицепка к {trip} в {time}',
            params: { trip: { bold: tripRoute }, time: { bold: formatDateTime(moment) } },
          }"
        />
      </div>
    </FormField>
    <FormField label="Предварительная операция">
      <div class="attach-step-time__text"><PhraseView :phrase="step.label" /></div>
    </FormField>
    <!-- календарь со временем — сразу раскрытым, без своей подписи -->
    <FormField :label="step.key === 'detach' ? 'Время отцепки' : 'Время передачи'">
      <DateCalendar v-model="draft" with-time :nullable="false" label="" />
    </FormField>
  </DialogFrame>
</template>

<script setup lang="ts">
import { date } from 'quasar'
import { computed, ref, watch } from 'vue'

import { t } from '@/boot/i18n'
import DialogFrame from '@/shared/components/dialog/DialogFrame.vue'
import type { DialogAction } from '@/shared/components/dialog/types'
import FormField from '@/shared/components/form/FormField.vue'
import DateCalendar from '@/shared/components/period/DateCalendar.vue'
import type { ShownError } from '@/shared/errors'
import { formError, shownError } from '@/shared/errors'
import { formatDateTime, isoDateTime } from '@/shared/format'
import { upperFirst } from '@/shared/trains/phrase'
import PhraseView from '@/shared/trains/PhraseView.vue'
import type { StepTime } from './attachSteps'
import { minuteBefore } from './attachSteps'

/**
 * Время предварительного шага вагона перед прицепкой («Указать время» или щелчок по времени шага): календарь со
 * временем сразу раскрыт; время — не позже прицепки, а отцепка — не позже передачи. «Применить»
 * проверяет время на сервере: выполнить нельзя — причина ошибкой в диалоге, диалог и время остаются. Результат —
 * событие done: время, ISO. Открывается через openDialog.
 */
const props = defineProps<{
  /** номер вагона */
  number: string
  /** маршрут рейса прицепки словами */
  tripRoute: string
  /** время прицепки, ISO */
  moment: string
  /** предварительный шаг с текущим временем */
  step: StepTime
  /** проверка времени (ISO) на сервере: почему с ним выполнить нельзя, переведённые тексты; пусто — можно */
  check: (time: string) => Promise<string[]>
}>()

const emit = defineEmits<{ done: [time: string] }>()

const show = defineModel<boolean>('show', { default: false })

const INPUT_FORMAT = 'YYYY-MM-DDTHH:mm'
/** Время, которое календарь показывает вначале: заданное, иначе — на минуту раньше следующей операции. */
function startTime(): string {
  if (props.step.time) return props.step.time
  const time = minuteBefore(props.step.max ?? props.moment)
  return props.step.min && Date.parse(time) < Date.parse(props.step.min) ? props.step.min : time
}
const draft = ref<string | null>(date.formatDate(startTime(), INPUT_FORMAT))

const stateText = computed(() => {
  if (!draft.value) return t('Укажите время шага')
  const at = Date.parse(isoDateTime(new Date(draft.value)))
  if (at > Date.parse(props.moment)) return t('Предварительный шаг должен быть не позже прицепки')
  if (props.step.max && at > Date.parse(props.step.max))
    return t('Отцепка должна быть не позже передачи: {time}', { time: formatDateTime(props.step.max) })
  if (props.step.min && at < Date.parse(props.step.min))
    return t('Передача должна быть не раньше отцепки: {time}', { time: formatDateTime(props.step.min) })
  return ''
})

const error = ref<ShownError | null>(null)
const running = ref<string | null>(null)
// новое время — ввод: убирает ошибку прежнего
watch(draft, () => (error.value = null))

async function apply() {
  const chosen = draft.value!
  const time = isoDateTime(new Date(chosen))
  error.value = null
  running.value = 'apply'
  try {
    const reasons = await props.check(time)
    // пока шла проверка, пользователь сменил время — её ответ уже не о нём
    if (draft.value !== chosen) return
    if (reasons.length > 0) error.value = formError(reasons.map(upperFirst).join('; '))
    else emit('done', time)
  } catch (e) {
    error.value = shownError(e)
  } finally {
    running.value = null
  }
}

const actions = computed<DialogAction[]>(() => [
  { title: 'Отмена', left: true },
  {
    name: 'apply',
    title: 'Применить',
    default: true,
    disabled: stateText.value !== '',
    exec: () => void apply(),
  },
])
</script>

<style scoped lang="scss">
.attach-step-time__text {
  max-width: 30rem;
}
</style>
