import { provide, shallowRef } from 'vue'

import CellCheck from '@/shared/components/table/CellCheck.vue'
import { CHECK_LIST } from '@/shared/components/table/checkList'
import type { Column } from '@/shared/components/table/types'
import type { QrItem } from './qrCode'

/**
 * Отметки строк списка генератора QR-кодов: можно отметить несколько строк. Колонка с галочкой — первая в таблице
 * (checkColumn), щелчок по строке и пробел на выделенной строке отмечают или снимают её (toggle). Отмеченные
 * объекты (QrItem) в порядке отметки уходят в onItems; смена фильтра снимает все отметки (clear).
 * Вызывается в setup списка: отметки отдаются ячейке через provide.
 */
export function useQrChecks<Row extends { id: number }>(
  rows: () => Row[],
  toItem: (row: Row) => QrItem,
  onItems: (items: QrItem[]) => void,
) {
  const picked = shallowRef(new Map<number, QrItem>())

  function toggle(id: number) {
    const next = new Map(picked.value)
    if (next.has(id)) {
      next.delete(id)
    } else {
      const row = rows().find((r) => r.id === id)
      if (!row) return
      next.set(id, toItem(row))
    }
    picked.value = next
    onItems([...next.values()])
  }

  /** Снять все отметки: например, когда сменился фильтр и список стал другим. */
  function clear() {
    if (picked.value.size === 0) return
    picked.value = new Map()
    onItems([])
  }

  provide(CHECK_LIST, { isChecked: (id) => picked.value.has(id), isDisabled: () => false, toggle })

  const checkColumn: Column<Row> = { field: 'id', title: '', width: '2.8rem', dense: true, cell: CellCheck }
  return { toggle, clear, checkColumn }
}
