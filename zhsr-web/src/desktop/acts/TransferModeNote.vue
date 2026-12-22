<template>
  <InfoPanel :kind="warning ? 'warning' : 'info'">
    <span v-for="(part, i) in parts" :key="i" :class="part.bold ? 'text-weight-bold' : 'text-weight-regular'">{{
      part.text
    }}</span>
  </InfoPanel>
</template>

<script setup lang="ts">
import InfoPanel from '@/shared/components/InfoPanel.vue'

/**
 * Пояснение передачи: кто кому сдаёт и в один или два шага. Текст — кусками, роли — жирным.
 *
 * @prop warning роль пользователя не участвует в передаче — предупреждение
 */
defineProps<{ parts: { text: string; bold?: boolean }[]; warning: boolean }>()
</script>
