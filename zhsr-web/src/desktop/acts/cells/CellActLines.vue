<template>
  <div class="cell-act-lines">
    <div v-for="(line, i) in lines" :key="i" :class="{ 'cell-act-lines__time': timeMuted && i === lines.length - 1 }">
      <!-- стрелка в конце строки — значком, по центру высоты строки -->
      <span v-if="line.endsWith(' →')" class="cell-act-lines__arrowed">
        <span>{{ line.slice(0, -2) }}</span>
        <q-icon name="arrow_forward" />
      </span>
      <template v-else>{{ line }}</template>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'

import type { Transfer } from '@/api/transfers'
import type { CellProps } from '@/shared/components/table/types'

/**
 * Ячейка таблицы актов в две строки: column.format возвращает строки через перевод строки. Строка, оканчивающаяся
 * на « →», показывает стрелку значком. Если строк больше одной и первая не с такой стрелкой («кто» и время), последняя
 * строка — время — бледнее. Каждая строка не переносится.
 */
const props = defineProps<CellProps<Transfer>>()

const lines = computed(() => (props.column.format?.(props.value as never, props.row) ?? '').split('\n'))

// «кто» и под ним время: время бледнее; у «откуда → куда» вторая строка — тоже название, цвет не меняется
const timeMuted = computed(() => lines.value.length > 1 && !lines.value[0]!.endsWith(' →'))
</script>

<style scoped lang="scss">
.cell-act-lines {
  white-space: nowrap;
}

.cell-act-lines__time {
  color: $zs-text-muted;
}

.cell-act-lines__arrowed {
  display: inline-flex;
  align-items: center;
  gap: 0.3rem;
}
</style>
