<template>
  <CellMomentWagon :row="row as never" :value="value" :column="column as never" />
  <CellTransferProperty :row="row" class="q-mt-xs" />
</template>

<script setup lang="ts">
import type { TransferWagon } from '@/api/transfers'
import type { CellProps } from '@/shared/components/table/types'
import CellMomentWagon from '../../trains/cells/CellMomentWagon.vue'
import CellTransferProperty from './CellTransferProperty.vue'

/** «Вагон» при оформлении передачи: номер, тип и модель, под ними — «с имуществом / без имущества». */
defineProps<CellProps<TransferWagon>>()
</script>
