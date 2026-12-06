import type { TripCrewDuties } from '@/api/trips'
import { t } from '@/boot/i18n'
import { CrewDuty } from '@/shared/constants/systemDicts'
import { formatDateTime } from '@/shared/format'

/** Кто на должностях сейчас: должность (CrewDuty) — id сотрудника, null — не назначен. */
export function crewDutiesDraft(data: TripCrewDuties): Record<number, number | null> {
  return Object.fromEntries(data.duties.map((d) => [d.crewDutyType, d.usr?.id ?? null]))
}

/** Должности, где черновик отличается от текущего: должность и кто на ней будет (null — не назначен). */
export function crewDutyChanges(
  data: TripCrewDuties,
  draft: Record<number, number | null>,
): { duty: number; usr: number | null }[] {
  return data.duties
    .filter((d) => (draft[d.crewDutyType] ?? null) !== (d.usr?.id ?? null))
    .map((d) => ({ duty: d.crewDutyType, usr: draft[d.crewDutyType] ?? null }))
}

/**
 * Текущий на должности: label — подпись («Текущий начальник поезда»), text — «ФИО, назначен с …», если человека
 * назначили сменой после отправления, иначе «ФИО, с начала рейса»; в плане и без назначенного — только ФИО или «не
 * назначен» (name). undoable — назначение можно отменить: оно последнее в рейсе (отменяется последняя смена).
 */
export function dutyCurrent(
  data: TripCrewDuties,
  duty: number,
  name: string,
): { label: string; text: string; undoable: boolean } {
  const label = t(duty === CrewDuty.LNP ? 'Текущий начальник поезда' : 'Текущий ПЭМ')
  const current = data.duties.find((d) => d.crewDutyType === duty)
  if (data.plan) return { label, text: name, undoable: false }
  const last = data.lastChangeDt ? Date.parse(data.lastChangeDt) : null
  if (!current?.usr) return { label, text: name, undoable: last !== null }
  const since = current.dbeg ? Date.parse(current.dbeg) : null
  const departed = data.departedDt ? Date.parse(data.departedDt) : null
  if (since !== null && departed !== null && since > departed) {
    return {
      label,
      text: `${name}, ${t('назначен с {at}', { at: formatDateTime(current.dbeg) })}`,
      undoable: last !== null && since === last,
    }
  }
  return { label, text: `${name}, ${t('с начала рейса')}`, undoable: false }
}
