<template>
  <span class="readiness-chip q-py-none q-px-sm" :class="`readiness-chip--${level}`">
    <SvgIcon v-if="svg" :name="svg" size="1.05em" class="readiness-chip__icon" />
    <q-icon v-else-if="icon" :name="icon" size="1.1em" class="readiness-chip__icon" />
    <slot />
  </span>
</template>

<script setup lang="ts">
import type { IconName } from '@/shared/icons/icons'
import SvgIcon from '@/shared/icons/SvgIcon.vue'

/**
 * Плашка пункта готовности — в списке рейсов, у вагона состава и на телефоне. level — константы ReadinessLevel: нет
 * проблемы — зелёная, проблема, не мешающая отправлению, — жёлтая, мешающая — красная. Значок слева (icon или svg) размер плашки
 * не меняет: он чуть крупнее текста, но ниже строки плашки.
 *
 *   <ReadinessChip :level="ReadinessLevel.OK">Проводники по норме</ReadinessChip>
 */
defineProps<{
  level: number
  /** значок слева: имя material-иконки */
  icon?: string | undefined
  /** значок слева: иконка приложения (src/shared/icons); важнее icon */
  svg?: IconName | undefined
}>()
</script>

<style scoped lang="scss">
.readiness-chip {
  display: inline-block;
  border-radius: 62.5rem;
  font-size: 0.8rem;
  line-height: 1.35;

  // значок размером с текст, по центру строки: высота плашки прежняя
  &__icon {
    margin-right: 0.25rem;
    vertical-align: -0.12em;
  }

  // номера — значения ReadinessLevel
  &--1 {
    background: #dff0e2;
    color: #1d5e2c;
  }

  &--2 {
    background: #fff1cc;
    color: #6b4700;
  }

  &--3 {
    background: #f7dcd8;
    color: $zs-error-fg;
  }
}
</style>
