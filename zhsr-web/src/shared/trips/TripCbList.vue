<template>
  <!-- свойства и события CbList (v-model, values, source, placeholder, disabled, class, style) — от вызывающего -->
  <CbList single @search="query = $event">
    <template #option="{ item }">
      <TripOptionView v-if="item.data" :trip="tripOptionOf(item)" :query="query" class="trip-option--list" />
      <CbOption v-else :item="item" />
    </template>
  </CbList>
</template>

<script setup lang="ts">
import { ref } from 'vue'

import CbList from '@/shared/components/choice/CbList.vue'
import CbOption from '@/shared/components/choice/CbOption.vue'
import { tripOptionOf } from './tripOptionItem'
import TripOptionView from './TripOptionView.vue'

/**
 * Выбор одного рейса — общий для всех мест. Значения values собирает tripOptionItem: строка списка — TripOptionView;
 * значение без data (сервер не отдал рейс как вариант) — строкой текста. Справочник Station загружает владелец.
 */
// текст поиска: по нему строка рейса показывает станции
const query = ref('')
</script>
