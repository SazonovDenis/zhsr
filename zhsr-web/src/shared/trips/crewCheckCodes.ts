import { CheckTemplateCode } from '@/api/checks'
import type { CurrentUser } from '@/api/session'
import { RoleType } from '@/shared/constants/systemDicts'
import { hasRole } from '@/shared/user'

/**
 * Проверки бригады, которые видит пользователь: медик — только медосмотр, инструктор — только инструктаж, медик и
 * инструктор — оба; пользователь с любой другой ролью (в том числе администратор) — оба. Результат — пометки шаблонов
 * CheckTemplateCode; restricted — пользователь только медик и/или инструктор.
 */
export function crewCheckCodes(user: CurrentUser | null): { codes: string[]; restricted: boolean } {
  const all = [CheckTemplateCode.MEDICAL, CheckTemplateCode.BRIEFING]
  const roles = user?.roles ?? []
  const restricted = roles.length > 0 && roles.every((r) => r === RoleType.MEDIC || r === RoleType.INSTRUCTOR)
  if (!restricted) return { codes: all, restricted }
  const codes: string[] = []
  if (hasRole(user, RoleType.MEDIC)) codes.push(CheckTemplateCode.MEDICAL)
  if (hasRole(user, RoleType.INSTRUCTOR)) codes.push(CheckTemplateCode.BRIEFING)
  return { codes, restricted }
}
