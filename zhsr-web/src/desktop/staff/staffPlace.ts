import type { ChoiceItem } from '@/shared/components/choice/choice'
import { dictRecords } from '@/shared/dict/dictChoices'
import { dictManager } from '@/shared/dict/DictManager'
import type { DictName } from '@/shared/dict/dicts'
import type { Loadable } from '@/shared/loadable'

/** Часть фильтра «Организация / участок»: ровно одно из трёх. */
export interface StaffPlace {
  organization: number | null
  branch: number | null
  section: number | null
}

// отступ участка под филиалом
const INDENT = '\u00a0\u00a0\u00a0\u00a0'
const ORG = 'o:'
const BRANCH = 'b:'
const SECTION = 's:'

/**
 * Варианты двухуровневого фильтра «Организация / участок»: заголовок — организация, под ним сама организация (все её
 * сотрудники организации), её филиалы и под каждым филиалом его участки (с отступом); участки без филиала — под
 * заголовком «Участки без филиала». Справочники Organization, Branch и Section должны быть загружены.
 */
export function staffPlaceChoices(): ChoiceItem[] {
  const items: ChoiceItem[] = []
  const branches = dictRecords('Branch')
  const sections = dictRecords('Section')
  for (const org of dictRecords('Organization')) {
    const group = dictManager.getValue('Organization', org.id)
    items.push({ id: ORG + org.id, text: 'Вся организация', group })
    for (const branch of branches.filter((b) => b.organization === org.id)) {
      items.push({ id: BRANCH + branch.id, text: dictManager.getValue('Branch', branch.id), group })
      for (const section of sections.filter((s) => s.branch === branch.id)) {
        items.push({ id: SECTION + section.id, text: INDENT + dictManager.getValue('Section', section.id), group })
      }
    }
  }
  const known = new Set(branches.map((b) => b.id))
  for (const section of sections.filter((s) => !s.branch || !known.has(s.branch as number))) {
    items.push({
      id: SECTION + section.id,
      text: dictManager.getValue('Section', section.id),
      group: 'Участки без филиала',
    })
  }
  return items
}

/** Выбранный вариант фильтра -> поля фильтра списка. */
export function staffPlaceOf(id: string | number | null): StaffPlace {
  const place: StaffPlace = { organization: null, branch: null, section: null }
  const s = String(id ?? '')
  const n = Number(s.slice(2))
  if (s.startsWith(ORG)) place.organization = n
  else if (s.startsWith(BRANCH)) place.branch = n
  else if (s.startsWith(SECTION)) place.section = n
  return place
}

/** Поля фильтра списка -> выбранный вариант; ничего не выбрано — null. */
export function staffPlaceId(place: StaffPlace): string | null {
  if (place.organization !== null) return ORG + place.organization
  if (place.branch !== null) return BRANCH + place.branch
  if (place.section !== null) return SECTION + place.section
  return null
}

const PLACE_DICTS: DictName[] = ['Organization', 'Branch', 'Section']

/** Источник вариантов фильтра: загрузка и ошибка — состояние справочников организаций, депо и участков. */
export const staffPlaceSource: Loadable = {
  get loading() {
    return PLACE_DICTS.some((n) => dictManager.loadState(n).loading)
  },
  get error() {
    return PLACE_DICTS.map((n) => dictManager.loadState(n).error).find((e) => e !== null) ?? null
  },
  retry() {
    for (const n of PLACE_DICTS) {
      if (dictManager.loadState(n).error) dictManager.prepareDict(n).catch(() => undefined)
    }
  },
  ensure() {
    for (const n of PLACE_DICTS) {
      const state = dictManager.loadState(n)
      if (!state.loading && !state.error) dictManager.prepareDict(n).catch(() => undefined)
    }
  },
}
