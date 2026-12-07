import type { CurrentUser } from '@/api/session'
import { t } from '@/boot/i18n'
import { RoleType } from '@/shared/constants/systemDicts'
import { hasRole } from '@/shared/user'

/**
 * Роли, которые отмечают готовность рейса, в рекомендуемом порядке отметок (как TripReadyRole.ORDER на сервере), и
 * их сокращения для плашек. Порядок не запрещает отмечать раньше очереди.
 */
export const TRIP_READY_ROLES: { role: number; short: string }[] = [
  { role: RoleType.WAGON_PLANNER, short: 'План' },
  { role: RoleType.EQUIPPER, short: 'Экип' },
  { role: RoleType.RECEIVER, short: 'Приём' },
  { role: RoleType.INSTRUCTOR, short: 'Инстр' },
  { role: RoleType.MEDIC, short: 'Мед' },
  { role: RoleType.LNP, short: 'ЛНП' },
]

/** Почему пользователь не отмечает готовность за роль. */
export const READY_RIGHTS_REASON =
  'Готовность отмечают планировщик вагонов, экипировщик, приёмщик, инструктор, медик и ЛНП рейса'

/**
 * Роли, за которые пользователь отмечает готовность рейса: администратор — за все, остальные — за свои; за ЛНП —
 * только начальник поезда этого рейса.
 *
 * @param chief пользователь — начальник поезда этого рейса
 */
export function myReadyRoles(user: CurrentUser | null, chief: boolean): number[] {
  if (hasRole(user, RoleType.ADMIN)) return TRIP_READY_ROLES.map((r) => r.role)
  return TRIP_READY_ROLES.map((r) => r.role).filter((r) => hasRole(user, r) && (r !== RoleType.LNP || chief))
}

/**
 * Рейс ждёт отметки пользователя (как счётчик пункта меню «Рейсы», TripReadyService.todoCount на сервере): одна из
 * его ролей не отметила готовность, и либо все роли раньше неё по порядку отметили, либо отметила роль после неё.
 * Роль ЛНП — только у начальника поезда этого рейса; администратор — только за свои роли из списка.
 *
 * @param marked роли, отметившие рейс готовым
 * @param chief пользователь — начальник поезда этого рейса
 */
export function tripAwaitsMe(user: CurrentUser | null, marked: number[], chief: boolean): boolean {
  const order = TRIP_READY_ROLES.map((r) => r.role)
  return order.some((role, pos) => {
    if (!hasRole(user, role) || (role === RoleType.LNP && !chief) || marked.includes(role)) return false
    return order.slice(0, pos).every((r) => marked.includes(r)) || order.slice(pos + 1).some((r) => marked.includes(r))
  })
}

/** Почему пользователь не отмечает готовность за эту роль; пусто — отмечает. */
export function readyRoleReason(role: number, user: CurrentUser | null, chief: boolean): string {
  if (myReadyRoles(user, chief).includes(role)) return ''
  return role === RoleType.LNP
    ? t('Готовность за ЛНП отмечает начальник поезда этого рейса')
    : t('Готовность отмечает сотрудник с этой ролью')
}
