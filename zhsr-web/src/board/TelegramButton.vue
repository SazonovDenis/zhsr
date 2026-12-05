<template>
  <!-- переход в Telegram: пока только кнопка -->
  <button type="button" class="telegram-button">
    <q-icon name="send" size="1.3rem" />
    <span>{{ t('Получать уведомления в Telegram') }}</span>
  </button>
</template>

<script setup lang="ts">
import { t } from '@/boot/i18n'

/** Кнопка «Получать уведомления в Telegram» на всю ширину; действия у неё пока нет. */
</script>

<style scoped lang="scss">
.telegram-button {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 0.6rem;
  width: 100%;
  height: 3.2rem;
  border: 0;
  border-radius: 0.8rem;
  background: #2aabee;
  color: #fff;
  font: inherit;
  font-size: 1rem;
  font-weight: 600;
  cursor: pointer;
}
</style>
