<template>
  <span>
    <b>{{ t('{n} вагонов', types.length) }}</b>
    <template v-if="typesText"> • {{ typesText }}</template>
  </span>
</template>

<script setup lang="ts">
import { computed } from 'vue'

import { t } from '@/boot/i18n'
import { dictManager } from '@/shared/dict/DictManager'

/**
 * Число вагонов состава и по типам: «7 вагонов • 2 Куп, 4 Плац, 1 СВ». types — тип каждого вагона (id справочника
 * WagonType) по порядку состава; типы — в порядке первого вагона типа, кратким названием без точки, а при full —
 * полным. Справочник WagonType готовит владелец.
 */
const props = withDefaults(defineProps<{ types: number[]; full?: boolean }>(), { full: false })

const typeName = (type: number) =>
  props.full
    ? dictManager.getValue('WagonType', type)
    : dictManager.getValue('WagonType', type, 'shortText').replace(/\.$/, '')

const typesText = computed(() => {
  const counts = new Map<number, number>()
  for (const type of props.types) counts.set(type, (counts.get(type) ?? 0) + 1)
  return [...counts].map(([type, n]) => `${n} ${typeName(type)}`).join(', ')
})
</script>
