<template>
  <WrapBullets
    :items="[dictManager.getValue('WagonModel', row.modelType), dictManager.getValue('WagonClass', row.wagonClass)].filter(Boolean)"
  />
</template>

<script setup lang="ts">
import type { WagonRow } from '@/api/wagons'
import type { CellProps } from '@/shared/components/table/types'
import WrapBullets from '@/shared/components/WrapBullets.vue'
import { dictManager } from '@/shared/dict/DictManager'

/** Список вагонов: модель и класс через буллит, который есть только между пунктами одной строки. */
defineProps<CellProps<WagonRow>>()
</script>
