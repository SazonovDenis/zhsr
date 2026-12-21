<template>
  <FormDialog
    v-model:show="show"
    min-height="sm"
    :title="t('Отмена акта № {n}', { n: number })"
    ok-text="Отменить акт"
    :running="running"
    :error="error"
    @ok="save"
  >
    <template v-if="problemRows.length > 0" #warnings>
      <WagonProblemList :rows="problemRows" title="После этого действия будут проблемы:" strip />
    </template>
    <div class="q-mb-sm">{{ t(effect) }}</div>
    <FormField label="Причина отмены">
      <NoteInput v-model="reason" :rows="4" />
    </FormField>
    <ErrorBox v-if="problemsError" :error="problemsError" />
  </FormDialog>
</template>

<script setup lang="ts">
import { onMounted, ref, shallowRef } from 'vue'

import { cancelTransfer } from '@/api/acts'
import type { PlanProblem } from '@/api/composition'
import { fetchTransferActionProblems } from '@/api/transfers'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import { loadProblems } from '@/shared/trains/useWagonProblems'
import WagonProblemList from '@/shared/trains/WagonProblemList.vue'
import { t } from '@/boot/i18n'
import FormDialog from '@/shared/components/dialog/FormDialog.vue'
import FormField from '@/shared/components/form/FormField.vue'
import NoteInput from '@/shared/components/form/NoteInput.vue'
import type { ShownError } from '@/shared/errors'
import { formError, shownError } from '@/shared/errors'

/**
 * Отмена передачи вагонов ids акта с причиной (Ф-АКТ-06): Система удаляет записи журналов вагонов, открытые передачей,
 * отработанный план снова ожидает. Предупреждения — что будет мешать планам вагонов после отмены.
 * Открывается через openDialog, результат — true.
 */
const props = defineProps<{ actId: number; number: string; ids: number[] }>()

const show = defineModel<boolean>('show', { default: false })
const emit = defineEmits<{ done: [cancelled: true] }>()

const effect = 'Принятые вагоны вернутся на прежнее расположение и к прежнему ответственному.'

const problemRows = shallowRef<PlanProblem[]>([])
const problemsError = ref<ShownError | null>(null)
onMounted(async () => {
  try {
    problemRows.value = await loadProblems(() => fetchTransferActionProblems(props.actId, props.ids, 'undo'))
  } catch (e) {
    problemsError.value = shownError(e)
  }
})

const reason = ref('')
const running = ref(false)
const error = ref<ShownError | null>(null)

async function save() {
  if (!reason.value.trim()) {
    error.value = formError(t('Укажите причину отмены'))
    return
  }
  error.value = null
  running.value = true
  try {
    await cancelTransfer(props.actId, props.ids, reason.value)
    emit('done', true)
  } catch (e) {
    error.value = shownError(e)
  } finally {
    running.value = false
  }
}
</script>
