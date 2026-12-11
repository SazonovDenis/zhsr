import { isoDateTime } from '@/shared/format'
import type { UserRef } from './requests'
import type { TripRef, WagonRow } from './wagons'
import { http } from './http'
import type { TableSort } from '@/shared/components/table/types'

/** API актов приёма-передачи вагонов между депо, станцией и парком отстоя (Ф-АКТ-02). */

/** Расположение в акте: откуда или куда; заполнено ровно одно из полей. */
export interface TransferPlace {
  /** станция — id справочника Station */
  station: number | null
  /** депо — id справочника Depot */
  depot: number | null
  /** парк отстоя — id справочника Yard */
  yard: number | null
}

/** Акт приёма-передачи. */
export interface Transfer {
  id: number
  number: string
  /** откуда: ровно одно из fromStation, fromDepot, fromYard — id справочников Station, Depot, Yard */
  fromStation: number | null
  fromDepot: number | null
  fromYard: number | null
  /** куда: ровно одно из toStation, toDepot, toYard */
  toStation: number | null
  toDepot: number | null
  toYard: number | null
  /** участок акта — участок расположения «откуда», id справочника Section; null — у расположения участка нет */
  section: number | null
  /** вид работ — id справочника WorkType */
  workType: number | null
  /** состояние — константы ActStatus */
  actStatusType: number
  /** кто сдал: фамилия и инициалы */
  transferredByUsr: UserRef
  /** кто сдал строкой; null — сдающий выбран из сотрудников; не null — показывается вместо transferredByUsr */
  transferredByName: string | null
  /** кто оформил акт: тот, кто нажал «оформить»; может быть не сдавшим и не принявшим */
  createdByUsr: UserRef
  /** когда сдал, ISO с часовым поясом */
  transferredDt: string
  /** кто принял или отказал; null — приём не отмечен */
  receivedByUsr: UserRef | null
  /** кто принял строкой; null — принял сотрудник; не null — показывается вместо receivedByUsr */
  receivedByName: string | null
  receivedDt: string | null
  rejectReason: string | null
  /** вагоны; usrs — ответственные, назначенные актом, пусто — не назначены */
  wagons: { wagon: number; number: string; withProperty: boolean; usrs: UserRef[] }[]
  /** текущий сотрудник может принять вагоны или отказать */
  canReceive: boolean
  /** текущий сотрудник может отменить акт (Ф-АКТ-06) */
  canCancel: boolean
  /** текущий сотрудник может отменить приёмку двухшагового акта: акт снова ждёт приёма */
  canUnaccept: boolean
}

/** Вагон для акта: строка таблицы вагонов и акт, который ждёт приёма по этому вагону. */
export interface TransferWagon extends WagonRow {
  /** номер акта, который ожидает приёма с этим вагоном; null — вагон можно передать */
  pendingAct: string | null
  /** в акте, который ожидает приёма, вагон передаётся с имуществом; null — такого акта нет */
  pendingWithProperty: boolean | null
}

export interface TransferDraft {
  fromStation: number | null
  fromDepot: number | null
  fromYard: number | null
  toStation: number | null
  toDepot: number | null
  toYard: number | null
  /** кто сдал вагоны — для акта, проведённого сразу */
  transferredByUsr: number | null
  /** кто принял вагоны — для акта, проведённого сразу */
  receivedByUsr: number | null
  /** время акта: значение DatePicker, время браузера без пояса */
  transferredDt: string
  /** вагоны — id */
  wagons: { wagon: number; withProperty: boolean }[]
  /** ответственные за вагоны акта; пусто — не назначены */
  responsibleUsrs: number[]
}

/** Акты. states — константы ActStatus, пусто — все; sort — поле и направление, null — новые сдачи первыми. */
/** Фильтр списка актов: даты — 'YYYY-MM-DD'. */
export interface TransferFilter {
  /** состояния; пусто — все */
  states: number[]
  /** номер вагона: в акте есть вагон, номер которого содержит строку; пусто — все */
  query: string
  /** период: акт сдан или принят в период; null — без границы */
  from: string | null
  to: string | null
}

export async function fetchTransfers(filter: TransferFilter, sort: TableSort | null): Promise<Transfer[]> {
  const params = { ...filter, sort: sort?.field, desc: sort?.desc }
  return (await http.get<Transfer[]>('/transfers', { params })).data
}

/** Вагоны для акта: те, что стоят в расположении «откуда». */
export async function fetchTransferWagons(from: TransferPlace): Promise<TransferWagon[]> {
  return (await http.get<TransferWagon[]>('/transfers/wagons', { params: from })).data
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
  /** рейс текущего расположения; null — не в рейсе */
  trip: TripRef | null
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
export const transferFrom = (a: Transfer): TransferPlace => ({
  station: a.fromStation,
  depot: a.fromDepot,
  yard: a.fromYard,
})

/** Куда передаются вагоны акта. */
export const transferTo = (a: Transfer): TransferPlace => ({ station: a.toStation, depot: a.toDepot, yard: a.toYard })

/** Оформить акт. */
export async function createTransfer(draft: TransferDraft): Promise<Transfer> {
  const transferredDt = isoDateTime(new Date(draft.transferredDt))
  return (await http.post<Transfer>('/transfers', { ...draft, transferredDt })).data
}

/** Акт по номеру. */
export async function fetchTransfer(id: number): Promise<Transfer> {
  return (await http.get<Transfer>(`/transfers/${id}`)).data
}

/** Вагоны акта в их нынешнем расположении. */
export async function fetchTransferActWagons(id: number): Promise<TransferWagon[]> {
  return (await http.get<TransferWagon[]>(`/transfers/${id}/wagons`)).data
}

/** Принявший вагоны при приёме акта: сотрудник из списка. */
export interface TransferAccept {
  /** ответственные за вагоны акта; пусто — не назначены */
  responsibleUsrs: number[]
  receivedByUsr: number | null
}

/** Принять все вагоны акта. */
export async function acceptTransfer(id: number, body: TransferAccept): Promise<Transfer> {
  return (await http.post<Transfer>(`/transfers/${id}/accept`, body)).data
}

/** Отменить приёмку двухшагового акта: вагоны возвращаются, акт снова ждёт приёма. */
export async function unacceptTransfer(id: number): Promise<Transfer> {
  return (await http.post<Transfer>(`/transfers/${id}/unaccept`)).data
}

/** Отказать в приёме с причиной. */
export async function rejectTransfer(id: number, reason: string): Promise<Transfer> {
  return (await http.post<Transfer>(`/transfers/${id}/reject`, { reason })).data
}
