<template>
  <!-- свойства и события CbList (v-model, values, source, placeholder, disabled, class, style) — от вызывающего -->
  <CbList single class="trip-cb-list" @search="query = $event">
    <template #option="{ item }">
      <TripOptionView v-if="item.data" :trip="tripOptionOf(item)" :query="query" class="trip-option--list" />
      <CbOption v-else :item="item" />
    </template>
    <!-- в поле выбранного рейса после текста — состояние рейса плашкой, как в списке -->
    <template #value="{ item }">
      <div class="trip-cb-value">
        <span class="trip-cb-value__text">{{ item.text }}</span>
        <DictBadge
          v-if="item.data"
          :id="tripOptionOf(item).tripStatusType"
          dict="TripState"
          class="trip-cb-value__state"
        />
      </div>
    </template>
  </CbList>
</template>

<script setup lang="ts">
import { ref } from 'vue'

import DictBadge from '@/shared/components/DictBadge.vue'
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

<style scoped lang="scss">
// собственная ширина выбора рейса: в строке фильтров растёт от минимума до максимума; на узком экране — по ширине места
.trip-cb-list {
  // базис — через width, не flex-basis: в колонке (FormField) flex-basis был бы высотой и растягивал корень на 26rem
  flex: 1 1 auto;
  width: 26rem;
  // 26rem — желаемая ширина, не минимум: в узком месте контрол ужимается до ширины места
  min-width: 0;
  max-width: min(53.1rem, 100%);
}

// в недоступном поле нет места под крестик: всё место — тексту рейса (стрелку прячет сам CbList)
.trip-cb-list.cb-list--disabled :deep(.cb-list__clear) {
  display: none;
}

.trip-cb-value {
  display: flex;
  align-items: center;
  gap: 0.5rem;
  min-width: 0;
}

.trip-cb-value__text {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.trip-cb-value__state {
  flex: none;
}
</style>
