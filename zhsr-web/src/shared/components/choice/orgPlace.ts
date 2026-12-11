import type { ChoiceId, ChoiceItem } from '@/shared/components/choice/choice'
import { dictRecords } from '@/shared/dict/dictChoices'
import { dictManager } from '@/shared/dict/DictManager'
import type { DictName } from '@/shared/dict/dicts'
import type { Loadable } from '@/shared/loadable'

/** Что можно выбрать в дереве «филиал - участок - станция, парк отстоя, депо». */
export type OrgPlaceKind = 'branch' | 'section' | 'station' | 'yard' | 'depot'

export const ORG_PLACE_KINDS: readonly OrgPlaceKind[] = ['branch', 'section', 'station', 'yard', 'depot']

/** Название вида места: в поле выбранное значение и заголовки под участком. */
export const ORG_PLACE_KIND_TEXT: Record<OrgPlaceKind, string> = {
  branch: 'Филиал',
  section: 'Участок',
  station: 'Станция',
  yard: 'Парк отстоя',
  depot: 'Депо',
}

/** Справочники дерева. */
export const ORG_PLACE_DICTS: readonly DictName[] = ['Branch', 'Section', 'Station', 'Yard', 'Depot']

// что стоит под участком, в этом порядке
const LEAVES: { kind: 'station' | 'yard' | 'depot'; dict: DictName }[] = [
  { kind: 'station', dict: 'Station' },
  { kind: 'yard', dict: 'Yard' },
  { kind: 'depot', dict: 'Depot' },
]

/** Данные строки дерева (item.data). */
export interface OrgPlaceData {
  /** глубина: 0 - филиал, 1 - участок, 2 - заголовок вида, 3 - место */
  level: number
  /** вид места; у заголовков нет */
  kind?: OrgPlaceKind
  /** заголовок («Станция», «Парк отстоя», «Депо», «Без участка»): жирный, выбрать нельзя */
  header?: boolean
}

/** id значения в списке: «вид:id записи». */
export function orgPlaceId(kind: OrgPlaceKind, id: ChoiceId): string {
  return `${kind}:${id}`
}

/** Значение списка -> вид и id записи; null - ничего не выбрано. */
export function parseOrgPlace(value: ChoiceId | null): { kind: OrgPlaceKind; id: number } | null {
  if (value === null) return null
  const [kind, id] = String(value).split(':')
  return ORG_PLACE_KINDS.includes(kind as OrgPlaceKind) ? { kind: kind as OrgPlaceKind, id: Number(id) } : null
}

/**
 * Дерево для CbList: филиалы; под каждым его участки; под участком жирные заголовки «Станция», «Парк отстоя», «Депо»,
 * под ними сами места. Выбрать можно только виды из selectable, остальные строки показаны, но не выбираются, если под ними есть
 * что выбрать, иначе их нет. Участки без филиала и места без участка - в конце, под своими заголовками. Справочники
 * ORG_PLACE_DICTS должны быть загружены.
 */
export function orgPlaceChoices(selectable: readonly OrgPlaceKind[]): ChoiceItem[] {
  const can = new Set(selectable)
  const sections = dictRecords('Section')
  const leaves = LEAVES.filter((l) => can.has(l.kind)).map((l) => ({ ...l, recs: dictRecords(l.dict) }))

  // участок (null - места без участка) со своими местами; level - глубина самого участка
  const sectionItems = (section: { id: ChoiceId } | null, level: number, search: string): ChoiceItem[] => {
    const sid = section?.id ?? null
    const items: ChoiceItem[] = []
    for (const leaf of leaves) {
      const list = leaf.recs.filter((r) => ((r.section as number | null | undefined) ?? null) === sid)
      if (list.length === 0) continue
      items.push({
        id: `h:${sid}:${leaf.kind}`,
        text: ORG_PLACE_KIND_TEXT[leaf.kind],
        disabled: true,
        data: { level: level + 1, header: true } satisfies OrgPlaceData,
      })
      for (const rec of list) {
        items.push({
          id: orgPlaceId(leaf.kind, rec.id),
          text: dictManager.getValue(leaf.dict, rec.id),
          search,
          data: { level: level + 2, kind: leaf.kind } satisfies OrgPlaceData,
        })
      }
    }
    if (section === null) {
      return items.length === 0
        ? []
        : [{ id: 'h:nosection', text: 'Без участка', disabled: true, data: { level, header: true } satisfies OrgPlaceData }, ...items]
    }
    if (!can.has('section') && items.length === 0) return []
    const name = dictManager.getValue('Section', section.id as number)
    return [
      {
        id: orgPlaceId('section', section.id),
        text: name,
        disabled: !can.has('section'),
        search,
        data: { level, kind: 'section' } satisfies OrgPlaceData,
      },
      ...items,
    ]
  }

  const out: ChoiceItem[] = []
  const branches = dictRecords('Branch')
  for (const branch of branches) {
    const name = dictManager.getValue('Branch', branch.id)
    const inner = sections.filter((s) => s.branch === branch.id).flatMap((s) => sectionItems(s, 1, name))
    if (!can.has('branch') && inner.length === 0) continue
    out.push(
      {
        id: orgPlaceId('branch', branch.id),
        text: name,
        disabled: !can.has('branch'),
        data: { level: 0, kind: 'branch' } satisfies OrgPlaceData,
      },
      ...inner,
    )
  }
  const known = new Set(branches.map((b) => b.id))
  const loose = sections.filter((s) => !s.branch || !known.has(s.branch as number)).flatMap((s) => sectionItems(s, 1, ''))
  if (loose.length > 0) {
    out.push({ id: 'h:nobranch', text: 'Участки без филиала', disabled: true, data: { level: 0, header: true } satisfies OrgPlaceData }, ...loose)
  }
  out.push(...sectionItems(null, 0, ''))
  return out
}

/** Источник вариантов дерева: загрузка и ошибка - в состоянии справочников ORG_PLACE_DICTS. */
export function orgPlaceSource(): Loadable {
  const states = () => ORG_PLACE_DICTS.map((name) => dictManager.loadState(name))
  return {
    get loading() {
      return states().some((s) => s.loading)
    },
    get error() {
      return states().find((s) => s.error)?.error ?? null
    },
    retry() {
      for (const name of ORG_PLACE_DICTS) {
        if (dictManager.loadState(name).error) dictManager.prepareDict(name).catch(() => undefined)
      }
    },
    ensure() {
      for (const name of ORG_PLACE_DICTS) {
        const state = dictManager.loadState(name)
        if (!state.loading && !state.error) dictManager.prepareDict(name).catch(() => undefined)
      }
    },
  }
}
