<template>
  <!-- вагон уже в составе — это -->
  <div v-if="fit.busy" class="cell-attach-feasibility">{{ fit.busy }}</div>
  <!-- прицепку выполнить нельзя (замок) — предварительные шаги не нужны: их не показывать -->
  <div v-else-if="fit.locks.length > 0" class="cell-attach-feasibility">{{ t('Невозможно выполнить') }}</div>
  <div v-else-if="!fit.block" class="cell-attach-feasibility">
    <div v-for="n in needs" :key="n" class="cell-attach-feasibility__item">{{ t(n) }}</div>
    <div v-if="fit.notes.length > 0" class="cell-attach-feasibility__item">{{ t('Конфликт планов') }}</div>
  </div>
</template>

<script setup lang="ts">
import { computed, inject } from 'vue'

import { t } from '@/boot/i18n'
import type { WagonRow } from '@/api/wagons'
import type { CellProps } from '@/shared/components/table/types'
import { ATTACH_PICK } from '../attachPick'

/**
 * Колонка «Выполнимость» экрана «Прицепить вагоны»: у вагона, который уже в составе, — «Уже в составе маршрута»;
 * иначе предварительные шаги перед прицепкой коротко («Нужна отцепка», «Нужна передача», «Нужна отметка отцепки») и
 * «Конфликт планов», если прицепка помешает планам вагона; подробно — в панели справа (CouplingFrame).
 */
const props = defineProps<CellProps<WagonRow>>()

const pick = inject(ATTACH_PICK)!
const fit = computed(() => pick.fit(props.row))
const needs = computed(() => pick.planOf(props.row).needs)
</script>

<style scoped lang="scss">
// межстрочный интервал и отступ между строками — как в панелях проблем справа (CouplingFrame)
.cell-attach-feasibility {
  font-size: 0.8rem;
  line-height: 1.4;
}

.cell-attach-feasibility__item + .cell-attach-feasibility__item {
  margin-top: 0.4rem;
}
</style>
