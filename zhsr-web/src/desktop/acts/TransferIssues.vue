<template>
  <!-- выбран один вагон, а отмечено больше — вернуться к проблемам отмеченных: выбор строки в списке снимается -->
  <SoftLink
    v-if="focused !== null && picked.size > 1"
    text="Показать проблемы для всех отмеченных ({n})"
    :params="{ n: picked.size }"
    class="q-mt-sm self-end"
    @click="focused = null"
  />
  <!-- конфликты планов и блокеры: выбранного вагона или, пока он не выбран, всех отмеченных -->
  <InfoPanel v-if="conflicts.length > 0" kind="warning" corner :subtitle="t(title)" class="transfer-issues q-mt-sm">
    <div v-for="g in conflicts" :key="g.wagon" class="transfer-issues__wagon">
      <div v-if="focused === null" class="row items-center no-wrap">
        <PhraseView :phrase="{ key: 'Вагон {n}:', params: { n: { bold: g.number } } }" />
        <SoftLink text="Расписание вагона" class="q-ml-sm" @click="focused = g.wagon" />
      </div>
      <div v-for="(line, i) in g.notes" :key="i" class="transfer-issues__line" :class="{ 'q-pl-md': focused === null }">
        <PhraseView :phrase="line" />
      </div>
    </div>
  </InfoPanel>
  <InfoPanel
    v-if="blocked.length > 0"
    kind="error"
    corner
    :subtitle="t('Невозможно выполнить')"
    class="transfer-issues q-mt-sm"
  >
    <div v-for="g in blocked" :key="g.wagon" class="transfer-issues__wagon">
      <PhraseView v-if="focused === null" :phrase="{ key: 'Вагон {n}:', params: { n: { bold: g.number } } }" />
      <div
        v-for="(line, i) in g.blockers"
        :key="i"
        class="transfer-issues__line"
        :class="{ 'q-pl-md': focused === null }"
      >
        <PhraseView :phrase="line" />
      </div>
    </div>
  </InfoPanel>
</template>

<script setup lang="ts">
import { computed } from 'vue'

import { t } from '@/boot/i18n'
import SoftLink from '@/shared/components/form/SoftLink.vue'
import InfoPanel from '@/shared/components/InfoPanel.vue'
import PhraseView from '@/shared/trains/PhraseView.vue'
import type { WagonNotes } from '../trains/couplingPanel'

/**
 * Проблемы вагонов передачи в панели справа — вид и заголовки как в прицепке (CouplingFrame): конфликты планов —
 * предупреждением, блокеры — красным. Нет ни тех, ни других — ничего.
 *
 * @prop notes  блокеры и конфликты вагонов списка
 * @prop picked отмеченные вагоны — id
 * @prop conflictsTitle свой заголовок панели конфликтов, на русском
 * @model focused вагон, выбранный в списке; null — показываются все отмеченные
 */
const props = defineProps<{ notes: WagonNotes[]; picked: Set<number>; conflictsTitle?: string | undefined }>()
const focused = defineModel<number | null>('focused', { required: true })

const groups = computed(() =>
  props.notes.filter((g) => (focused.value === null ? props.picked.has(g.wagon) : g.wagon === focused.value)),
)
const conflicts = computed(() => groups.value.filter((g) => g.notes.length > 0))
const blocked = computed(() => groups.value.filter((g) => (g.blockers?.length ?? 0) > 0))
/** У выбранного, но не отмеченного вагона — проблемы, которые будут, если его отметить. */
const title = computed(() =>
  props.conflictsTitle
    ? props.conflictsTitle
    : focused.value !== null && !props.picked.has(focused.value)
      ? 'Потенциальный конфликт планов'
      : 'Конфликт планов после операции',
)
</script>

<style scoped lang="scss">
.transfer-issues {
  flex: none;
}

.transfer-issues__wagon + .transfer-issues__wagon,
.transfer-issues__line + .transfer-issues__line {
  margin-top: 0.4rem;
}

.transfer-issues__line {
  line-height: 1.4;

  &::first-letter {
    text-transform: uppercase;
  }
}
</style>
