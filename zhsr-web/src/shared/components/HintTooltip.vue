<template>
  <!-- подсказка при наведении: почти белый фон, обычный цвет и размер текста; содержимое — слотом -->
  <q-tooltip class="zs-hint-tooltip q-px-md q-py-sm" :delay="300" :max-width="maxWidth">
    <slot />
  </q-tooltip>
</template>

<script setup lang="ts">
/**
 * Подсказка при наведении на родительский элемент (q-tooltip): почти белая, с тонкой рамкой и тенью.
 *
 * @prop maxWidth наибольшая ширина подсказки
 */
withDefaults(defineProps<{ maxWidth?: string }>(), { maxWidth: '30rem' })
</script>

<style lang="scss">
// подсказка выносится в конец документа: стиль не scoped
.q-tooltip.zs-hint-tooltip {
  border: 0.1rem solid $zs-border;
  background: #fafafa;
  box-shadow: 0 0.2rem 0.6rem rgb(0 0 0 / 12%);
  color: $zs-text;
  font-size: 0.85rem;
  line-height: 1.4;
}
</style>
