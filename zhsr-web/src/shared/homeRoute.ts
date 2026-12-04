import type { CurrentUser } from '@/api/session'
import { RoleType } from '@/shared/constants/systemDicts'
import { hasRole } from '@/shared/user'

/**
 * Раздел, в который пользователь попадает после входа, по роли: сверху вниз берётся первая роль пользователя из
 * списка. Значение — имя маршрута десктопной части; на телефоне переход ведёт на главную мобильной части (partRedirect).
 */
const HOME_BY_ROLE: [number, string][] = [
  [RoleType.ADMIN, 'trips'],
  [RoleType.WAGON_PLANNER, 'trips'],
  [RoleType.CREW_PLANNER, 'trips'],
  [RoleType.SCHEDULER, 'trips'],
  [RoleType.LNP, 'trips'],
  [RoleType.RECEIVER, 'acts'],
  [RoleType.MASTER, 'requests'],
  [RoleType.EQUIPPER, 'checks'],
  [RoleType.INSTRUCTOR, 'checks'],
  [RoleType.MEDIC, 'checks'],
  [RoleType.MANAGER, 'analytics'],
  [RoleType.PEM, 'requests'],
  [RoleType.CONDUCTOR, 'requests'],
  [RoleType.CLEANING, 'requests'],
  [RoleType.OPERATOR, 'requests'],
]

/** Имя маршрута раздела, с которого начинает пользователь; роли не подошли — рейсы. */
export function homeRouteName(user: CurrentUser | null): string {
  return HOME_BY_ROLE.find(([role]) => hasRole(user, role))?.[1] ?? 'trips'
}
