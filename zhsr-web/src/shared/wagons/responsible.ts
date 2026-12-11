import type { UserRef } from '@/api/requests'
import type { TripRef } from '@/api/wagons'
import { http } from '@/api/http'
import { t } from '@/boot/i18n'
import { CrewDuty } from '@/shared/constants/systemDicts'
import { dictManager } from '@/shared/dict/DictManager'
import { tripRefText } from '@/shared/trips/tripRefText'

/** Кого можно назначить ответственным: сотрудник и кто он — член бригады рейса поезда вагонов или сотрудник депо. */
export interface ResponsibleCandidate extends UserRef {
  /** должность в бригаде рейса — id справочника CrewDuty; null — не в бригаде */
  crewDutyType: number | null
  /** рейс, в бригаде которого сотрудник; null — не в бригаде */
  trip: TripRef | null
  /** сотрудник депо станции */
  depotStaff: boolean
  /** категория «старший проводник» */
  senior: boolean
}

/**
 * Должность в бригаде рейса полностью, без сокращений: у старшего проводника — через буллит «Проводник • старший»
 * (десктоп и телефон).
 */
export function crewDutyText(crewDutyType: number, senior: boolean): string {
  const duty = dictManager.getValue('CrewDuty', crewDutyType)
  return crewDutyType === CrewDuty.CONDUCTOR && senior ? `${duty} • ${t('старший')}` : duty
}

/** Должность кандидата в бригаде рейса (старший проводник — с «старший»); не в бригаде — пусто. */
export function responsibleDuty(c: ResponsibleCandidate | null): string {
  return c && c.crewDutyType !== null ? crewDutyText(c.crewDutyType, c.senior) : ''
}

/**
 * Строка под ФИО в таблицах ответственных рейса (десктоп и телефон): должность в бригаде; не в бригаде — служба
 * («депо станции»); не известно — пусто.
 */
export function candidateDuty(c: ResponsibleCandidate): string {
  return c.crewDutyType !== null ? responsibleDuty(c) : responsiblePlace(c)
}

/** Где кандидат: «рейс 002 • Алматы — Астана» или «депо станции»; не известно — пусто. */
export function responsiblePlace(c: ResponsibleCandidate | null): string {
  if (!c) return ''
  if (c.trip) return t('рейс {trip}', { trip: tripRefText(c.trip) })
  return c.depotStaff ? t('депо станции') : ''
}

/** Кто кандидат: «ПЭМ • рейс 002 • Алматы — Астана» или «депо станции»; не известно — пусто. */
export function responsibleWho(c: ResponsibleCandidate): string {
  if (c.trip && c.crewDutyType !== null) {
    return `${crewDutyText(c.crewDutyType, c.senior)} • ${t('рейс {trip}', { trip: tripRefText(c.trip) })}`
  }
  return c.depotStaff ? t('депо станции') : ''
}

/**
 * Кого можно назначить ответственным: сотрудники депо станции station или участка section, бригада рейса trip и бригады рейсов поезда
 * вагонов wagons (id); сначала бригада, затем сотрудники депо. Всё пусто — пусто.
 */
export async function fetchResponsibles(
  station: number | null,
  trip: number | null,
  wagons: number[] = [],
  section: number | null = null,
): Promise<ResponsibleCandidate[]> {
  return (await http.get<ResponsibleCandidate[]>('/wagons/responsibles', { params: { station, section, trip, wagons } }))
    .data
}
