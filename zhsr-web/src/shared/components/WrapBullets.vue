<template>
  <!-- пункты идут в строку и переносятся целиком; буллит стоит перед пунктом и обрезается, если пункт оказался в начале строки -->
  <div class="wrap-bullets">
    <div class="wrap-bullets__row">
      <span v-for="(item, i) in items" :key="i" class="wrap-bullets__item">{{ item }}</span>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * Пункты через буллит. Буллит показывается только между пунктами одной строки: пункт, который перенёсся на новую
 * строку, начинается без буллита.
 *
 * @prop items пункты по порядку; пустые не показываются
 */
defineProps<{ items: string[] }>()
</script>

<style scoped lang="scss">
.wrap-bullets {
  overflow: hidden;
}

.wrap-bullets__row {
  display: flex;
  flex-wrap: wrap;
  margin-left: -1rem;
}

.wrap-bullets__item {
  position: relative;
  padding-left: 1rem;

  &::before {
    content: '•';
    position: absolute;
    left: 0.3rem;
  }
}
</style>
