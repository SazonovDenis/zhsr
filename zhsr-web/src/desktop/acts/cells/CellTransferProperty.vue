<template>
  <!-- передать нельзя (блокеры, при факте — ждёт приёма по другому акту) — замок вместо выбора, причина — подсказкой; у отмеченного выбор остаётся: его можно снять -->
  <q-icon
    v-if="value === null && lockTitle"
    name="lock"
    size="1.2rem"
    class="cell-transfer-property__lock"
    :title="lockTitle"
  />
  <CbSegment v-else single :model-value="value" :values="choices" @update:model-value="pick" />
</template>

<script setup lang="ts">
import { computed, inject } from 'vue'

import type { TransferWagon } from '@/api/transfers'
import { t } from '@/boot/i18n'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import type { ChoiceModel } from '@/shared/components/choice/choice'
import { phraseText, upperFirst } from '@/shared/trains/phrase'
import { TRANSFER_CHOICE } from '../transferChoice'

/**
 * Переключатель «с имуществом / без имущества» под данными вагона при оформлении передачи. Выбор значения отмечает
 * вагон, повторный клик по выбранному — снимает отметку. Неотмеченный вагон, который передать
 * невозможно (блокеры сервера; при факте — ждёт приёма по другому акту), — замок с причиной в подсказке.
 */
const props = defineProps<{ row: TransferWagon }>()

const choice = inject(TRANSFER_CHOICE)!

const choices = [
  { id: 'with', text: 'с имуществом' },
  { id: 'without', text: 'без имущества' },
]

const value = computed(() => {
  const v = choice.chosen.value[props.row.number]
  return v === undefined ? null : v ? 'with' : 'without'
})

const lockTitle = computed(() => {
  const blockers = choice.notesOf(props.row.id)?.blockers ?? []
  if (blockers.length) return blockers.map((b) => upperFirst(phraseText(b))).join('\n')
  // проверки сервера ещё нет («куда» не выбрано), а о приёме уже известно
  return props.row.pendingAct && !choice.plan
    ? upperFirst(t('ожидает приёма, акт № {n}', { n: props.row.pendingAct }))
    : ''
})

function pick(v: ChoiceModel) {
  choice.set(props.row.number, v === 'with' ? true : v === 'without' ? false : null)
}
</script>

<style scoped lang="scss">
.cell-transfer-property__lock {
  color: $zs-text-muted;
}
</style>
