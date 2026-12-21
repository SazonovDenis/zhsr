import type { TransferUser } from '@/api/transfers'
import { t } from '@/boot/i18n'
import type { UserPlacePart } from '@/shared/components/UserOption.vue'
import { dictManager } from '@/shared/dict/DictManager'
import { formatDateTime } from '@/shared/format'
import { stationSection } from '@/shared/section'
import { tripRouteRefText } from '@/shared/trips/tripRefText'

/**
 * Сотрудник в выборе участников акта передачи (кто сдал, кто принял, ответственные): подписи принадлежности и
 * того, где он сейчас. Справочники Station, Section, Depot, Yard должен загрузить вызывающий.
 */

/** Узел и после точки его тип: «Астана • Депо». */
function node(name: string, kind: string): string {
  return `${name} • ${t(kind)}`
}

/**
 * Принадлежность сотрудника: узел и его тип - депо, парк отстоя, станция, филиал или участок; нет - пусто. Участок места
 * отдельно не пишется: место входит в свой участок, и это не противоречит участку.
 */
export function userBelongingText(u: TransferUser): string {
  if (u.branch !== null) return node(dictManager.getValue('Branch', u.branch), 'Филиал')
  if (u.depot !== null) return node(dictManager.getValue('Depot', u.depot), 'Депо')
  if (u.yard !== null) return node(dictManager.getValue('Yard', u.yard), 'Парк отстоя')
  if (u.station !== null) return node(dictManager.getValue('Station', u.station), 'Станция')
  return u.section !== null ? node(dictManager.getValue('Section', u.section), 'Участок') : ''
}

/** Принадлежность сотрудника: узел и тип; нет - организация («Kazrail • Организация»); и её нет - «нет принадлежности». */
export function userBelonging(u: TransferUser): string {
  return (
    userBelongingText(u) ||
    (u.organization !== null ? node(dictManager.getValue('Organization', u.organization), 'Организация') : '') ||
    t('нет принадлежности')
  )
}

/** Где сотрудник сейчас, если он не в маршруте рейса: вид места и название; расположения нет — null. */
function locationPlace(u: TransferUser): { kind: 'station' | 'depot' | 'yard'; name: string } | null {
  if (u.locationStation !== null) return { kind: 'station', name: dictManager.getValue('Station', u.locationStation) }
  if (u.locationDepot !== null) return { kind: 'depot', name: dictManager.getValue('Depot', u.locationDepot) }
  if (u.locationYard !== null) return { kind: 'yard', name: dictManager.getValue('Yard', u.locationYard) }
  return null
}

/**
 * Где сотрудник сейчас, если это не место и не участок его принадлежности: рейс, станция другого участка, другое депо
 * или парк; иначе пусто.
 */
export function userNow(u: TransferUser): string {
  if (u.tripRoute) return t('маршрут {trip}', { trip: tripRouteRefText(u.tripRoute) })
  const place = locationPlace(u)
  if (!place) return ''
  if (u.locationDepot !== null) return u.locationDepot === u.depot ? '' : place.name
  if (u.locationYard !== null) return u.locationYard === u.yard ? '' : place.name
  const same = u.section !== null && stationSection(u.locationStation) === u.section
  return same ? '' : place.name
}

/** Роли сотрудника строкой через запятую; ролей нет — пусто. Справочник Role должен загрузить вызывающий. */
export function userRoles(u: TransferUser): string {
  return u.roles.map((r) => dictManager.getValue('Role', r)).join(', ')
}

/** Станция, где сотрудник сейчас: станция текущего расположения; в маршруте рейса — null. */
export function userEffectiveStation(u: TransferUser): number | null {
  return u.tripRoute ? null : u.locationStation
}

/** Локация сотрудника — заголовок группы в списке: «Маршрут …», «Станция …»; не известна — «Расположение не известно». */
export function userLocationLabel(u: TransferUser): string {
  if (u.tripRoute) return t('Маршрут {trip}', { trip: tripRouteRefText(u.tripRoute) })
  if (u.locationDepot !== null) return t('Депо {name}', { name: dictManager.getValue('Depot', u.locationDepot) })
  if (u.locationYard !== null) return t('Парк отстоя {name}', { name: dictManager.getValue('Yard', u.locationYard) })
  const station = userEffectiveStation(u)
  return station !== null
    ? t('Станция {name}', { name: dictManager.getValue('Station', station) })
    : t('Расположение не известно')
}

/** Где сотрудник сейчас, если это не станция его принадлежности, кусками: название — жирное; иначе пусто. */
function nowSegments(u: TransferUser): { text: string; bold?: boolean }[] {
  if (u.tripRoute) return [{ text: t('сейчас: маршрут') + ' ' }, { text: tripRouteRefText(u.tripRoute), bold: true }]
  const name = userNow(u)
  if (!name) return []
  const kind =
    u.locationDepot !== null ? 'сейчас: депо' : u.locationYard !== null ? 'сейчас: парк отстоя' : 'сейчас: станция'
  return [{ text: t(kind) + ' ' }, { text: name, bold: true }]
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

/** Где сотрудник сейчас, для предупреждения: «в маршруте …», «на станции …», «в депо …», «в участке …»; не известно — без названия. */
function nowParts(u: TransferUser): WarnPart[] {
  if (u.tripRoute) {
    return [
      { text: t('в маршруте') + ' ' },
      { text: tripRouteRefText(u.tripRoute), bold: true },
      ...arrivalSegments(u).map((s, i) => (i === 0 ? { ...s, text: ', ' + s.text } : s)),
    ]
  }
  if (u.locationStation !== null) {
    return [{ text: t('на станции') + ' ' }, { text: dictManager.getValue('Station', u.locationStation), bold: true }]
  }
  if (u.locationDepot !== null) {
    return [{ text: t('в депо') + ' ' }, { text: dictManager.getValue('Depot', u.locationDepot), bold: true }]
  }
  if (u.locationYard !== null) {
    return [{ text: t('в парке отстоя') + ' ' }, { text: dictManager.getValue('Yard', u.locationYard), bold: true }]
  }
  if (u.depot !== null)
    return [{ text: t('в депо') + ' ' }, { text: dictManager.getValue('Depot', u.depot), bold: true }]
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
