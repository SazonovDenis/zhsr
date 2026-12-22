<template>
  <DialogFrame
    v-model:show="show"
    :title="t('Передача перед прицепкой')"
    width="calc(100vw - 6rem)"
    min-height="calc(100vh - 3rem)"
    :actions="actions"
    :actions-state-text="view?.okHint ?? ''"
  >
    <TransferView ref="view" :step="step" class="transfer-step__view" />
  </DialogFrame>
</template>

<script setup lang="ts">
import { computed, useTemplateRef } from 'vue'

import { t } from '@/boot/i18n'
import DialogFrame from '@/shared/components/dialog/DialogFrame.vue'
import type { DialogAction } from '@/shared/components/dialog/types'
import type { TransferStep, TransferStepValue } from './transferStep'
import TransferView from './TransferView.vue'

/**
 * Передача одного вагона фактом перед его прицепкой («Оформить передачу» в окне «Прицепить вагоны»): то же окно
 * передачи (TransferView), участок, откуда и куда заданы. Ничего не сохраняет: результат — событие done с введённым,
 * записывает его окно прицепки одной транзакцией со своими операциями. Открывается через openDialog.
 */
defineProps<{ step: TransferStep }>()

const emit = defineEmits<{ done: [value: TransferStepValue] }>()

const show = defineModel<boolean>('show', { default: false })

const view = useTemplateRef<InstanceType<typeof TransferView>>('view')

const actions = computed<DialogAction[]>(() => [
  { title: 'Отмена', left: true },
  {
    title: 'Применить',
    default: true,
    disabled: !view.value || view.value.okHint !== '',
    exec: () => {
      const value = view.value?.apply()
      if (value) emit('done', value)
    },
  },
])
</script>

<style scoped lang="scss">
// содержимое передачи — на всю высоту диалога, прокручиваются его колонки, а не диалог
.transfer-step__view {
  flex: 1 1 0;
  height: auto;
}
</style>
