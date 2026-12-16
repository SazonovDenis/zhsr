import { http } from './http'

/** API отмены передачи вагонов (Ф-АКТ-06). */

/** Отменить передачу вагонов акта с причиной. */
export async function cancelTransfer(id: number, transferWagons: number[], reason: string): Promise<void> {
  await http.post(`/transfers/${id}/cancel`, { transferWagons, reason })
}
