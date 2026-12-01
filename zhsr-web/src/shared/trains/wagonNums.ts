/**
 * Номера вагонов в поезде — правила те же, что на сервере (TrainJournal, TrainService): номера в составе не
 * повторяются; вагон без заданного номера получает номер по порядку.
 */

/** Номер по порядку для позиции pos: позиция, а занята она — наименьший свободный. */
export function freeNum(used: ReadonlySet<number>, pos: number): number {
  if (!used.has(pos)) return pos
  let num = 1
  while (used.has(num)) num++
  return num
}

/**
 * Номера прицепляемых вагонов (wagons — по порядку прицепки с позиции pos): заданные в chosen, остальным — по порядку,
 * не повторяя номера состава used и заданные.
 */
export function attachNums(
  used: Iterable<number>,
  wagons: number[],
  chosen: ReadonlyMap<number, number>,
  pos: number,
): Map<number, number> {
  const busy = new Set(used)
  wagons.forEach((w) => {
    const num = chosen.get(w)
    if (num !== undefined) busy.add(num)
  })
  return new Map(
    wagons.map((w, i) => {
      let num = chosen.get(w)
      if (num === undefined) {
        num = freeNum(busy, pos + i)
        busy.add(num)
      }
      return [w, num]
    }),
  )
}

/** Номер из поля ввода: пусто — null (номер по порядку); не число от 1 — undefined. */
export function parseNum(text: string): number | null | undefined {
  const value = text.trim()
  if (!value) return null
  return /^\d{1,4}$/.test(value) && Number(value) > 0 ? Number(value) : undefined
}

/** Первый номер, который встречается дважды; повторов нет — null. */
export function repeatedNum(nums: Iterable<number>): number | null {
  const seen = new Set<number>()
  for (const num of nums) {
    if (seen.has(num)) return num
    seen.add(num)
  }
  return null
}
