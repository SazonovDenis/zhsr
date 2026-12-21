<template>
  <div class="column q-gutter-y-xs">
    <MomentPlanItem
      v-for="c in row.plans"
      :key="changeKey(c)"
      :change="c"
      :selected="changeKey(c) === row.selectedPlan"
      :selected-trip="row.selectedTrip"
      @select="plans.select(changeKey(c))"
      @trip="plans.pickTrip($event)"
    />
  </div>
</template>

<script setup lang="ts">
import { inject } from 'vue'

import type { CompositionChange, CompositionWagon } from '@/api/composition'
import type { CellProps } from '@/shared/components/table/types'
import { changeKey } from '@/shared/trains/trainJournal'
import MomentPlanItem from '../MomentPlanItem.vue'
import { MOMENT_PLANS } from '../tripMoment'

/**
 * Ожидающие планы вагона после момента состава (MomentPlanItem). Основания и примечания планов — в панели поезда у
 * выделенного вагона.
 */
defineProps<
  CellProps<CompositionWagon & { plans: CompositionChange[]; selectedPlan: string | null; selectedTrip: number | null }>
>()

const plans = inject(MOMENT_PLANS)!
</script>
