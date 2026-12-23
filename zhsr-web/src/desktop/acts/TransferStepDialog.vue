<template>
  <DialogFrame v-model:show="show" width="calc(100vw - 6rem)" min-height="calc(100vh - 3rem)" :actions="actions">
    <!-- откуда и куда — видами расположений, как в заголовке страницы передачи -->
    <template #title>
      {{ t('Передача вагонов перед запланированной прицепкой')
      }}<template v-if="view?.title.kinds"
        >:
        <span class="transfer-step__kinds"
          >{{ view.title.kinds[0] }} <q-icon name="arrow_forward" /> {{ view.title.kinds[1] }}</span
        ></template
      >
    </template>

    <!-- причина недоступности — у «Отмена», кто кому сдаёт — справа, перед основной кнопкой -->
    <template #actions-left>
      <div class="col row no-wrap items-center q-gutter-x-md">
        <div class="transfer-step__reason col">{{ view?.okHint }}</div>
        <TransferModeNote v-if="view?.footerNote" v-bind="view.footerNote" />
      </div>
    </template>

    <TransferView ref="view" :step="step" class="transfer-step__view" />
  </DialogFrame>
</template>

<script setup lang="ts">
import { computed, useTemplateRef } from 'vue'

import { t } from '@/boot/i18n'
import DialogFrame from '@/shared/components/dialog/DialogFrame.vue'
import type { DialogAction } from '@/shared/components/dialog/types'
import type { TransferStep, TransferStepValue } from './transferStep'
import TransferModeNote from './TransferModeNote.vue'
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
// стрелка в заголовке — по центру высоты строки, а не на базовой линии
.transfer-step__kinds {
  display: inline-flex;
  align-items: center;
  gap: 0.3em;
}

// как причина в подвале DialogFrame
.transfer-step__reason {
  min-width: 12rem;
  color: $zs-error-fg;
  font-size: 0.8rem;
}

// содержимое передачи — на всю высоту диалога, прокручиваются его колонки, а не диалог
.transfer-step__view {
  flex: 1 1 0;
  height: auto;
}
</style>
