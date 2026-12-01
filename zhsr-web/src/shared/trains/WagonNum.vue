<template>
  <!-- клик не доходит до строки таблицы: в списке выбора вагонов он снял бы отметку -->
  <span class="wagon-num row inline no-wrap items-center" @click.stop @dblclick.stop @keydown.space.stop>
    <!-- мышь по крестику поля не уводит из поля фокус: ввод не завершается -->
    <span
      v-if="editing"
      @mousedown="keepFocus"
      @focusout="commit"
      @keydown.enter.stop.prevent="commit"
      @keydown.esc="cancel"
    >
      <TextInput ref="field" v-model="draft" mono inputmode="numeric" width="4.5rem" />
    </span>
    <template v-else>
      <button
        type="button"
        class="wagon-num__value zs-mono zs-focusable text-weight-bold q-pa-none"
        :class="{ 'wagon-num__value--bad': !!bad }"
        :title="t('Изменить номер в поезде')"
        @click="start"
      >
        {{ num }}
      </button>
      <q-btn
        flat
        dense
        round
        size="sm"
        color="primary"
        icon="edit"
        :title="t('Изменить номер в поезде')"
        :aria-label="t('Изменить номер в поезде')"
        @click="start"
      />
    </template>
  </span>
</template>

<script setup lang="ts">
import { nextTick, ref, useTemplateRef } from 'vue'

import { t } from '@/boot/i18n'
import TextInput from '@/shared/components/form/TextInput.vue'
import { parseNum } from './wagonNums'

/**
 * Номер вагона в поезде с карандашом: по клику на номер или на карандаш — поле ввода; Enter или уход из поля применяет, Escape отменяет.
 * Событие change — введённый номер; стёртый — null: вызывающий даёт номер по порядку. Не число — номер не меняется.
 * bad — номер занят (выделяется).
 */
const props = withDefaults(defineProps<{ num: number; bad?: boolean }>(), { bad: false })
const emit = defineEmits<{ change: [num: number | null] }>()

const editing = ref(false)
const draft = ref('')
const field = useTemplateRef<InstanceType<typeof TextInput>>('field')

async function start() {
  draft.value = String(props.num)
  editing.value = true
  await nextTick()
  field.value?.focus()
}

function keepFocus(e: MouseEvent) {
  if (!(e.target instanceof HTMLInputElement)) e.preventDefault()
}

function commit() {
  if (!editing.value) return
  editing.value = false
  const value = parseNum(draft.value)
  if (value !== undefined && value !== props.num) emit('change', value)
}

/** Escape только отменяет ввод и дальше не уходит: не закрывает диалог. */
function cancel(e: KeyboardEvent) {
  e.stopPropagation()
  editing.value = false
}
</script>

<style scoped lang="scss">
.wagon-num__value {
  min-width: 1.5rem;
  border: 0;
  background: none;
  color: inherit;
  font-size: inherit;
  text-align: center;
  cursor: pointer;

  &--bad {
    color: $zs-error-fg;
  }
}
</style>
