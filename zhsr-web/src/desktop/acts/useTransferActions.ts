import { Notify } from 'quasar'
import { ref } from 'vue'
import { useRouter } from 'vue-router'

import type { Transfer, TransferRecord } from '@/api/transfers'
import {
  cancelTransferPlans,
  restoreTransferPlans,
  unacceptTransfer,
  fetchTransferActionProblems,
} from '@/api/transfers'
import type { PlanProblem } from '@/api/composition'
import { t } from '@/boot/i18n'
import { bus } from '@/shared/bus'
import { openDialog } from '@/shared/components/dialog/openDialog'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import { loadProblems } from '@/shared/trains/useWagonProblems'
import ChangeWarningsDialog from '../trains/ChangeWarningsDialog.vue'
import ActCancelDialog from './ActCancelDialog.vue'
import ActCommentDialog from './ActCommentDialog.vue'
import ActRejectDialog from './ActRejectDialog.vue'
import type { TransferAction } from './transferStates'
import { fitting } from './transferStates'

/**
 * Действия над вагонами акта, кроме приёма: отметка и исправление плана (страница передачи), отмена и возврат плана,
 * отказ, отмена приёмки и акта, исправление примечаний. Права и проверки — на сервере.
 *
 * @param o.changed после действия: перечитать
 */
export function useTransferActions(o: { changed: () => void | Promise<void> }) {
  const router = useRouter()
  const running = ref(false)
  const error = ref<ShownError | null>(null)

  async function done(message: string) {
    Notify.create({ message: t(message), position: 'bottom' })
    bus.emit('state-refresh')
    await o.changed()
  }

  async function run_(work: () => Promise<unknown>, message: string) {
    error.value = null
    running.value = true
    try {
      await work()
      await done(message)
    } catch (e) {
      error.value = shownError(e)
    } finally {
      running.value = false
    }
  }

  /** Отмена плана: с предупреждениями — после подтверждения, без них — сразу. */
  async function cancelPlan(a: Transfer, ids: number[]) {
    let rows: PlanProblem[] = []
    let failed: ShownError | null = null
    running.value = true
    try {
      rows = await loadProblems(() => fetchTransferActionProblems(a.id, ids, 'cancel'))
    } catch (e) {
      failed = shownError(e)
    } finally {
      running.value = false
    }
    if (rows.length || failed) {
      const ok = await openDialog<true>(ChangeWarningsDialog, {
        title: 'Отменить план?',
        okText: 'Отменить план',
        rows,
        error: failed,
      })
      if (!ok) return
    }
    await run_(() => cancelTransferPlans(a.id, ids), 'План отменён')
  }

  /** Выполнить действие action над вагонами records акта a (берутся те, для которых оно возможно). */
  async function run(action: TransferAction, a: Transfer, records: TransferRecord[] = a.wagons) {
    const ids = fitting(action, records).map((w) => w.id)
    if (!ids.length) return
    const query = { rows: ids.join(',') }
    switch (action) {
      case 'mark':
        await router.push({ name: 'transfer', query: { ...query, mark: String(a.id) } })
        return
      case 'edit':
        await router.push({ name: 'transfer', query: { ...query, edit: String(a.id) } })
        return
      case 'accept':
        await router.push({ name: 'act', params: { id: a.id } })
        return
      case 'cancelPlan':
        await cancelPlan(a, ids)
        return
      case 'restore':
        await run_(() => restoreTransferPlans(a.id, ids), 'План возвращён')
        return
      case 'unaccept':
        await run_(() => unacceptTransfer(a.id, ids), 'Приёмка отменена, акт ждёт приёма')
        return
      case 'reject':
        if (await openDialog<Transfer>(ActRejectDialog, { actId: a.id, ids })) await done('В приёме отказано')
        return
      case 'cancel':
        if (await openDialog<true>(ActCancelDialog, { actId: a.id, number: a.number, ids })) await done('Акт отменён')
        return
      case 'comment':
        if (await openDialog<Transfer>(ActCommentDialog, { actId: a.id, comment: a.comment })) {
          await done('Примечания сохранены')
        }
    }
  }

  return { running, error, run }
}
