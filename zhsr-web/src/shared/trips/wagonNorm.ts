import { t } from '@/boot/i18n'
import { dictManager } from '@/shared/dict/DictManager'

/** Строка нормы вагонов маршрута: тип и класс вагона, сколько по норме и сколько в составе. */
export interface WagonNormLine {
  /** тип вагона — id справочника WagonType */
  wagonType: number
  /** класс вагона — константы WagonClass */
  wagonClass: number
  quantity: number
  actual: number
}

/** Строка нормы словами: «Купейный обычный - 3 из 4». Справочники WagonType и WagonClass загружает вызывающий. */
export function normText(n: WagonNormLine): string {
  return t('{type} {wagonClass} - {actual} из {quantity}', {
    type: dictManager.getValue('WagonType', n.wagonType),
    wagonClass: dictManager.getValue('WagonClass', n.wagonClass).toLowerCase(),
    actual: n.actual,
    quantity: n.quantity,
  })
}
