<template>
  <DialogFrame
    v-model:show="show"
    :title="t('Вагон {n}', { n: number })"
    width="auto"
    :actions="actions"
    :actions-state-text="stateText"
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
import { computed, ref } from 'vue'

import { t } from '@/boot/i18n'
import DialogFrame from '@/shared/components/dialog/DialogFrame.vue'
import type { DialogAction } from '@/shared/components/dialog/types'
import FormField from '@/shared/components/form/FormField.vue'
import DateCalendar from '@/shared/components/period/DateCalendar.vue'
import { formatDateTime, isoDateTime } from '@/shared/format'
import PhraseView from '@/shared/trains/PhraseView.vue'
import type { StepTime } from './attachSteps'

/**
 * Время предварительного шага вагона перед прицепкой («Указать время» или щелчок по времени шага): календарь со
 * временем сразу раскрыт; время — не позже прицепки. У вагона такой шаг один: отцепка или передача. Результат —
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
}>()

const emit = defineEmits<{ done: [time: string] }>()

const show = defineModel<boolean>('show', { default: false })

const INPUT_FORMAT = 'YYYY-MM-DDTHH:mm'
const draft = ref<string | null>(date.formatDate(props.step.time ?? props.moment, INPUT_FORMAT))

const stateText = computed(() => {
  if (!draft.value) return t('Укажите время шага')
  if (Date.parse(isoDateTime(new Date(draft.value))) > Date.parse(props.moment))
    return t('Предварительный шаг должен быть не позже прицепки')
  return ''
})

const actions = computed<DialogAction[]>(() => [
  { title: 'Отмена', left: true },
  {
    title: 'Применить',
    default: true,
    disabled: stateText.value !== '',
    exec: () => emit('done', isoDateTime(new Date(draft.value!))),
  },
])
</script>

<style scoped lang="scss">
.attach-step-time__text {
  max-width: 30rem;
}
</style>
