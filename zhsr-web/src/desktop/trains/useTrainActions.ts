import { ref } from 'vue'
import { useRouter } from 'vue-router'

import type { TripComposition, CompositionChange, CompositionWagon } from '@/api/composition'
import { cancelChangePlan, editChange, seqWagons } from '@/api/composition'
import { openDialog } from '@/shared/components/dialog/openDialog'
import { dictManager } from '@/shared/dict/DictManager'
import { isSeq, isWaiting } from '@/shared/trains/trainJournal'
import type { AttachChoice } from './attach'
import { changeBody, loadStopGroups } from './attach'
import ChangeEditDialog from './ChangeEditDialog.vue'
import ChangeUndoDialog from './ChangeUndoDialog.vue'
import { confirmCancelByWarnings } from './confirmByWarnings'
import MarkChangeDialog from './MarkChangeDialog.vue'
import TrainWagonSeqDialog from './TrainWagonSeqDialog.vue'

/**
 * Действия над составом выбранного маршрута рейса на экране состава рейса: прицепить, отцепить вагоны (из меню вагона —
 * с этим вагоном), переприцепить вагоны к другому маршруту рейса, задать порядок и нумерацию вагонов, отметить план,
 * отменить план, исправить запись журнала, удалить ошибочный факт. Прицепка, отцепка и переприцепка — отдельные экраны
 * (TrainCouplingPage), остальное — окна, они открываются здесь. Проверки и права — на сервере.
 *
 * @param o.card    состав рейса
 * @param o.at      плановое время по умолчанию, ISO
 * @param o.tripRoute выбранный маршрут рейса — к нему прицепляют и от него отцепляют
 * @param o.inProgress у записи журнала рейс в статусе «выполняется»: отметка спрашивает ответственных
 * @param o.changed состав изменился: поезд после изменения (null — перечитать)
 * @param o.failed  ошибка запроса — показать на странице
 */
export function useTrainActions(o: {
  card: () => Promise<TripComposition>
  at: () => string
  tripRoute: () => number | null
  inProgress: (c: CompositionChange) => boolean
  changed: (card: TripComposition | null) => void | Promise<void>
  failed: (e: unknown) => void
}) {
  const running = ref(false)
  const router = useRouter()

  async function run(work: () => Promise<TripComposition | null>) {
    running.value = true
    try {
      const card = await work()
      if (card !== undefined) await o.changed(card)
    } catch (e) {
      o.failed(e)
    } finally {
      running.value = false
    }
  }

  /** Открыть экран прицепки или отцепки выбранного маршрута рейса. */
  async function openCoupling(kind: 'attach' | 'detach', at: string, extra: Record<string, string> = {}) {
    const tripRoute = o.tripRoute()
    if (tripRoute === null) return
    await router.push({
      name: 'trip-coupling',
      params: { id: String(tripRoute), kind },
      query: { at, ...extra },
    })
  }

  /** Прицепить вагоны: экран выбора вагонов, места, позиции и ответственных. */
  const attach = () => openCoupling('attach', o.at())

  /**
   * Отцепить вагоны: экран выбора вагонов состава, места, времени и ответственных. Из меню вагона — с этим вагоном, уже
   * отмеченным.
   *
   * @param wagon       вагон из меню; null — кнопка «Отцепить вагоны»
   * @param factAllowed вагон в поезде по факту: экран открывается фактом; иначе — планом
   * @param plan        экран сразу планом
   * @param at          плановое время по умолчанию, ISO; null — как у экрана поезда
   */
  const detach = (wagon: CompositionWagon | null = null, factAllowed = true, plan = false, at: string | null = null) =>
    openCoupling('detach', at ?? o.at(), {
      ...(wagon ? { wagon: String(wagon.wagon) } : {}),
      ...(plan || !factAllowed ? { plan: '1' } : {}),
    })

  /** Порядок и нумерация вагонов: окно с составом, местом и временем. */
  async function seq() {
    let card: TripComposition
    let groups
    try {
      card = await o.card()
      groups = await loadStopGroups(card)
    } catch (e) {
      o.failed(e)
      return
    }
    const tripRoute = o.tripRoute()
    if (tripRoute === null) return
    const done = await openDialog<TripComposition>(TrainWagonSeqDialog, {
      card,
      groups,
      at: o.at(),
      tripRoute,
      submit: (choice: AttachChoice) => seqWagons(tripRoute, changeBody(choice.wagons, choice)),
    })
    if (done) await o.changed(done)
  }

  /** Отметить исполнение плана. */
  async function mark(c: CompositionChange) {
    try {
      await dictManager.prepareDicts('CrewDuty')
    } catch (e) {
      o.failed(e)
      return
    }
    const done = await openDialog<TripComposition>(MarkChangeDialog, { change: c, inProgress: o.inProgress(c) })
    if (done) await o.changed(done)
  }

  /** Отменить план: без предупреждений — сразу, без окна; с предупреждениями — после подтверждения. */
  async function cancel(c: CompositionChange) {
    running.value = true
    const ok = await confirmCancelByWarnings(c)
    running.value = false
    if (ok) await run(() => cancelChangePlan(c))
  }

  /** Исправить запись журнала: план — целиком, факт — основания. */
  async function edit(c: CompositionChange) {
    let card: TripComposition
    let groups
    try {
      card = await o.card()
      groups = isWaiting(c) ? await loadStopGroups(card) : []
      await dictManager.prepareDicts('WagonType', 'CrewDuty')
    } catch (e) {
      o.failed(e)
      return
    }
    const done =
      isSeq(c) && isWaiting(c)
        ? await openDialog<TripComposition>(TrainWagonSeqDialog, {
            card,
            groups,
            at: c.dt,
            change: c,
            submit: (choice: AttachChoice) => editChange(c, changeBody(choice.wagons, choice)),
          })
        : await openDialog<TripComposition>(ChangeEditDialog, { card, change: c, groups })
    if (done) await o.changed(done)
  }

  /** Удалить ошибочный факт — с подтверждением. */
  async function undo(c: CompositionChange) {
    const done = await openDialog<true>(ChangeUndoDialog, { change: c })
    if (done) await o.changed(null)
  }

  return { running, attach, detach, seq, mark, cancel, undo, edit }
}
