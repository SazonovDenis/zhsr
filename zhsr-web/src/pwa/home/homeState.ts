import { ref, shallowRef } from 'vue'

import type { UserTrip } from '@/api/session'
import { onSessionReset } from '@/shared/sessionState'

/**
 * Какой рейс показан на вкладке «Рейс»: текущий или соседний (предыдущий или следующий). В памяти приложения, вне
 * страницы: выбор переживает переход в другие вкладки; выход и обновление страницы его сбрасывают.
 */
export const showOtherTrip = ref(false)

/** Рейсы начальника поезда — листы вкладки «Рейс»; их число — счётчик вкладки в нижнем меню. */
export const lnpTrips = shallowRef<UserTrip[]>([])

/** Лист рейса, открытый начальником поезда, — id рейса; null — ещё не листал. */
export const lnpTripId = ref<number | null>(null)

onSessionReset(() => {
  showOtherTrip.value = false
  lnpTripId.value = null
  lnpTrips.value = []
})
