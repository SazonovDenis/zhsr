import { defineRouter } from '#q-app'
import { watch } from 'vue'
import type { RouteLocationNormalized, RouteLocationRaw } from 'vue-router'
import { createMemoryHistory, createRouter, createWebHashHistory, createWebHistory } from 'vue-router'

import { onLoginRequired, onPasswordChangeRequired } from '@/api/http'
import { keptReturnQuery, returnQuery } from '@/auth/returnTo'
import { trackFrameHistory } from '@/desktop/frame/frameHistory'
import { isMobile } from '@/shared/device'
import { forgetUser } from '@/shared/user'
import routes from './routes'

/**
 * Куда перейти, если часть приложения у маршрута не соответствует режиму устройства: на парный маршрут другой части
 * (meta.pairTo — с параметрами из адреса, meta.pair — без них, например «Заявки» /requests ↔ /m/requests), а если пары
 * нет — на главную части.
 */
function partRedirect(route: RouteLocationNormalized): RouteLocationRaw | undefined {
  const part = route.meta.part
  if (!part) return
  if (isMobile.value && part !== 'pwa') return route.meta.pairTo?.(route) ?? { name: route.meta.pair ?? 'pwa-home' }
  if (!isMobile.value && part === 'pwa') return route.meta.pairTo?.(route) ?? { name: route.meta.pair ?? 'home' }
}

export default defineRouter(() => {
  const createHistory = import.meta.env.QUASAR_SERVER
    ? createMemoryHistory
    : import.meta.env.QUASAR_VUE_ROUTER_MODE === 'history'
      ? createWebHistory
      : createWebHashHistory

  const router = createRouter({
    scrollBehavior: () => ({ left: 0, top: 0 }),
    routes,
    // режим и базовый путь задаются в quasar.config.ts > build
    history: createHistory(import.meta.env.QUASAR_VUE_ROUTER_BASE),
  })

  // на телефоне открывается мобильная часть, на компьютере — десктопная
  router.beforeEach(partRedirect)

  // выход из фрейма пропускает записи истории того же фрейма (см. frameHistory)
  trackFrameHistory(router)

  // на вход и смену пароля (и после них на страницу) — replace: в истории эти страницы не остаются, «назад» на них
  // не возвращает

  // сервер требует сменить пароль (ответ 406) — на страницу смены пароля
  onPasswordChangeRequired(() => {
    const current = router.currentRoute.value
    if (current.name === 'change-password') return
    // со страницы входа — возврат, запомненный ею; иначе — на текущую страницу
    const query =
      current.name === 'login'
        ? keptReturnQuery(router, current.query)
        : returnQuery(router, router.options.history.location)
    void router.replace({ name: 'change-password', query })
  })

  // нет входа (ответ 401: сеанс не открыт или истёк) — на страницу входа; пользователь и копии его данных забываются:
  // войти может другой
  onLoginRequired(() => {
    // страница без входа (табло): вход ей не нужен. Место берётся из истории, а не из currentRoute: при первой загрузке
    // страницы currentRoute ещё пуст, а запросы начала работы (справочники) уже получают 401
    if (router.resolve(router.options.history.location).meta.public) return
    void forgetUser()
    // после входа — возврат на страницу, где потребовался вход (auth/returnTo)
    if (router.currentRoute.value.name !== 'login')
      void router.replace({ name: 'login', query: returnQuery(router, router.options.history.location) })
  })

  // режим устройства сменился (например, включена эмуляция в DevTools) — переходим в соответствующую часть
  watch(isMobile, () => {
    const target = partRedirect(router.currentRoute.value)
    if (target) void router.replace(target)
  })

  return router
})
