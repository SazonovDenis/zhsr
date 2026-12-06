import type { RequestDetail } from '@/api/requests'
import { CheckTemplateCode, hasTag } from '@/api/checks'
import { textOf } from '@/shared/checks/texts'

/** Источник заявки: чек-лист или опись, по которым Система создала заявку. */
export interface RequestSource {
  id: number
  /** текст ссылки на русском с подстановкой name: «Чек-лист «{name}»» */
  text: string
  /** название шаблона на языке интерфейса */
  name: string
}

/** Источник заявки по карточке; null — заявку подал сотрудник. */
export function requestSource(r: RequestDetail | null | undefined): RequestSource | null {
  if (!r) return null
  if (!r.checkList) return null
  const equip = hasTag(r.checkListTemplate?.code, CheckTemplateCode.EQUIPMENT)
  return { id: r.checkList, text: equip ? 'Опись «{name}»' : 'Чек-лист «{name}»', name: textOf(r.checkListTemplate) }
}
