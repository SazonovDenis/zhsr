<template>
  <!-- фраза переводится целиком (порядок слов — у переводчика), слово вида и номер — подстановками -->
  <i18n-t v-if="withNum" keypath="{phrase}, №{n}" tag="span" scope="global">
    <template #phrase><ChangePhrase :change="change" /></template>
    <template #n>{{ change.num }}</template>
  </i18n-t>
  <ChangePhrase v-else :change="change" />
</template>

<script setup lang="ts">
import { computed } from 'vue'

import type { CompositionChange } from '@/api/composition'
import ChangePhrase from './ChangePhrase.vue'
import { isAttach } from './trainJournal'

/**
 * Запись журнала поезда одной фразой, как в журнале: «Прицепка вагона 27174, №7» (№7 — номер в поезде) или «Отцепка
 * вагона 15030», номер вагона жирным моноширинным. Фраза переводится целиком.
 */
const props = defineProps<{ change: CompositionChange }>()
const withNum = computed(() => isAttach(props.change) && props.change.num !== null)
</script>
