import type { AttachPreview } from '@/api/composition'
import type { TimelineCandidate } from '@/api/timeline'

/** Передача вагона фактом перед прицепкой, введённая пользователем. */
export interface TransferStepValue {
  /** время передачи, ISO */
  dt: string
  withProperty: boolean
  /** кто сдал и кто принял — id; в проверке незаполненного окна — null */
  transferredByUsr: number | null
  receivedByUsr: number | null
  /** ФИО сдавшего и принявшего: для показа шага */
  giver: string
  receiver: string
  /** основания, примечания акта передачи */
  comment: string
  /** ответственные за вагон после передачи; пусто — не назначены */
  responsibleUsrs: number[]
}

/** Что нужно окну передачи, чтобы оформить её перед прицепкой одного вагона. */
export interface TransferStep {
  wagon: number
  number: string
  /** откуда и куда — коды расположений (shared/transferPlace.ts) */
  from: string
  to: string
  /** время передачи по умолчанию, ISO: на минуту раньше прицепки */
  dt: string
  /** введённое раньше; null — ещё не вводили */
  value: TransferStepValue | null
  /** прицепка, перед которой идёт передача, — для показа */
  attach: {
    /** маршрут рейса словами */
    tripRoute: string
    station: number | null
    /** время прицепки, ISO */
    dt: string
    /** номер в поезде; null — вагон не отмечен, номера ещё нет */
    num: number | null
  }
  /** остальные операции вагона на таймлайне при передаче во время dt: отцепка и прицепка */
  others: (dt: string) => TimelineCandidate[]
  /**
   * проверка сервера: блокеры — всех операций вагона, конфликты планов — только передачи (конфликты прицепки — в окне
   * прицепки); блокера всей передачи нет — он у вагона
   */
  check: (value: Omit<TransferStepValue, 'giver' | 'receiver'>) => Promise<AttachPreview & { blocker: null }>
}
