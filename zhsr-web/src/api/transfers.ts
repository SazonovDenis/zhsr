import { isoDateTime } from '@/shared/format'
import type { UserRef } from './requests'
import type { PlanProblem, WagonCheck } from './composition'
import type { TripRouteRef, WagonRow } from './wagons'
import { http } from './http'
import type { TableSort } from '@/shared/components/table/types'

/** API актов передачи вагонов между депо, станцией и парком отстоя (Ф-АКТ-02). */

/** Расположение в акте: откуда или куда; заполнено ровно одно из полей. */
export interface TransferPlace {
  /** станция — id справочника Station */
  station: number | null
  /** депо — id справочника Depot */
  depot: number | null
  /** парк отстоя — id справочника Yard */
  yard: number | null
}

/** Запись передачи одного вагона (transfer_wagon): план или факт. */
export interface TransferRecord extends TransferPlace {
  id: number
  transferAct: number
  /** вагон — id */
  wagon: number
  number: string
  /** с имуществом; null — в плане не указано */
  withProperty: boolean | null
  /** слой — константы TransferKind */
  kind: number
  /** состояние плана — константы TransferPlanStatus; null — факт */
  planStatus: number | null
  /** состояние приёма — константы TransferStatus; null — план */
  transferStatusType: number | null
  /** плановое время у плана, время сдачи у факта */
  dt: string
  fromStation: number | null
  fromDepot: number | null
  fromYard: number | null
  toStation: number | null
  toDepot: number | null
  toYard: number | null
  section: number | null
  transferredByUsr: UserRef | null
  receivedByUsr: UserRef | null
  receivedDt: string | null
  rejectReason: string | null
  /** примечания приёма этого вагона; null — нет */
  receiveComment: string | null
  cancelReason: string | null
  cancelledByUsr: UserRef | null
  cancelledDt: string | null
  /** плановое время плана, отработанного фактом; null — факт без плана или план */
  planDt: string | null
  /** по плану вагон уже сдан и ждёт приёма */
  planPending: boolean
  /** ответственные: у факта — назначенные передачей, у плана — выбранные в плане */
  usrs: UserRef[]
}

/** Передача вагонов одним действием: акт передачи и записи его вагонов. */
export interface Transfer {
  id: number
  number: string
  /** основания, примечания */
  comment: string | null
  /** кто оформил: может быть не сдавшим и не принявшим */
  createdByUsr: UserRef
  createdDt: string
  /** слой записей вагонов — константы TransferKind */
  kind: number
  /** откуда: ровно одно из fromStation, fromDepot, fromYard — id справочников Station, Depot, Yard */
  fromStation: number | null
  fromDepot: number | null
  fromYard: number | null
  /** куда: ровно одно из toStation, toDepot, toYard */
  toStation: number | null
  toDepot: number | null
  toYard: number | null
  /** участок расположения «откуда», id справочника Section; null — у расположения участка нет */
  section: number | null
  /** плановое время у плана, время сдачи у факта */
  dt: string
  /** кто сдал (у плана — кто должен сдать); null — в плане не указан */
  transferredByUsr: UserRef | null
  /** кто принял или отказал (у плана — кто должен принять); null — не указан */
  receivedByUsr: UserRef | null
  receivedDt: string | null
  rejectReason: string | null
  wagons: TransferRecord[]
  /** текущий сотрудник может сдать вагоны: сдающая сторона или планировщик */
  canGive: boolean
  /** текущий сотрудник может принять вагоны: принимающая сторона, планировщик или администратор */
  canTake: boolean
}

/** Вагон для передачи: строка таблицы вагонов, ожидающая приёма передача и ближайший ожидающий план. */
export interface TransferWagon extends WagonRow {
  /** номер акта, который ожидает приёма с этим вагоном; null — вагон можно передать фактом */
  pendingAct: string | null
  /** в акте, который ожидает приёма, вагон передаётся с имуществом; null — такого акта нет */
  pendingWithProperty: boolean | null
  /** акт ближайшего ожидающего плана передачи; null — плана нет */
  plannedAct: number | null
  plannedDt: string | null
  plannedToStation: number | null
  plannedToDepot: number | null
  plannedToYard: number | null
  /** номер акта этого плана; null — плана нет */
  plannedActNumber: string | null
  /** откуда по этому плану: одно из трёх */
  plannedFromStation: number | null
  plannedFromDepot: number | null
  plannedFromYard: number | null
  /** когда вагон окажется в «откуда» по другим планам; null — стоит там или не окажется */
  expectedDt: string | null
}

export interface TransferDraft {
  fromStation: number | null
  fromDepot: number | null
  fromYard: number | null
  toStation: number | null
  toDepot: number | null
  toYard: number | null
  /** true — факт, false — план */
  fact: boolean
  /** плановое время или время акта: значение DatePicker, время браузера без пояса */
  dt: string | null
  transferredByUsr: number | null
  receivedByUsr: number | null
  /** основания, примечания */
  comment: string
  /** вагоны — id; plan — отмечаемый или исправляемый план (TransferRecord.id) */
  wagons: { wagon: number; withProperty: boolean | null; plan: number | null }[]
  /** ответственные за вагоны; пусто — не назначены */
  responsibleUsrs: number[]
}

/** Фильтр списка актов: даты — 'YYYY-MM-DD'. */
export interface TransferFilter {
  /** состояния приёма (TransferStatus); оба списка состояний пусты — все */
  states: number[]
  /** состояния плана (TransferPlanStatus) */
  planStates: number[]
  /** номер вагона: в акте есть вагон, номер которого содержит строку; пусто — все */
  query: string
  /** период: плановое время, время сдачи или приёма в периоде; null — без границы */
  from: string | null
  to: string | null
}

export async function fetchTransfers(filter: TransferFilter, sort: TableSort | null): Promise<Transfer[]> {
  const params = { ...filter, sort: sort?.field, desc: sort?.desc }
  return (await http.get<Transfer[]>('/transfers', { params })).data
}

/** Вагоны для передачи: стоящие в расположении «откуда»; plan — ещё и те, что могут оказаться в нём. */
export async function fetchTransferWagons(from: TransferPlace, plan: boolean): Promise<TransferWagon[]> {
  return (await http.get<TransferWagon[]>('/transfers/wagons', { params: { ...from, plan } })).data
}

/** Расположение участка и сколько вагонов в нём стоит; заполнено одно из station, depot, yard. */
export interface TransferPlaceWagons extends TransferPlace {
  wagonCount: number
}

/** Сколько вагонов стоит в каждом расположении участка; расположений без вагонов в ответе нет. */
export async function fetchTransferPlaces(section: number): Promise<TransferPlaceWagons[]> {
  return (await http.get<TransferPlaceWagons[]>('/transfers/places', { params: { section } })).data
}

/** Сотрудник в выборе участников акта: принадлежность и где он сейчас. */
export interface TransferUser extends UserRef {
  /** полное ФИО: по нему ищут в списке; name — фамилия и инициалы */
  fullName: string | null
  /** роли сотрудника — id справочника Role; пусто — ролей нет */
  roles: number[]
  /** организация сотрудника — id справочника Organization */
  organization: number | null
  /** филиал принадлежности — id справочника Branch; null — принадлежность не филиал или её нет */
  branch: number | null
  /** депо принадлежности — id справочника Depot; null — принадлежность не депо или её нет */
  depot: number | null
  /** парк отстоя принадлежности — id справочника Yard; null — принадлежность не парк или её нет */
  yard: number | null
  /** станция принадлежности — id справочника Station; null — принадлежность не станция или её нет */
  station: number | null
  /** участок принадлежности: явный или участок станции, депо или парка отстоя — id справочника Section; null — нет */
  section: number | null
  /** станция текущего расположения — id справочника Station; null — расположение не станция или его нет */
  locationStation: number | null
  /** депо текущего расположения — id справочника Depot; null — расположение не депо или его нет */
  locationDepot: number | null
  /** парк отстоя текущего расположения — id справочника Yard; null — расположение не парк или его нет */
  locationYard: number | null
  /** маршрут рейса текущего расположения; null — не в рейсе */
  tripRoute: TripRouteRef | null
  /** станция узла акта, на которую рейс сотрудника придёт по расписанию — id справочника Station; null — не в рейсе или рейс не заходит */
  arrivalStation: number | null
  /** когда рейс сотрудника придёт на станцию arrivalStation, ISO с часовым поясом */
  arrivalDt: string | null
  /** рекомендован: сотрудник узла акта с нужной ролью */
  recommended: boolean
  /** сейчас не в узле акта: в другом участке или в рейсе */
  outside: boolean
}

/** Сотрудники участка любой роли — кандидаты в ответственные за вагоны акта. */
export async function fetchTransferStaff(section: number): Promise<TransferUser[]> {
  return (await http.get<TransferUser[]>('/transfers/staff', { params: { section } })).data
}

/**
 * Все сотрудники для выбора сдающего и принимающего; не из участка помечены outside, сотрудники участка с ролью role —
 * recommended.
 */
export async function fetchTransferUsers(section: number, role: number): Promise<TransferUser[]> {
  return (await http.get<TransferUser[]>('/transfers/users', { params: { section, role } })).data
}

/** Откуда передаются вагоны акта. */
export const transferFrom = (a: TransferEnds): TransferPlace => ({
  station: a.fromStation,
  depot: a.fromDepot,
  yard: a.fromYard,
})

/** Куда передаются вагоны акта. */
export const transferTo = (a: TransferEnds): TransferPlace => ({
  station: a.toStation,
  depot: a.toDepot,
  yard: a.toYard,
})

type TransferEnds = Pick<Transfer, 'fromStation' | 'fromDepot' | 'fromYard' | 'toStation' | 'toDepot' | 'toYard'>

/** Тело запроса передачи: время — с поясом. */
const draftBody = (draft: TransferDraft) => ({ ...draft, dt: draft.dt ? isoDateTime(new Date(draft.dt)) : null })

/** Оформить передачу: план или факт. */
export async function createTransfer(draft: TransferDraft): Promise<Transfer> {
  return (await http.post<Transfer>('/transfers', draftBody(draft))).data
}

/** Исправить ожидающие планы. */
export async function editTransfer(id: number, draft: TransferDraft): Promise<Transfer> {
  return (await http.put<Transfer>(`/transfers/${id}`, draftBody(draft))).data
}

/** Проверка передачи по вагонам перед сохранением: отказ пробной передачи вагона — его блокер (сервер). */
export async function fetchTransferChecks(draft: TransferDraft): Promise<WagonCheck[]> {
  if (draft.wagons.length === 0) return []
  return (await http.post<WagonCheck[]>('/transfers/check', draftBody(draft))).data
}

/** Что будет мешать планам вагонов, если сохранить передачу. */
export async function fetchTransferProblems(draft: TransferDraft): Promise<PlanProblem[]> {
  return (await http.post<PlanProblem[]>('/transfers/problems', draftBody(draft))).data
}

/** Действие над записями, о последствиях которого предупреждают. */
export type TransferProblemAction = 'cancel' | 'restore' | 'undo'

/** Что будет мешать планам вагонов после отмены плана, его возврата или отмены факта. */
export async function fetchTransferActionProblems(
  id: number,
  transferWagons: number[],
  action: TransferProblemAction,
): Promise<PlanProblem[]> {
  return (await http.post<PlanProblem[]>(`/transfers/${id}/plan-problems`, { transferWagons, action })).data
}

/** Акт по номеру. */
export async function fetchTransfer(id: number): Promise<Transfer> {
  return (await http.get<Transfer>(`/transfers/${id}`)).data
}

/** Вагоны акта в их нынешнем расположении. */
export async function fetchTransferActWagons(id: number): Promise<TransferWagon[]> {
  return (await http.get<TransferWagon[]>(`/transfers/${id}/wagons`)).data
}

/** Приём вагонов акта. */
export interface TransferAccept {
  transferWagons: number[]
  /** ответственные; пусто — не назначены */
  responsibleUsrs: number[]
  receivedByUsr: number | null
  /** примечания приёма */
  comment: string
}

/** Принять вагоны акта. */
export async function acceptTransfer(id: number, body: TransferAccept): Promise<Transfer> {
  return (await http.post<Transfer>(`/transfers/${id}/accept`, body)).data
}

/** Отменить приёмку вагонов, принятых в два шага: вагоны возвращаются, передача снова ждёт приёма. */
export async function unacceptTransfer(id: number, transferWagons: number[]): Promise<Transfer> {
  return (await http.post<Transfer>(`/transfers/${id}/unaccept`, { transferWagons })).data
}

/** Отказать в приёме с причиной. */
export async function rejectTransfer(id: number, transferWagons: number[], reason: string): Promise<Transfer> {
  return (await http.post<Transfer>(`/transfers/${id}/reject`, { transferWagons, reason })).data
}

/** Отменить ожидающие планы вагонов. */
export async function cancelTransferPlans(id: number, transferWagons: number[]): Promise<Transfer> {
  return (await http.post<Transfer>(`/transfers/${id}/plan-cancel`, { transferWagons })).data
}

/** Вернуть отменённые планы вагонов. */
export async function restoreTransferPlans(id: number, transferWagons: number[]): Promise<Transfer> {
  return (await http.post<Transfer>(`/transfers/${id}/plan-restore`, { transferWagons })).data
}

/** Исправить основания, примечания акта. */
export async function commentTransfer(id: number, comment: string): Promise<Transfer> {
  return (await http.post<Transfer>(`/transfers/${id}/comment`, { comment })).data
}

/** Шаг цепочки событий вагона до расположения «откуда»: текущее расположение или запланированное событие. */
export interface TransferChainStep {
  /** константы WagonLocationCause */
  cause: number
  /** время события; null — текущее расположение */
  dt: string | null
  /** маршрут рейса прицепки, отцепки или прибытия; у текущего расположения «в рейсе» — этот маршрут рейса */
  tripRoute: TripRouteRef | null
  /** станция прицепки; у других шагов null */
  station: number | null
  /** где вагон после шага: вид расположения (LocationType) и id по виду; null — неизвестно */
  locationType: number | null
  place: number | null
}

/** Цепочка событий, которая приведёт вагон в расположение «откуда». */
export async function fetchTransferChain(wagon: number, from: TransferPlace): Promise<TransferChainStep[]> {
  return (await http.get<TransferChainStep[]>('/transfers/wagon-chain', { params: { wagon, ...from } })).data
}
