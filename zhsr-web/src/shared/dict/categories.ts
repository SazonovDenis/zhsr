import type { ChoiceItem } from '@/shared/components/choice/choice'
import type { CategoryKindValue } from '@/shared/constants/CategoryKind'
import { dictManager } from './DictManager'
import { dictRecords } from './dictChoices'

/**
 * Варианты выбора категории слоя kind: неотключённые записи справочника Category в порядке показа. Справочник должен быть
 * загружен (prepareDict('Category')).
 */
export function categoryChoices(kind: CategoryKindValue): ChoiceItem[] {
  return dictRecords('Category')
    .filter((rec) => rec.kind === kind && !rec.disabled)
    .map((rec) => ({ id: rec.id, text: dictManager.getValue('Category', rec.id) }))
}
