<template>
  <div class="info-box q-py-xs q-px-sm" :class="`info-box--${kind}`" :role="kind === 'error' ? 'alert' : 'note'">
    <slot />
  </div>
</template>

<script setup lang="ts">
/**
 * Панель-пояснение: короткий текст на цветной плашке; текст стоит вровень с соседними элементами, плашка выступает
 * за их края. Содержимое — слотом; жирным в тексте выделяются только названия
 * (классы text-weight-bold, <b>), остальное обычным шрифтом. Внешние отступы — классами вызывающего (q-mt-xs).
 *
 * kind — вид: info (по умолчанию) — пояснение, бледно-зелёный ($zs-ok-bg, $zs-ok-fg); warning — предупреждение; error — ошибка.
 * Ошибку загрузки с повтором и крестиком показывает ErrorBox, а не эта панель.
 */
withDefaults(defineProps<{ kind?: 'info' | 'warning' | 'error' }>(), { kind: 'info' })
</script>

<style scoped lang="scss">
.info-box {
  // текст выровнен по соседям, а плашка выступает за их края на ширину своего отступа (q-px-sm — 0.5rem)
  margin-inline: -0.5rem;
  border-radius: 0.3rem;
  font-size: 0.8rem;
  // подпись поля (FormField) задаёт среднюю насыщенность: в плашке шрифт обычный
  font-weight: 400;
  line-height: 1.45;
  // перевод строки в тексте пояснения
  white-space: pre-line;
}

.info-box--info {
  background: $zs-ok-bg;
  color: $zs-ok-fg;
}

.info-box--warning {
  background: $zs-warning-bg;
  color: $zs-text;
}

.info-box--error {
  background: $zs-error-bg;
  color: $zs-error-fg;
}
</style>
