import { Notify } from 'quasar'
import { useRouter } from 'vue-router'

import type { TripCrew, TripRow } from '@/api/trips'
import { cancelArrival, cancelDeparture, fetchTripCrew } from '@/api/trips'
import { t } from '@/boot/i18n'
import { openDialog } from '@/shared/components/dialog/openDialog'
import type { RowAction } from '@/shared/components/table/rowMenu'
import { CrewDuty, RoleType, TripStatus } from '@/shared/constants/systemDicts'
import { dictManager } from '@/shared/dict/DictManager'
import { notifyError } from '@/shared/errors'
import { currentUser, hasRole, loadCurrentUser } from '@/shared/user'
import { markEditable, useNow } from '@/shared/trips/tripTimes'
import { myReadyRoles, READY_RIGHTS_REASON } from '@/shared/trips/tripReady'
import CrewDutiesDialog from './CrewDutiesDialog.vue'
import CrewPickDialog from './CrewPickDialog.vue'
import TripCancelDialog from './TripCancelDialog.vue'
import TripMarkDialog from './TripMarkDialog.vue'
import TripNewDialog from './TripNewDialog.vue'
import TripReadyDialog from './TripReadyDialog.vue'
import TripResponsiblesDialog from './TripResponsiblesDialog.vue'
import { openTripTrain } from './openTripTrain'
import { tripRefDatedText } from '@/shared/trips/tripRefText'

/** Тексты действий с рейсом по порядку кнопок. */
export const TRIP_ACTION_LABELS = [
  'Формирование поезда',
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
]

const FIX_REASON = 'Исправить можно в течение 10 минут после отметки'
const CANCEL_REASON = 'Отменить можно в течение 10 минут после отметки'
const PLANNER_REASON = 'Только планировщик вагонов'
const MARK_REASON = 'Отмечает ЛНП этого рейса'
const NO_TRAIN_REASON = 'У рейса не назначен поезд'

/** Почему действие недоступно: сначала нет прав (rights — права есть, reason — текст), затем status; пусто — доступно. */
const why = (rights: boolean, reason: string, status: string) => (rights ? status : t(reason))

/** Почему действие недоступно в статусе рейса; пусто — доступно. */
function statusReason(trip: TripRow, ...allowed: number[]): string {
  if (allowed.includes(trip.tripStatusType)) return ''
  return t('Недоступно в статусе «{status}»', { status: dictManager.getValue('TripState', trip.tripStatusType) })
}

/** Почему рейс не создать (Ф-РЕЙ-01): создаёт планировщик вагонов; пусто — можно. */
export function createTripReason(): string {
  const u = currentUser.value
  return hasRole(u, RoleType.WAGON_PLANNER) || hasRole(u, RoleType.ADMIN) ? '' : t(PLANNER_REASON)
}

/**
 * Действия с рейсом — общие для панели рейса и меню строки списка рейсов: формирование, правка, готовность, отметки отправления
 * и прибытия и их исправление, отмена. Видны все; недоступное — с причиной. Вызывается в setup.
 *
 * @param changed рейс изменился — список загружается заново
 */
export function useTripActions(changed: () => void) {
  const router = useRouter()
  // исправить или отменить отметку можно 10 минут после неё
  const now = useNow()

  function actionsOf(trip: TripRow): RowAction[] {
    const u = currentUser.value
    const isAdmin = hasRole(u, RoleType.ADMIN)
    // отправление и прибытие отмечают начальник поезда этого рейса и администратор; проверки — на сервере
    const canMark = trip.myLnp || isAdmin
    // редактирует и отменяет рейс планировщик вагонов
    const isPlanner = isAdmin || hasRole(u, RoleType.WAGON_PLANNER)
    const fixDeparture = markEditable(trip.departureMarkedDt, now.value)
    const fixArrival = markEditable(trip.arrivalMarkedDt, now.value)
    const status = (...allowed: number[]) => statusReason(trip, ...allowed)
    // готовность: роли пользователя, отметившие и не отметившие рейс готовым
    const myRoles = myReadyRoles(u, trip.myLnp)
    const readyRoles = trip.readiness?.readyRoles ?? []
    const toMark = myRoles.filter((r) => !readyRoles.includes(r))
    const toCancel = myRoles.filter((r) => readyRoles.includes(r))
    return [
      // состав поезда рейса: экран поезда с этим рейсом; без поезда — недоступно
      { label: 'Формирование поезда', reason: trip.train ? '' : t(NO_TRAIN_REASON), run: () => openForm(trip) },
      // ответственные за вагоны поезда (Ф-РЕЙ-08) — диалог: план и факт; смотреть могут все, менять — по правам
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
      {
        label: 'Редактировать',
        reason: why(isPlanner, PLANNER_REASON, status(TripStatus.PLANNED)),
        run: () => void edit(trip),
      },
      {
        label: 'Отметить готовность рейса',
        reason: why(
          myRoles.length > 0,
          READY_RIGHTS_REASON,
          status(TripStatus.PLANNED) || (toMark.length > 0 ? '' : t('Готовность уже отмечена')),
        ),
        run: () => void markReady(trip, toMark, true),
      },
      {
        label: 'Отменить готовность рейса',
        reason: why(
          myRoles.length > 0,
          READY_RIGHTS_REASON,
          status(TripStatus.PLANNED) || (toCancel.length > 0 ? '' : t('Готовность не отмечена')),
        ),
        run: () => void markReady(trip, toCancel, false),
      },
      {
        label: 'Отметить отправление',
        reason: why(canMark, MARK_REASON, status(TripStatus.PLANNED)),
        run: () => void mark(trip, true),
      },
      {
        label: 'Отметить прибытие',
        reason: why(canMark, MARK_REASON, status(TripStatus.IN_PROGRESS)),
        run: () => void mark(trip, false),
      },
      {
        label: 'Исправить отправление',
        reason: why(canMark, MARK_REASON, status(TripStatus.IN_PROGRESS) || (fixDeparture ? '' : t(FIX_REASON))),
        run: () => void mark(trip, true, true),
      },
      {
        label: 'Исправить прибытие',
        reason: why(canMark, MARK_REASON, status(TripStatus.DONE) || (fixArrival ? '' : t(FIX_REASON))),
        run: () => void mark(trip, false, true),
      },
      {
        label: 'Отменить отправление',
        reason: why(canMark, MARK_REASON, status(TripStatus.IN_PROGRESS) || (fixDeparture ? '' : t(CANCEL_REASON))),
        run: () => void cancelMark(trip, true),
      },
      {
        label: 'Отменить прибытие',
        reason: why(canMark, MARK_REASON, status(TripStatus.DONE) || (fixArrival ? '' : t(CANCEL_REASON))),
        run: () => void cancelMark(trip, false),
      },
      {
        label: 'Отменить рейс',
        reason: why(isPlanner, PLANNER_REASON, status(TripStatus.PLANNED)),
        run: () => void cancel(trip),
      },
    ]
  }

  function openForm(trip: TripRow) {
    void openTripTrain(router, trip.id, trip.train?.id ?? null)
  }

  async function edit(trip: TripRow) {
    const saved = await openDialog<TripRow>(TripNewDialog, {
      trip: { id: trip.id, route: trip.route, plannedDt: trip.plannedDt, train: trip.train?.id ?? null },
    })
    if (saved) changed()
  }

  // готовность рейса: отметить или отменить за роли пользователя — после подтверждения
  async function markReady(trip: TripRow, roles: number[], ready: boolean) {
    const saved = await openDialog<TripCrew>(TripReadyDialog, {
      tripId: trip.id,
      tripName: `${trip.trainNumber} • ${trip.name}`,
      roles,
      ready,
    })
    if (saved) changed()
  }

  async function editCrew(trip: TripRow) {
    let c: TripCrew
    try {
      c = await fetchTripCrew(trip.id)
    } catch (e) {
      notifyError(e)
      return
    }
    const saved = await openDialog<boolean>(CrewPickDialog, {
      tripId: c.trip.id,
      tripName: tripRefDatedText(c.trip),
      station: c.trip.departureStation ? dictManager.getValue('Station', c.trip.departureStation) : '',
      crew: c.crew,
      notRequired: c.notRequired,
    })
    if (saved) changed()
  }

  async function editDuty(trip: TripRow, duty: number) {
    const saved = await openDialog<boolean>(CrewDutiesDialog, { tripId: trip.id, duty })
    if (saved) changed()
  }

  async function responsibles(trip: TripRow) {
    const saved = await openDialog<boolean>(TripResponsiblesDialog, { tripId: trip.id })
    if (saved) changed()
  }

  async function cancel(trip: TripRow) {
    const done = await openDialog<boolean>(TripCancelDialog, {
      tripId: trip.id,
      tripName: `${trip.trainNumber} • ${trip.name}`,
    })
    if (!done) return
    Notify.create({ message: t('Рейс отменён'), type: 'positive', position: 'bottom' })
    changed()
  }

  // отметить; fix — исправить время уже сделанной отметки или отменить её
  async function mark(trip: TripRow, depart: boolean, fix = false) {
    const markedTime = depart ? trip.departedDt : trip.arrivedDt
    const result = await openDialog<{ crew: TripCrew; message: string }>(TripMarkDialog, {
      tripId: trip.id,
      depart,
      fix: fix ? markedTime : null,
    })
    if (!result) return
    Notify.create({ message: result.message, type: 'positive', position: 'bottom' })
    void loadCurrentUser(true)
    changed()
  }

  // отменить отметку — без окна, как на телефоне: 10 минут после отметки; ошибка — всплывашкой
  async function cancelMark(trip: TripRow, depart: boolean) {
    try {
      await (depart ? cancelDeparture : cancelArrival)(trip.id)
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

  return { actionsOf }
}
