import { ref } from 'vue'

import type { TelegramState } from '@/api/telegram'
import { fetchTelegramState, unsubscribeTelegram } from '@/api/telegram'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'

/**
 * Подписка вошедшего сотрудника на уведомления в Telegram для кнопки «Подписаться / Отписаться»: состояние, его
 * загрузка и отписка. Загрузка — своя, не в ожидании фрейма: кнопка показывает её сама. Ошибка — в error, показывает
 * владелец кнопки.
 */
export function useTelegramSubscription() {
  /** состояние; null — не загружено */
  const state = ref<TelegramState | null>(null)
  const loading = ref(false)
  const error = ref<ShownError | null>(null)

  async function run(action: () => Promise<TelegramState>) {
    error.value = null
    loading.value = true
    try {
      state.value = await action()
    } catch (e) {
      error.value = shownError(e)
    } finally {
      loading.value = false
    }
  }

  return {
    state,
    loading,
    error,
    /** загрузить состояние заново */
    load: () => run(fetchTelegramState),
    /** отписаться */
    unsubscribe: () => run(unsubscribeTelegram),
  }
}
