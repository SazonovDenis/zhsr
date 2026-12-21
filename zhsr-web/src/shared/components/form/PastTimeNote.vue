<template>
  <div v-if="past" class="past-time-note">{{ t('Указано время в прошлом: план будет просроченным') }}</div>
</template>

<script setup lang="ts">
import { computed } from 'vue'

import { t } from '@/boot/i18n'

/**
 * Предупреждение под полем планового времени: время уже прошло — план будет просроченным. План вносится и задним
 * числом, поэтому это не ошибка: сохранить можно.
 *
 * @prop time значение поля времени (время браузера без пояса или ISO); null — время не задано, предупреждения нет
 */
const props = defineProps<{ time: string | null }>()

const past = computed(() => {
  if (!props.time) return false
  const at = new Date(props.time).getTime()
  return !Number.isNaN(at) && at < Date.now()
})
</script>

<style scoped lang="scss">
.past-time-note {
  max-width: 16rem;
  padding: 0.2rem 0.4rem;
  border-radius: 0.2rem;
  background: $zs-warning-bg;
  color: $zs-text;
  font-size: 0.8rem;
  font-weight: 400;
}
</style>
