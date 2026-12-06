<template>
  <div class="cell-tags">
    <StatusBadge v-for="tag in tags" :key="tag" tone="neutral">{{ tag }}</StatusBadge>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'

import StatusBadge from '@/shared/components/StatusBadge.vue'
import type { CellProps } from '@/shared/components/table/types'

/**
 * Ячейка пометок (тегов) записи: значение — пометки через запятую; каждая пометка — серой плашкой без переноса,
 * плашки переносятся на следующую строку целиком.
 */
const props = defineProps<CellProps<object>>()

const tags = computed(() =>
  typeof props.value === 'string'
    ? props.value
        .split(',')
        .map((tag) => tag.trim())
        .filter(Boolean)
    : [],
)
</script>

<style scoped lang="scss">
.cell-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 0.2rem;
}
</style>
