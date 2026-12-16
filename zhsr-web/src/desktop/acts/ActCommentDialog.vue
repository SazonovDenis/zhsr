<template>
  <FormDialog
    v-model:show="show"
    min-height="sm"
    title="Основания, примечания"
    ok-text="Сохранить"
    :running="running"
    :error="error"
    @ok="save"
  >
    <FormField label="Основания, примечания">
      <NoteInput v-model="text" :rows="4" />
    </FormField>
  </FormDialog>
</template>

<script setup lang="ts">
import { ref } from 'vue'

import type { Transfer } from '@/api/transfers'
import { commentTransfer } from '@/api/transfers'
import FormDialog from '@/shared/components/dialog/FormDialog.vue'
import FormField from '@/shared/components/form/FormField.vue'
import NoteInput from '@/shared/components/form/NoteInput.vue'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'

/** Исправление оснований и примечаний акта передачи. Открывается через openDialog, результат — акт. */
const props = defineProps<{ actId: number; comment: string | null }>()

const show = defineModel<boolean>('show', { default: false })
const emit = defineEmits<{ done: [act: Transfer] }>()

const text = ref(props.comment ?? '')
const running = ref(false)
const error = ref<ShownError | null>(null)

async function save() {
  error.value = null
  running.value = true
  try {
    emit('done', await commentTransfer(props.actId, text.value))
  } catch (e) {
    error.value = shownError(e)
  } finally {
    running.value = false
  }
}
</script>
