import type { Router } from 'vue-router'

/**
 * Открыть экран состава рейса (Ф-ПОЕ-02, Ф-РЕЙ-02): журнал всех маршрутов рейса и состав выбранного маршрута рейса.
 * tripRoute — маршрут рейса, который выбрать сразу; null — экран выбирает сам (первый неприбывший).
 */
export async function openTripComposition(
  router: Router,
  trip: number,
  tripRoute: number | null = null,
): Promise<void> {
  await router.push({
    name: 'trip-composition',
    params: { id: trip },
    query: tripRoute === null ? {} : { tripRoute: String(tripRoute) },
  })
}
