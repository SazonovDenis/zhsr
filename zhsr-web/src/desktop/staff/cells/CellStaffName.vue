<template>
  <div>{{ row.fullName }}</div>
  <div v-if="row.login" class="zs-sub zs-mono">{{ row.login }}</div>
  <!-- логина нет: ниже серым — организация -->
  <div v-else-if="row.organization" class="zs-sub">{{ dictManager.getValue('Organization', row.organization) }}</div>
</template>

<script setup lang="ts">
import type { StaffRow } from '@/api/staff'
import { dictManager } from '@/shared/dict/DictManager'
import type { CellProps } from '@/shared/components/table/types'

/** ФИО сотрудника, под ним серым — логин (виден только администратору), а без логина — организация. */
defineProps<CellProps<StaffRow>>()
</script>
