<template>
  <!-- переход в Telegram: бот подпишет на рейс; бот не настроен — кнопка недоступна, причина в подсказке -->
  <a
    v-if="url"
    :href="url"
    target="_blank"
    rel="noopener"
    class="telegram-button"
    :title="t('Бот сообщит, когда поезд отправится')"
  >
    <q-icon name="send" size="1.3rem" />
    <span>{{ t('Получать уведомления в Telegram') }}</span>
  </a>
  <button v-else type="button" class="telegram-button" disabled :title="t('Бот Telegram не настроен')">
    <q-icon name="send" size="1.3rem" />
    <span>{{ t('Получать уведомления в Telegram') }}</span>
  </button>
</template>

<script setup lang="ts">
import { t } from '@/boot/i18n'

/**
 * Кнопка «Получать уведомления в Telegram» на всю ширину: ссылка на бота с рейсом (tripBotUrl) или вагоном
 * (wagonBotUrl) — бот подписывает пассажира на рейс без входа в приложение и сообщает, когда поезд отправится.
 * url null — бот не настроен: кнопка недоступна.
 */
defineProps<{ url: string | null }>()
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
  text-decoration: none;
  cursor: pointer;
}

.telegram-button:disabled {
  opacity: 0.5;
  cursor: default;
}
</style>
