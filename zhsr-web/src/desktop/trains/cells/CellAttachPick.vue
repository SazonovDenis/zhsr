<template>
  <!-- занятый в поезде — замок вместо галочки; чем занят — в колонке «Состояние на момент» -->
  <q-icon v-if="fit.busy" name="lock" size="1.2rem" class="cell-attach-pick cell-attach-pick__lock" :title="fit.busy" />
  <q-checkbox
    v-else
    class="cell-attach-pick"
    :model-value="pick.isPicked(row)"
    :disable="!!fit.block"
    :title="fit.block || undefined"
    dense
    @click.stop
    @update:model-value="pick.toggle(row)"
  />
</template>

<script setup lang="ts">
import { computed, inject } from 'vue'

import type { WagonRow } from '@/api/wagons'
import type { CellProps } from '@/shared/components/table/types'
import { ATTACH_PICK } from '../attachPick'

/**
 * Отметка выбора вагона на экране «Прицепить вагоны» — первой колонкой. Вагон, занятый в поезде, — замок вместо
 * отметки; не выбирается по другой причине — отметка серая, причина в ячейке «Вагон» (CellAttachWagon).
 */
const props = defineProps<CellProps<WagonRow>>()

const pick = inject(ATTACH_PICK)!
const fit = computed(() => pick.fit(props.row))
</script>

<style scoped lang="scss">
// явный отрицательный отступ справа: колонка «Вагон» стоит ближе к галочке
.cell-attach-pick {
  margin-right: -0.75rem;
}

.cell-attach-pick__lock {
  color: $zs-text-muted;
}
</style>
