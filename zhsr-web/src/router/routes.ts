import type { RouteLocationNormalized, RouteLocationRaw, RouteRecordRaw } from 'vue-router'

import { isLoginRequired, isPasswordChangeRequired } from '@/api/http'
import { requireAnalytics } from '@/shared/analytics/rights'
import { homeRouteName } from '@/shared/homeRoute'
import { loadCurrentUser } from '@/shared/user'

declare module 'vue-router' {
  interface RouteMeta {
    /** часть приложения: мобильная (PWA) или десктопная; по ней выполняется переход при смене режима устройства */
    part?: 'pwa' | 'desktop'
    /** страница на весь экран без левого меню, например редактор маршрута */
    hideMenu?: boolean
    /**
     * имя парного маршрута в другой части: при смене режима устройства (например, эмуляция в DevTools) переход идёт
     * на него, а не на главную части
     */
    pair?: string
    /**
     * парный маршрут с параметрами из адреса страницы, например заявка из ?request=id; вернул undefined или нет —
     * переход на pair
     */
    pairTo?: (route: RouteLocationNormalized) => RouteLocationRaw | undefined
    /** мобильная часть: страница с нижней панелью вкладок («Рейс», «Заявки», «Профиль» и другие) */
    tabs?: boolean
    /** мобильная часть: заголовок окна в шапке, на русском; нет — название системы */
    title?: string
    /** страница открыта без входа: нет входа (401) не переводит на страницу входа */
    public?: boolean
  }
}

// каждая часть приложения загружается одним чанком через свою точку входа:
// при первом переходе в часть загружаются все её страницы, дальше переходы внутри части без загрузки
const pwa = () => import('@/pwa/pwa')
const desktop = () => import('@/desktop/desktop')
const admin = () => import('@/admin/admin')

/**
 * Таблицы общего редактора администрирования (их перечень и поля задаёт сервер: AdminTables). Маршрут таблицы —
 * admin-<таблица>, на него ссылается пункт меню.
 */
const ADMIN_TABLES = [
  'db_info',
  'organization',
  'branch',
  'depot',
  'yard',
  'section',
  'station',
  'stage',
  'wagon_type',
  'model_type',
  'fault_group_type',
  'fault_type',
  'fault_type_favorite',
  'category_type',
]

const routes: RouteRecordRaw[] = [
  {
    path: '/auth',
    component: () => import('@/layouts/AuthLayout.vue'),
    children: [
      { path: '', name: 'login', component: () => import('@/auth/LoginPage.vue') },
      // смена пароля: сюда переводит ответ сервера 406 — пароль задан администратором или пароль по умолчанию
      { path: 'password', name: 'change-password', component: () => import('@/auth/ChangePasswordPage.vue') },
    ],
  },
  // мобильная часть (PWA): только этот префикс входит в scope service worker и manifest
  {
    path: '/m',
    meta: { part: 'pwa' },
    component: () => pwa().then((m) => m.PwaLayout),
    children: [
      {
        path: '',
        name: 'pwa-home',
        meta: { tabs: true, title: 'Текущий рейс' },
        component: () => pwa().then((m) => m.PwaHomePage),
      },
      {
        path: 'requests',
        name: 'pwa-requests',
        meta: { tabs: true, pair: 'requests', title: 'Заявки' },
        component: () => pwa().then((m) => m.PwaRequestsPage),
      },
      {
        path: 'requests/new',
        name: 'pwa-request-new',
        meta: { pair: 'requests', title: 'Новая заявка' },
        component: () => pwa().then((m) => m.PwaRequestWizardPage),
      },
      {
        path: 'requests/:id',
        name: 'pwa-request',
        meta: { pair: 'requests', title: 'Заявка' },
        props: true,
        component: () => pwa().then((m) => m.PwaRequestPage),
      },
      {
        path: 'requests/:id/edit',
        name: 'pwa-request-edit',
        meta: { pair: 'requests', title: 'Редактирование заявки' },
        props: true,
        component: () => pwa().then((m) => m.PwaRequestWizardPage),
      },
      {
        path: 'checks',
        name: 'pwa-checks',
        meta: { tabs: true, pair: 'checks', title: 'Чек-листы' },
        component: () => pwa().then((m) => m.PwaChecksPage),
      },
      {
        path: 'checks/start',
        name: 'pwa-check-start',
        meta: { pair: 'checks', title: 'Чек-листы' },
        component: () => pwa().then((m) => m.PwaCheckStartPage),
      },
      {
        path: 'checks/new',
        name: 'pwa-check-new',
        meta: { pair: 'checks', title: 'Чек-лист' },
        component: () => pwa().then((m) => m.PwaCheckFillPage),
      },
      {
        path: 'checks/:id',
        name: 'pwa-check-list',
        meta: { pair: 'checks', title: 'Чек-лист' },
        props: true,
        component: () => pwa().then((m) => m.PwaCheckListPage),
      },
      {
        path: 'analytics',
        name: 'pwa-analytics',
        meta: { tabs: true, pair: 'analytics', title: 'Аналитика' },
        beforeEnter: requireAnalytics,
        component: () => pwa().then((m) => m.PwaAnalyticsPage),
      },
      {
        path: 'analytics/:id',
        name: 'pwa-analytics-chart',
        meta: { pair: 'analytics', title: 'Аналитика' },
        beforeEnter: requireAnalytics,
        props: true,
        component: () => pwa().then((m) => m.PwaAnalyticsChartPage),
      },
      {
        path: 'profile',
        name: 'pwa-profile',
        meta: { tabs: true, title: 'Профиль' },
        component: () => pwa().then((m) => m.PwaProfilePage),
      },
      {
        path: 'trip/:id/coupling/:kind',
        name: 'pwa-trip-coupling',
        meta: { pair: 'trips' },
        props: true,
        component: () => pwa().then((m) => m.PwaCouplingPage),
      },
      {
        path: 'trip/:id/wagons',
        name: 'pwa-trip-wagons',
        meta: { pair: 'trips' },
        props: true,
        component: () => pwa().then((m) => m.PwaTripWagonsPage),
      },
      {
        path: 'trip/:id/mark/:change',
        name: 'pwa-trip-mark',
        meta: { pair: 'trips' },
        props: true,
        component: () => pwa().then((m) => m.PwaChangeMarkPage),
      },
      {
        path: 'trip/:id/responsibles',
        name: 'pwa-trip-responsibles',
        meta: { pair: 'trips' },
        // after=1 — план ответственных после рейса; mode=crew — сразу режим «Бригада»
        props: (route) => ({ id: route.params.id, after: route.query.after === '1', mode: route.query.mode }),
        component: () => pwa().then((m) => m.PwaResponsiblesPage),
      },
      {
        path: 'trip/:id/crew-duties',
        name: 'pwa-trip-crew-duties',
        meta: { pair: 'trips' },
        // duty — должность: CrewDuty.LNP или CrewDuty.PEM
        props: (route) => ({ id: route.params.id, duty: Number(route.query.duty) }),
        component: () => pwa().then((m) => m.PwaCrewDutiesPage),
      },
    ],
  },
  // корень: вошедший попадает в свой раздел по роли, без входа — на страницу входа
  {
    path: '/',
    name: 'home',
    component: { render: () => null },
    beforeEnter: async () => {
      try {
        return { name: homeRouteName(await loadCurrentUser()) }
      } catch (e) {
        if (isLoginRequired(e)) return { name: 'login' }
        if (isPasswordChangeRequired(e)) return { name: 'change-password' }
        throw e
      }
    },
  },
  // онлайн-табло поездов: открыто без входа. Станция — из адреса (?station=код станции), рейс вагона — из адреса
  // (?vagon=номер вагона), иначе — по геолокации
  {
    path: '/time-table',
    name: 'time-table',
    meta: { public: true },
    component: () => import('@/board/BoardPage.vue'),
  },
  // десктопная часть
  {
    path: '/',
    meta: { part: 'desktop' },
    component: () => desktop().then((m) => m.DesktopLayout),
    children: [
      { path: 'wagons', name: 'wagons', component: () => desktop().then((m) => m.WagonsPage) },
      {
        path: 'wagons/:number/journal',
        name: 'wagon-journal',
        meta: { hideMenu: true },
        props: true,
        component: () => desktop().then((m) => m.WagonJournalPage),
      },
      // имущество вагона: последняя опись; номер вагона — для заголовка
      {
        path: 'wagons/:id/equip',
        name: 'wagon-equip',
        meta: { hideMenu: true },
        props: (route) => ({ id: route.params.id, number: String(route.query.number ?? '') }),
        component: () => desktop().then((m) => m.CheckLastPage),
      },
      { path: 'trips', name: 'trips', component: () => desktop().then((m) => m.TripsPage) },
      { path: 'staff', name: 'staff', component: () => desktop().then((m) => m.StaffPage) },
      { path: 'acts', name: 'acts', component: () => desktop().then((m) => m.ActsPage) },
      {
        path: 'acts/new',
        name: 'transfer',
        meta: { hideMenu: true, remount: true },
        component: () => desktop().then((m) => m.TransferPage),
      },
      {
        path: 'acts/:id(\\d+)',
        name: 'act',
        meta: { hideMenu: true, remount: true },
        component: () => desktop().then((m) => m.TransferPage),
      },
      { path: 'routes', name: 'routes', component: () => desktop().then((m) => m.RoutesPage) },
      { path: 'trains', name: 'trains', component: () => desktop().then((m) => m.TrainsPage) },
      {
        path: 'trains/:id',
        name: 'train-form',
        meta: { hideMenu: true },
        // ?trip= — рейс поезда: состав на отправление рейса, журнал — записи рейса
        props: (route) => ({ id: String(route.params.id), trip: String(route.query.trip ?? '') }),
        component: () => desktop().then((m) => m.TrainFormPage),
      },
      {
        path: 'trains/:id/:kind(attach|detach)',
        name: 'train-coupling',
        meta: { hideMenu: true },
        props: true,
        component: () => desktop().then((m) => m.TrainCouplingPage),
      },
      {
        path: 'requests',
        name: 'requests',
        meta: {
          pair: 'pwa-requests',
          // ссылка на заявку (?request=id&number=номер, например из уведомления в Telegram) на телефоне — её карточка
          pairTo: (route) =>
            Number(route.query.request) > 0
              ? { name: 'pwa-request', params: { id: String(route.query.request) } }
              : undefined,
        },
        component: () => desktop().then((m) => m.RequestsPage),
      },
      { path: 'checks', name: 'checks', component: () => desktop().then((m) => m.ChecksPage) },
      {
        path: 'checks/new',
        name: 'check-new',
        meta: { hideMenu: true },
        component: () => desktop().then((m) => m.CheckFillPage),
      },
      {
        path: 'analytics',
        name: 'analytics',
        meta: { pair: 'pwa-analytics' },
        component: () => desktop().then((m) => m.AnalyticsPage),
      },
      {
        path: 'analytics/:id',
        name: 'analytics-chart',
        meta: { hideMenu: true, pair: 'pwa-analytics' },
        props: true,
        component: () => desktop().then((m) => m.AnalyticsChartPage),
      },
      {
        path: 'routes/:id',
        name: 'route-edit',
        meta: { hideMenu: true },
        props: true,
        component: () => desktop().then((m) => m.RouteEditPage),
      },
      {
        path: 'routes/:id/wagons',
        name: 'route-wagons',
        meta: { hideMenu: true },
        props: true,
        component: () => desktop().then((m) => m.RouteWagonsPage),
      },
      // администрирование: пункты меню десктопной части, страницы загружаются чанком admin при первом переходе
      { path: 'admin', name: 'admin-home', component: () => admin().then((m) => m.AdminHomePage) },
      {
        path: 'admin/check-dicts',
        name: 'admin-check-dicts',
        component: () => admin().then((m) => m.AdminCheckDictsPage),
      },
      {
        path: 'admin/check-templates',
        name: 'admin-check-templates',
        component: () => admin().then((m) => m.AdminCheckTemplatesPage),
      },
      {
        path: 'admin/check-templates/:id',
        name: 'admin-check-template',
        meta: { hideMenu: true },
        props: true,
        component: () => admin().then((m) => m.AdminCheckItemsPage),
      },
      { path: 'admin/qr', name: 'admin-qr', component: () => admin().then((m) => m.AdminQrPage) },
      ...ADMIN_TABLES.map((table) => ({
        path: `admin/tables/${table}`,
        name: `admin-${table}`,
        props: { table },
        component: () => admin().then((m) => m.AdminTablePage),
      })),
    ],
  },
]

export default routes
