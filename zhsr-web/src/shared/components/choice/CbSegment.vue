<template>
  <div class="cb-segment" :class="{ 'cb-segment--touch': isMobile }">
    <FieldLabel v-if="label" class="cb-segment__label q-my-none q-mr-sm q-ml-md">{{ t(label) }}</FieldLabel>

    <!-- варианты грузятся или не загрузились — на месте кнопок -->
    <ChoiceSourceState v-if="source && (source.loading || source.error)" :source="source" />

    <template v-else>
      <button
        v-for="(item, index) in visibleValues"
        :key="item.id"
        type="button"
        :data-index="index"
        :tabindex="item.id === tabStopId ? 0 : -1"
        class="cb-segment__item zs-focusable q-py-none"
        :class="{ 'cb-segment__item--active bg-selected text-selected': isSelected(item) }"
        :disabled="isDisabled(item)"
        :title="displayOf(item)"
        @click="onButtonClick(item)"
        @focus="onItemFocus(item)"
        @keydown="onItemKeydown($event, item)"
        @keyup.space.prevent
      >
        <span class="cb-segment__text">{{ displayOf(item) }}</span>
      </button>

      <CbMoreMenu
        v-if="hiddenValues.length > 0"
        class="cb-segment__more"
        tabindex="-1"
        :values="values"
        :single="single"
        :is-selected="isSelected"
        @keydown="onItemKeydown($event)"
        @pick="onMenuPick"
      />
    </template>
  </div>
</template>

<script setup lang="ts">
import { t } from '@/boot/i18n'
import FieldLabel from '@/shared/components/form/FieldLabel.vue'
import { isMobile } from '@/shared/device'
import type { ChoiceItem } from './choice'
import { displayOf, isDisabled } from './choice'
import CbMoreMenu from './CbMoreMenu.vue'
import ChoiceSourceState from './ChoiceSourceState.vue'
import type { ButtonChoiceEmit, ButtonChoiceProps } from './useButtonChoice'
import { useButtonChoice } from './useButtonChoice'

/**
 * CbSegment — сегментированный переключатель: ряд подписей в общей рамке-пилюле, выбранная подсвечена заливкой.
 * Подпись label стоит внутри рамки перед сегментами («Период:»). Значения, не влезшие в ряд, доступны через «...».
 *
 *   <CbSegment v-model="period" label="Период:" :values="items" single required />
 *
 * Правила values, v-model и change — см. choice.ts. Клавиатура: ряд — одна остановка Tab, по кнопкам ходят стрелками
 * (см. onItemKeydown в useButtonChoice). На телефоне рамка и сегменты крупные — под палец; ряд не выходит за экран: если сегменты не помещаются, боковые
 * отступы в них сжимаются сами (до нуля), текст не обрезается.
 */
const props = withDefaults(defineProps<ButtonChoiceProps & { label?: string }>(), {
  single: false,
  required: false,
  values: () => [] as ChoiceItem[],
  hidden: () => [],
  maxButtonCount: 3,
  modelValue: null,
  source: null,
  label: '',
})

const emit = defineEmits<ButtonChoiceEmit>()

const { visibleValues, hiddenValues, isSelected, onButtonClick, onMenuPick, tabStopId, onItemFocus, onItemKeydown } =
  useButtonChoice(props, emit)
</script>

<style scoped lang="scss">
// Рамка-пилюля как у DatePicker и PeriodPicker: сегменты — во всю внутреннюю высоту рамки, со скруглением рамки,
// поэтому выбранный сегмент вписывается в рамку ровно, без зазоров. Внутренний радиус — радиус рамки минус её толщина
.cb-segment {
  --cb-segment-border: 0.0625rem;
  --cb-segment-radius: calc(var(--zs-control-height) / 2);

  display: inline-flex;
  flex-wrap: nowrap;
  // ширина — по сегментам: в колонке (мобильная страница, форма) рамка не растягивается на всю ширину
  align-self: flex-start;
  align-items: stretch;
  gap: 0.1rem;
  height: var(--zs-control-height);
  border: var(--cb-segment-border) solid $zs-border-input;
  border-radius: var(--cb-segment-radius);
  background: #fff;

  // недоступные сегменты (все) — рамка бледнее, текст обычный
  &:has(.cb-segment__item:disabled) {
    border-color: $zs-border-disabled;
  }
}

.cb-segment__label {
  display: flex;
  align-items: center;
  white-space: nowrap;
}

.cb-segment__item {
  flex: none;
  // боковой отступ одинаков у всех сегментов: выбор не сдвигает подписи; выбранный сегмент прилегает к рамке
  padding: 0 0.9rem;
  border: 0;
  border-radius: calc(var(--cb-segment-radius) - var(--cb-segment-border));
  background: transparent;
  color: $zs-text;
  font: inherit;
  font-size: 0.8rem;
  white-space: nowrap;
  cursor: pointer;

  // подсветка наведения — только с мышью: на телефоне после касания сегмент оставался бы серым
  @media (hover: hover) {
    &:hover:not(:disabled):not(.cb-segment__item--active) {
      background: $zs-bg-button-soft;
    }
  }

  &:disabled {
    cursor: default;
  }
}

.cb-segment__more {
  padding: 0 0.5rem;
  border-radius: calc(var(--cb-segment-radius) - var(--cb-segment-border));
}

// телефон: рамка и сегменты под палец, стандартный шрифт
.cb-segment--touch {
  --zs-control-height: 2.8rem;

  max-width: 100%;
  gap: 0.05rem;

  // Боковой отступ — поля подписи (margin), а не padding сегмента: сегмент может сужаться (flex-shrink) ниже
  // подпись + отступ, подпись при этом не сжимается и по центру выходит за его края — сжимается только отступ.
  .cb-segment__item {
    display: inline-flex;
    flex: 0 1 auto;
    align-items: center;
    justify-content: center;
    min-width: 0;
    padding: 0;
    overflow: visible;
    font-size: inherit;
  }

  .cb-segment__text {
    flex: none;
    margin: 0 0.9rem;
  }
}
</style>
