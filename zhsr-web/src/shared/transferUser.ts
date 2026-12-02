import type { TransferUser } from '@/api/transfers'
import { t } from '@/boot/i18n'
import type { UserPlacePart } from '@/shared/components/UserOption.vue'
import { dictManager } from '@/shared/dict/DictManager'
import { formatDateTime } from '@/shared/format'
import { stationSection } from '@/shared/section'
import { tripRefText } from '@/shared/trips/tripRefText'

/**
 * Сотрудник в выборе участников акта приёма-передачи (кто сдал, кто принял, ответственные): подписи принадлежности и
 * того, где он сейчас. Справочники Station, Section, Depot должен загрузить вызывающий.
 */

/** Код узла станции: u12 — участок 12, t5 — станция 5 без участка (узел из одной станции). */
export function nodeCode(station: number): string {
  const section = stationSection(station)
  return section !== null ? `u${section}` : `t${station}`
}

/** Узел принадлежности сотрудника (код nodeCode); неизвестен — null. */
function belongNode(u: TransferUser): string | null {
  if (u.section !== null) return `u${u.section}`
  return u.station !== null ? `t${u.station}` : null
}

/**
 * Принадлежность сотрудника: депо, а если депо нет — участок; нет — пусто. Участок депо отдельно не пишется: депо
 * входит в участок своей станции, и это не противоречит участку.
 */
export function userBelongingText(u: TransferUser): string {
  if (u.depot !== null) return dictManager.getValue('Depot', u.depot)
  return u.section !== null ? t('Участок {name}', { name: dictManager.getValue('Section', u.section) }) : ''
}

/** Принадлежность сотрудника: депо и участок; нет — «нет принадлежности». */
export function userBelonging(u: TransferUser): string {
  return userBelongingText(u) || t('нет принадлежности')
}

/** Где сотрудник сейчас, если это не станция его принадлежности: рейс или другая станция; иначе пусто. */
export function userNow(u: TransferUser): string {
  if (u.trip) return t('рейс {trip}', { trip: tripRefText(u.trip) })
  if (u.locationStation === null) return ''
  const same = u.station !== null ? u.locationStation === u.station : nodeCode(u.locationStation) === belongNode(u)
  return same ? '' : dictManager.getValue('Station', u.locationStation)
}

/** Роли сотрудника строкой через запятую; ролей нет — пусто. Справочник Role должен загрузить вызывающий. */
export function userRoles(u: TransferUser): string {
  return u.roles.map((r) => dictManager.getValue('Role', r)).join(', ')
}

/** Станция, где сотрудник сейчас: текущего расположения, а без него — станция принадлежности; в рейсе и неизвестно — null. */
export function userEffectiveStation(u: TransferUser): number | null {
  if (u.trip) return null
  return u.locationStation ?? u.station
}

/** Локация сотрудника — заголовок группы в списке: «Рейс …», «Станция …»; не известна — «Расположение не известно». */
export function userLocationLabel(u: TransferUser): string {
  if (u.trip) return t('Рейс {trip}', { trip: tripRefText(u.trip) })
  const station = userEffectiveStation(u)
  return station !== null
    ? t('Станция {name}', { name: dictManager.getValue('Station', station) })
    : t('Расположение не известно')
}

/** Где сотрудник сейчас, если это не станция его принадлежности, кусками: название — жирное; иначе пусто. */
function nowSegments(u: TransferUser): { text: string; bold?: boolean }[] {
  if (u.trip) return [{ text: t('сейчас: рейс') + ' ' }, { text: tripRefText(u.trip), bold: true }]
  const station = userNow(u)
  return station ? [{ text: t('сейчас: станция') + ' ' }, { text: station, bold: true }] : []
}

/** Когда рейс сотрудника придёт на станцию узла акта, кусками: станция и дата — жирные; не известно — пусто. */
function arrivalSegments(u: TransferUser): { text: string; bold?: boolean }[] {
  if (!u.arrivalStation || !u.arrivalDt) return []
  return [
    { text: t('прибудет на станцию') + ' ' },
    { text: dictManager.getValue('Station', u.arrivalStation), bold: true },
    { text: ' ' + t('по расписанию') + ' ' },
    { text: formatDateTime(u.arrivalDt), bold: true },
  ]
}

/**
 * Правая часть строки «Списка ФИО»: принадлежность; если сотрудник сейчас в другом месте — и оно отдельной строкой; если
 * он в рейсе, который придёт на станцию узла акта, — и когда. Жирными только названия рейса и станций и дата.
 */
export function userPlace(u: TransferUser): UserPlacePart[] {
  const parts: UserPlacePart[] = [{ text: userBelonging(u) }]
  for (const segments of [nowSegments(u), arrivalSegments(u)]) {
    if (segments.length) parts.push({ text: segments.map((s) => s.text).join(''), segments })
  }
  return parts
}

/** Часть предупреждения: название — жирным. */
export interface WarnPart {
  text: string
  bold?: boolean
}

/** Участок акта, где сотрудник должен находиться: участок или станция без участка и его название. */
export interface ActNode {
  section: boolean
  name: string
}

/** Где сотрудник сейчас, для предупреждения: «в рейсе …», «на станции …», «в депо …», «в участке …»; не известно — без названия. */
function nowParts(u: TransferUser): WarnPart[] {
  if (u.trip) {
    return [
      { text: t('в рейсе') + ' ' },
      { text: tripRefText(u.trip), bold: true },
      ...arrivalSegments(u).map((s, i) => (i === 0 ? { ...s, text: ', ' + s.text } : s)),
    ]
  }
  if (u.locationStation !== null) {
    return [{ text: t('на станции') + ' ' }, { text: dictManager.getValue('Station', u.locationStation), bold: true }]
  }
  if (u.depot !== null) return [{ text: t('в депо') + ' ' }, { text: dictManager.getValue('Depot', u.depot), bold: true }]
  if (u.section !== null) {
    return [{ text: t('в участке') + ' ' }, { text: dictManager.getValue('Section', u.section), bold: true }]
  }
  return [{ text: t('неизвестно где') }]
}

/** Предупреждение, что у сотрудника нет роли, нужной стороне акта: «Сотрудник не имеет роли …, а должен её иметь.» */
export function userRoleWarning(role: number): WarnPart[] {
  return [
    { text: t('Сотрудник не имеет роли') + ' ' },
    { text: dictManager.getValue('Role', role), bold: true },
    { text: ', ' + t('а должен её иметь') + '.' },
  ]
}

/**
 * Предупреждение, что сотрудник сейчас не в участке акта: «Сотрудник сейчас в …, а должен находиться в …»; названия
 * жирным. Сотрудник в участке акта — пусто.
 */
export function userWarning(u: TransferUser | undefined, node: ActNode | null): WarnPart[] {
  if (!u || !u.outside || !node) return []
  return [
    { text: t('Сотрудник сейчас') + ' ' },
    ...nowParts(u),
    { text: ', ' + t('а должен находиться') + ' ' + t(node.section ? 'в участке' : 'на станции') + ' ' },
    { text: node.name, bold: true },
    { text: '.' },
  ]
}
