<template>
  <div>
    {{
      row.roles
        .map((id) => dictManager.getValue('Role', id))
        .sort(compareText)
        .join(', ')
    }}
  </div>
  <div v-if="row.conductorCategory !== null" class="zs-sub">
    {{ dictManager.getValue('Category', row.conductorCategory) }}
  </div>
  <div v-if="row.lnpCategory !== null" class="zs-sub">
    {{ dictManager.getValue('Category', row.lnpCategory) }}
  </div>
</template>

<script setup lang="ts">
import type { StaffRow } from '@/api/staff'
import type { CellProps } from '@/shared/components/table/types'
import { compareText } from '@/shared/format'
import { dictManager } from '@/shared/dict/DictManager'

/** Роли сотрудника, под ними серым — категории проводника и ЛНП. */
defineProps<CellProps<StaffRow>>()
</script>
