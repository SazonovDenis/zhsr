import { Dialog, Notify } from 'quasar'
import { useRouter } from 'vue-router'

import type { TripCard, TripCrew, TripRouteItem, TripRow } from '@/api/trips'
import { cancelArrival, cancelDeparture, fetchTripCard } from '@/api/trips'
import { t } from '@/boot/i18n'
import { openDialog } from '@/shared/components/dialog/openDialog'
import type { RowAction } from '@/shared/components/table/rowMenu'
import { CrewDuty, RoleType, TripStatus } from '@/shared/constants/systemDicts'
import { dictManager } from '@/shared/dict/DictManager'
import { notifyError } from '@/shared/errors'
import { currentUser, hasRole, loadCurrentUser } from '@/shared/user'
import { markEditable, useNow } from '@/shared/trips/tripTimes'
import { myReadyRoles, READY_RIGHTS_REASON } from '@/shared/trips/tripReady'
import { tripRefDatedText, tripRouteRefText } from '@/shared/trips/tripRefText'
import CrewDutiesDialog from './CrewDutiesDialog.vue'
import CrewPickDialog from './CrewPickDialog.vue'
import TripCancelDialog from './TripCancelDialog.vue'
import TripMarkDialog from './TripMarkDialog.vue'
import TripNewDialog from './TripNewDialog.vue'
import TripReadyDialog from './TripReadyDialog.vue'
import TripRestoreDialog from './TripRestoreDialog.vue'
import TripResponsiblesDialog from './TripResponsiblesDialog.vue'
import { openTripComposition } from './openTripComposition'

/** Тексты действий с рейсом по порядку кнопок. */
export const TRIP_ACTION_LABELS = [
  'Состав рейса',
  'Ответственные за вагоны',
  'Поездная бригада',
  'Сменить ЛНП',
  'Сменить ПЭМ',
  'Редактировать',
  'Отметить готовность рейса',
  'Отменить готовность рейса',
  'Отметить отправление',
  'Отметить прибытие',
  'Исправить отправление',
  'Исправить прибытие',
  'Отменить отправление',
  'Отменить прибытие',
  'Отменить рейс',
  'Вернуть рейс',
]

const FIX_REASON = 'Исправить можно в течение 10 минут после отметки'
const CANCEL_REASON = 'Отменить можно в течение 10 минут после отметки'
const PLANNER_REASON = 'Только планировщик вагонов'
const MARK_REASON = 'Отмечает ЛНП этого рейса'

/** Отметка вышла за 10 минут: причина недоступности исправления или отмены отметки. */
export const isMarkExpired = (a: RowAction) => a.reason === t(FIX_REASON) || a.reason === t(CANCEL_REASON)

/** Неотменённые маршруты рейса по порядку. */
export const activeRoutes = (trip: TripRow) =>
  trip.tripRoutes.filter((r) => r.tripStatusType !== TripStatus.CANCELLED).sort((a, b) => a.seq - b.seq)

/** Маршрут рейса, который отправляется следующим: первый в статусе «план»; нет — null. */
export const nextRoute = (trip: TripRow) =>
  activeRoutes(trip).find((r) => r.tripStatusType === TripStatus.PLANNED) ?? null

/** Маршруты рейса в пути. */
export const routesInProgress = (trip: TripRow) =>
  activeRoutes(trip).filter((r) => r.tripStatusType === TripStatus.IN_PROGRESS)

/** Маршрут рейса с последней отметкой отправления (depart) или прибытия; нет — null. */
function lastMarked(trip: TripRow, depart: boolean): TripRouteItem | null {
  const dt = (r: TripRouteItem) => (depart ? r.departureMarkedDt : r.arrivalMarkedDt)
  return (
    activeRoutes(trip)
      .filter((r) => dt(r) !== null)
      .sort((a, b) => Date.parse(dt(b)!) - Date.parse(dt(a)!))[0] ?? null
  )
}

/** Почему действие недоступно: сначала нет прав (rights — права есть, reason — текст), затем status; пусто — доступно. */
const why = (rights: boolean, reason: string, status: string) => (rights ? status : t(reason))

/** Почему действие недоступно в статусе; пусто — доступно. */
function statusReason(statusType: number, ...allowed: number[]): string {
  if (allowed.includes(statusType)) return ''
  return t('Недоступно в статусе «{status}»', { status: dictManager.getValue('TripState', statusType) })
}

/** Почему рейс не создать (Ф-РЕЙ-01): создаёт планировщик вагонов; пусто — можно. */
export function createTripReason(): string {
  const u = currentUser.value
  return hasRole(u, RoleType.WAGON_PLANNER) || hasRole(u, RoleType.ADMIN) ? '' : t(PLANNER_REASON)
}

/**
 * Действия с рейсом — общие для панели рейса и меню строки списка рейсов: состав рейса, бригада, правка, готовность,
 * отметки отправления и прибытия и их исправление, отмена и возврат. Отметки относятся к текущему маршруту рейса: отправление — к
 * следующему неотправленному, прибытие — к маршруту рейса в пути (в пути несколько — выбор), исправление и отмена — к
 * последней отметке. Видны все; недоступное — с причиной. Вызывается в setup.
 *
 * @param changed рейс изменился — список загружается заново
 */
export function useTripActions(changed: () => void) {
  const router = useRouter()
  // исправить или отменить отметку можно 10 минут после неё
  const now = useNow()

  /** Отметки отправления и прибытия маршрута рейса tr и отмена маршрута рейса — для панели рейса. */
  function routeActionsOf(trip: TripRow, tr: TripRouteItem): RowAction[] {
    const u = currentUser.value
    const isAdmin = hasRole(u, RoleType.ADMIN)
    const canMark = trip.myLnp || isAdmin
    const isPlanner = isAdmin || hasRole(u, RoleType.WAGON_PLANNER)
    const status = (...allowed: number[]) => statusReason(tr.tripStatusType, ...allowed)
    const next = nextRoute(trip)
    const fixDeparture = markEditable(tr.departureMarkedDt, now.value)
    const fixArrival = markEditable(tr.arrivalMarkedDt, now.value)
    return [
      {
        label: 'Отметить отправление',
        reason: why(
          canMark,
          MARK_REASON,
          status(TripStatus.PLANNED) ||
            (next?.id === tr.id
              ? ''
              : t('Сначала отправляется маршрут {number}', {
                  number: next?.routeNumber ?? '',
                })),
        ),
        run: () => void mark(tr, true),
      },
      {
        label: 'Отметить прибытие',
        reason: why(canMark, MARK_REASON, status(TripStatus.IN_PROGRESS)),
        run: () => void mark(tr, false),
      },
      {
        label: 'Исправить отправление',
        reason: why(canMark, MARK_REASON, status(TripStatus.IN_PROGRESS) || (fixDeparture ? '' : t(FIX_REASON))),
        run: () => void mark(tr, true, true),
      },
      {
        label: 'Отменить отправление',
        reason: why(canMark, MARK_REASON, status(TripStatus.IN_PROGRESS) || (fixDeparture ? '' : t(CANCEL_REASON))),
        run: () => void cancelMark(tr, true),
      },
      {
        label: 'Исправить прибытие',
        reason: why(canMark, MARK_REASON, status(TripStatus.DONE) || (fixArrival ? '' : t(FIX_REASON))),
        run: () => void mark(tr, false, true),
      },
      {
        label: 'Отменить прибытие',
        reason: why(canMark, MARK_REASON, status(TripStatus.DONE) || (fixArrival ? '' : t(CANCEL_REASON))),
        run: () => void cancelMark(tr, false),
      },
      {
        label: 'Отменить маршрут',
        reason: why(isPlanner, PLANNER_REASON, status(TripStatus.PLANNED)),
        run: () => void cancelRoute(tr),
      },
      {
        label: 'Вернуть маршрут',
        reason: why(isPlanner, PLANNER_REASON, status(TripStatus.CANCELLED)),
        run: () => void restoreRoute(tr),
      },
    ]
  }

  function actionsOf(trip: TripRow): RowAction[] {
    const u = currentUser.value
    const isAdmin = hasRole(u, RoleType.ADMIN)
    // отправление и прибытие отмечают начальник поезда этого рейса и администратор; проверки — на сервере
    const canMark = trip.myLnp || isAdmin
    // редактирует и отменяет рейс планировщик вагонов
    const isPlanner = isAdmin || hasRole(u, RoleType.WAGON_PLANNER)
    const status = (...allowed: number[]) => statusReason(trip.tripStatusType, ...allowed)
    const next = nextRoute(trip)
    const inProgress = routesInProgress(trip)
    const lastDeparture = lastMarked(trip, true)
    const lastArrival = lastMarked(trip, false)
    const fixDeparture =
      !!lastDeparture &&
      lastDeparture.tripStatusType === TripStatus.IN_PROGRESS &&
      markEditable(lastDeparture.departureMarkedDt, now.value)
    const fixArrival =
      !!lastArrival &&
      lastArrival.tripStatusType === TripStatus.DONE &&
      markEditable(lastArrival.arrivalMarkedDt, now.value)
    // готовность — следующего маршрута рейса: роли пользователя, отметившие и не отметившие его готовым
    const myRoles = myReadyRoles(u, trip.myLnp)
    const readyRoles = next?.readiness?.readyRoles ?? []
    const toMark = myRoles.filter((r) => !readyRoles.includes(r))
    const toCancel = myRoles.filter((r) => readyRoles.includes(r))
    const noNext = next ? '' : t('Нет маршрута рейса, который ещё не отправлен')
    return [
      // состав рейса: экран состава рейса
      { label: 'Состав рейса', reason: '', run: () => openForm(trip) },
      // ответственные за вагоны (Ф-РЕЙ-08) — диалог по маршруту рейса: смотреть могут все, менять — по правам
      {
        label: 'Ответственные за вагоны',
        reason: status(TripStatus.PLANNED, TripStatus.IN_PROGRESS, TripStatus.DONE),
        run: () => void responsibles(trip),
      },
      // поездная бригада целиком (как «Изменить» у заголовка бригады в панели): планировщики, рейс в плане
      {
        label: 'Поездная бригада',
        reason: why(
          isAdmin || hasRole(u, RoleType.WAGON_PLANNER) || hasRole(u, RoleType.CREW_PLANNER),
          'Поездную бригаду меняют планировщик вагонов и планировщик проводников',
          status(TripStatus.PLANNED),
        ),
        run: () => void editCrew(trip),
      },
      // смена ЛНП или ПЭМ: ЛНП этого рейса и планировщик вагонов, кроме отменённого рейса
      {
        label: 'Сменить ЛНП',
        reason: why(
          trip.myLnp || trip.wasLnp || isPlanner,
          'Начальника поезда и ПЭМ меняют начальник поезда рейса и планировщик вагонов',
          status(TripStatus.PLANNED, TripStatus.IN_PROGRESS, TripStatus.DONE),
        ),
        run: () => void editDuty(trip, CrewDuty.LNP),
      },
      {
        label: 'Сменить ПЭМ',
        reason: why(
          trip.myLnp || trip.wasLnp || isPlanner,
          'Начальника поезда и ПЭМ меняют начальник поезда рейса и планировщик вагонов',
          status(TripStatus.PLANNED, TripStatus.IN_PROGRESS, TripStatus.DONE),
        ),
        run: () => void editDuty(trip, CrewDuty.PEM),
      },
      // правка рейса: неотправленные маршруты рейса; рейс в плане или в пути
      {
        label: 'Редактировать',
        reason: why(isPlanner, PLANNER_REASON, status(TripStatus.PLANNED, TripStatus.IN_PROGRESS)),
        run: () => void edit(trip),
      },
      {
        label: 'Отметить готовность рейса',
        reason: why(
          myRoles.length > 0,
          READY_RIGHTS_REASON,
          noNext || (toMark.length > 0 ? '' : t('Готовность уже отмечена')),
        ),
        run: () => next && void markReady(next, toMark, true),
      },
      {
        label: 'Отменить готовность рейса',
        reason: why(
          myRoles.length > 0,
          READY_RIGHTS_REASON,
          noNext || (toCancel.length > 0 ? '' : t('Готовность не отмечена')),
        ),
        run: () => next && void markReady(next, toCancel, false),
      },
      {
        label: 'Отметить отправление',
        reason: why(canMark, MARK_REASON, noNext),
        run: () => next && void mark(next, true),
      },
      {
        label: 'Отметить прибытие',
        reason: why(canMark, MARK_REASON, inProgress.length > 0 ? '' : t('Нет маршрута рейса в пути')),
        run: () => void pickInProgress(trip),
      },
      {
        label: 'Исправить отправление',
        reason: why(canMark, MARK_REASON, fixDeparture ? '' : t(FIX_REASON)),
        run: () => lastDeparture && void mark(lastDeparture, true, true),
      },
      {
        label: 'Исправить прибытие',
        reason: why(canMark, MARK_REASON, fixArrival ? '' : t(FIX_REASON)),
        run: () => lastArrival && void mark(lastArrival, false, true),
      },
      {
        label: 'Отменить отправление',
        reason: why(canMark, MARK_REASON, fixDeparture ? '' : t(CANCEL_REASON)),
        run: () => lastDeparture && void cancelMark(lastDeparture, true),
      },
      {
        label: 'Отменить прибытие',
        reason: why(canMark, MARK_REASON, fixArrival ? '' : t(CANCEL_REASON)),
        run: () => lastArrival && void cancelMark(lastArrival, false),
      },
      {
        label: 'Отменить рейс',
        reason: why(isPlanner, PLANNER_REASON, status(TripStatus.PLANNED)),
        run: () => void cancel(trip),
      },
      {
        label: 'Вернуть рейс',
        reason: why(isPlanner, PLANNER_REASON, status(TripStatus.CANCELLED)),
        run: () => void restore(trip),
      },
    ]
  }

  function openForm(trip: TripRow) {
    void openTripComposition(router, trip.id)
  }

  async function edit(trip: TripRow) {
    const saved = await openDialog<TripRow>(TripNewDialog, { trip })
    if (saved) changed()
  }

  // готовность маршрута рейса: отметить или отменить за роли пользователя — после подтверждения
  async function markReady(tr: TripRouteItem, roles: number[], ready: boolean) {
    const saved = await openDialog<TripCrew>(TripReadyDialog, {
      tripRoute: tr.id,
      tripName: tripRouteRefText(tr),
      roles,
      ready,
    })
    if (saved) changed()
  }

  async function loadCard(trip: TripRow): Promise<TripCard | null> {
    try {
      return await fetchTripCard(trip.id)
    } catch (e) {
      notifyError(e)
      return null
    }
  }

  async function editCrew(trip: TripRow) {
    const c = await loadCard(trip)
    if (!c) return
    const crew = c.tripRoutes[0]
    const saved = await openDialog<boolean>(CrewPickDialog, {
      tripId: c.trip.id,
      tripName: tripRefDatedText(c.trip),
      station: c.trip.departureStation ? dictManager.getValue('Station', c.trip.departureStation) : '',
      crew: crew?.crew ?? [],
      notRequired: crew?.notRequired ?? [],
    })
    if (saved) changed()
  }

  async function editDuty(trip: TripRow, duty: number) {
    const saved = await openDialog<boolean>(CrewDutiesDialog, { tripId: trip.id, duty })
    if (saved) changed()
  }

  // ответственные — по маршруту рейса: в пути, иначе следующий, иначе последний
  async function responsibles(trip: TripRow) {
    const tr = routesInProgress(trip)[0] ?? nextRoute(trip) ?? activeRoutes(trip).at(-1)
    if (!tr) return
    const saved = await openDialog<boolean>(TripResponsiblesDialog, { tripRoute: tr.id, tripRoutes: trip.tripRoutes })
    if (saved) changed()
  }

  async function cancel(trip: TripRow) {
    const done = await openDialog<boolean>(TripCancelDialog, {
      tripId: trip.id,
      tripName: tripRefDatedText(trip),
    })
    if (!done) return
    Notify.create({ message: t('Рейс отменён'), type: 'positive', position: 'bottom' })
    changed()
  }

  // отмена маршрута рейса: окно перечисляет планы, которые отменятся
  async function cancelRoute(tr: TripRouteItem) {
    const done = await openDialog<boolean>(TripCancelDialog, {
      tripId: tr.trip,
      tripRoute: tr.id,
      tripName: tripRouteRefText(tr),
    })
    if (!done) return
    Notify.create({ message: t('Маршрут рейса отменён'), type: 'positive', position: 'bottom' })
    changed()
  }

  // возврат отменённого: окно показывает, какие планы вернутся, а какие нет
  async function restore(trip: TripRow) {
    const done = await openDialog<boolean>(TripRestoreDialog, {
      tripId: trip.id,
      tripName: tripRefDatedText(trip),
    })
    if (!done) return
    Notify.create({ message: t('Рейс возвращён'), type: 'positive', position: 'bottom' })
    changed()
  }

  async function restoreRoute(tr: TripRouteItem) {
    const done = await openDialog<boolean>(TripRestoreDialog, {
      tripId: tr.trip,
      tripRoute: tr.id,
      tripName: tripRouteRefText(tr),
    })
    if (!done) return
    Notify.create({ message: t('Маршрут рейса возвращён'), type: 'positive', position: 'bottom' })
    changed()
  }

  // прибытие: маршрут рейса в пути; в пути несколько — выбор
  function pickInProgress(trip: TripRow) {
    const list = routesInProgress(trip)
    if (list.length === 1) {
      void mark(list[0]!, false)
      return
    }
    Dialog.create({
      title: t('Отметить прибытие'),
      message: t('Выберите маршрут рейса'),
      options: {
        type: 'radio',
        model: String(list[0]?.id ?? ''),
        items: list.map((r) => ({ label: tripRouteRefText(r), value: String(r.id) })),
      },
      cancel: { label: t('Отмена'), flat: true, noCaps: true },
      ok: { label: t('Далее'), unelevated: true, noCaps: true },
    }).onOk((id: string) => {
      const tr = list.find((r) => String(r.id) === id)
      if (tr) void mark(tr, false)
    })
  }

  // отметить; fix — исправить время уже сделанной отметки или отменить её
  async function mark(tr: TripRouteItem, depart: boolean, fix = false) {
    const markedTime = depart ? tr.departedDt : tr.arrivedDt
    const result = await openDialog<{ crew: TripCrew; message: string }>(TripMarkDialog, {
      tripRoute: tr.id,
      tripName: tripRouteRefText(tr),
      depart,
      fix: fix ? markedTime : null,
    })
    if (!result) return
    Notify.create({ message: result.message, type: 'positive', position: 'bottom' })
    void loadCurrentUser(true)
    changed()
  }

  // отменить отметку — без окна, как на телефоне: 10 минут после отметки; ошибка — всплывашкой
  async function cancelMark(tr: TripRouteItem, depart: boolean) {
    try {
      await (depart ? cancelDeparture : cancelArrival)(tr.id)
    } catch (e) {
      notifyError(e)
      return
    }
    Notify.create({
      message: depart ? t('Отправление отменено') : t('Прибытие отменено'),
      type: 'positive',
      position: 'bottom',
    })
    void loadCurrentUser(true)
    changed()
  }

  return { actionsOf, routeActionsOf }
}
