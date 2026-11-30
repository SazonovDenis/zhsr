<template>
  <div class="group-title">
    <slot />
  </div>
</template>

<script setup lang="ts">
/**
 * Подпись группы контролов: раздела формы, блока фрейма, правой панели, страницы телефона. Единый вид всех таких
 * подписей. Подпись одного поля — FormField.
 *
 * Содержимое слота — текст подписи (уже переведённый); рядом с текстом в той же строке могут стоять счётчик, ссылка
 * или кнопка. Чтобы прижать элемент к правому краю, ему задают класс q-ml-auto:
 *
 *   <GroupTitle>
 *     <span>{{ t('Поездная бригада') }}</span>
 *     <SoftLink text="Изменить" />
 *   </GroupTitle>
 *
 * Отступы вокруг подписи задаёт владелец: они зависят от промежутка между блоками.
 */
</script>

<style scoped lang="scss">
.group-title {
  display: flex;
  flex: none;
  flex-wrap: wrap;
  align-items: center;
  gap: 0.5rem 0.8rem;
  color: $zs-text-muted;
  font-size: 0.9rem;
  font-weight: 600;
  line-height: 1.3;
}
</style>
