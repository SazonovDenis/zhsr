<template>
  <span class="field-label">
    <slot />
  </span>
</template>

<script setup lang="ts">
/**
 * Подпись отдельного поля: над полем (форма) или перед ним в строке (панель фильтров). Единый вид всех подписей полей.
 * Поле с подписью над ним — FormField, он показывает подпись этим же компонентом. FieldLabel напрямую — там, где
 * раскладку подписи и поля задаёт владелец. Подпись группы контролов — GroupTitle.
 *
 * Содержимое слота — текст подписи, уже переведённый. Расположение и отступы задаёт владелец.
 */
</script>

<style scoped lang="scss">
.field-label {
  color: $zs-text-muted;
  font-size: 0.8rem;
  font-weight: 500;
}
</style>
