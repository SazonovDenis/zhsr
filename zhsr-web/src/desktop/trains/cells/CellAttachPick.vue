<template>
  <!-- галочка, под ней номер в поезде -->
  <div class="column items-center no-wrap">
    <!-- невыполнимый (блокеры) — замок вместо галочки, причина — подсказкой; уже в составе — галочка стоит, недоступна -->
    <q-icon v-if="locked" name="lock" size="1.2rem" class="cell-attach-pick__lock" :title="lockTitle" />
    <q-checkbox
      v-else
      :model-value="pick.isPicked(row) || !!fit.busy"
      :color="fit.busy ? 'grey-6' : undefined"
      :disable="!!fit.block && !pick.isPicked(row)"
      :title="fit.block || undefined"
      dense
      @update:model-value="pick.toggle(row)"
    />
    <div class="cell-attach-pick__num">
      <!-- номер задаётся диалогом «Нумерация в поезде» (ссылка внизу окна); занятый — красным -->
      <span
        v-if="num !== undefined"
        class="cell-attach-pick__value zs-mono"
        :class="{ 'cell-attach-pick__value--bad': pick.isBusyNum(row) }"
      >
        {{ num }}
      </span>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, inject } from 'vue'

import type { WagonRow } from '@/api/wagons'
import type { CellProps } from '@/shared/components/table/types'
import { phraseText, upperFirst } from '@/shared/trains/phrase'
import { ATTACH_PICK } from '../attachPick'

/**
 * Первая колонка экрана «Прицепить вагоны», без заголовка: отметка выбора, под ней номер в поезде (у отмеченного —
 * задаётся диалогом «Нумерация в поезде», AttachNumsDialog, по ссылке под ответственными). Вагон, прицепку которого
 * невозможно выполнить (блокеры), — замок вместо отметки (отмеченный остаётся с отметкой, её можно снять); вагон уже в составе — отметка стоит и недоступна, «Уже в
 * составе маршрута» — в колонке «Выполнимость». Предварительные шаги и конфликты планов — в колонке «Выполнимость»
 * (CellAttachFeasibility).
 */
const props = defineProps<CellProps<WagonRow>>()

const pick = inject(ATTACH_PICK)!
const fit = computed(() => pick.fit(props.row))
const locked = computed(() => !pick.isPicked(props.row) && !fit.value.busy && fit.value.locks.length > 0)
const lockTitle = computed(() => fit.value.locks.map((b) => upperFirst(phraseText(b))).join('\n'))
const num = computed(() => pick.numOf(props.row))
</script>

<style scoped lang="scss">
// место под номер: галочки и номера всех строк стоят ровно
.cell-attach-pick__num {
  flex: none;
  min-height: 1.2rem;
}

.cell-attach-pick__lock {
  color: $zs-text-muted;
}

.cell-attach-pick__value {
  font-weight: 700;
}

.cell-attach-pick__value--bad {
  color: $zs-error-fg;
}
</style>
