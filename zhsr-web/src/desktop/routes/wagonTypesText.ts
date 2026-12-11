import { dictManager } from '@/shared/dict/DictManager'

/** Вагоны по типам одной строкой: «2 купейный, 3 плацкартный»; по порядку типов. Число и название типа склеены неразрывным пробелом: при переносе строки они не расходятся. */
export function wagonTypesText(items: { wagonType: number; count: number }[]): string {
  return [...items]
    .sort((a, b) => a.wagonType - b.wagonType)
    .map((w) => `${w.count}\u00A0${dictManager.getValue('WagonType', w.wagonType).toLowerCase()}`)
    .join(', ')
}
