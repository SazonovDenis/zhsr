import type { LocationQuery, LocationQueryRaw, RouteLocationRaw, Router } from 'vue-router'

import { allMenuItems } from '@/desktop/menu/menu'

/**
 * Возврат после входа: страница, с которой пользователя перевели на вход (нет входа или сеанс истёк, например переход
 * по ссылке из уведомления), запоминается в адресе страниц входа и смены пароля (?redirect=адрес). После входа — на неё,
 * иначе — в раздел по роли. Часть приложения (мобильная или десктопная) выбирает роутер по устройству.
 */

/** Параметр адреса страниц входа и смены пароля: куда вернуться после входа. */
const PARAM = 'redirect'

/** Страницы, на которые не возвращаемся: вход, смена пароля и корень (он сам ведёт в раздел по роли). */
const NO_RETURN = new Set(['login', 'change-password', 'home'])

/** Адрес, на который стоит вернуться; не страница приложения, страница входа или чужой сайт — null. */
function returnPath(router: Router, path: unknown): string | null {
  if (typeof path !== 'string' || !path.startsWith('/') || path.startsWith('//')) return null
  const route = router.resolve(path)
  if (!route.matched.length || NO_RETURN.has(String(route.name)) || route.meta.public) return null
  return route.fullPath
}

/** Параметры адреса страницы входа: вернуться на path, если на него стоит вернуться. */
export function returnQuery(router: Router, path: string): LocationQueryRaw {
  const target = returnPath(router, path)
  return target ? { [PARAM]: target } : {}
}

/** Параметры возврата из адреса страницы входа — для перехода на смену пароля: возврат сохраняется. */
export function keptReturnQuery(router: Router, query: LocationQuery): LocationQueryRaw {
  const target = returnPath(router, query[PARAM])
  return target ? { [PARAM]: target } : {}
}

/**
 * Название раздела, куда ведёт запомненная страница, на русском (переводит вызывающий): по первой части адреса —
 * пункт левого меню (/requests — «Заявки»), в мобильной части — заголовок страницы (/m/requests — «Заявки»). Возврата
 * нет или раздел не найден — null.
 */
export function returnFrameName(router: Router, query: LocationQuery): string | null {
  const target = returnPath(router, query[PARAM])
  if (!target) return null
  const parts = target.split(/[?#]/)[0]!.split('/').filter(Boolean)
  const first = parts[0] === 'm' ? (parts[1] ? `/m/${parts[1]}` : '/m') : `/${parts[0] ?? ''}`
  const route = router.resolve(first)
  const name = route.matched.length ? String(route.name) : null
  const item = allMenuItems().find((i) => i.route && (i.route === name || i.route === route.meta.pair))
  return item?.label ?? route.meta.title ?? null
}

/** Куда перейти после входа: запомненная страница, иначе — раздел по роли home. */
export function afterLogin(router: Router, query: LocationQuery, home: string): RouteLocationRaw {
  return returnPath(router, query[PARAM]) ?? { name: home }
}
