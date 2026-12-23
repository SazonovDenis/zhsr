import { http } from './http'
import type { Msg } from './http'
import type { UserRef, WagonRef } from './requests'
import type { TrainRef, TripRef, TripRouteRef } from './wagons'

/**
 * API состава рейса: журнал состава всех маршрутов рейса и участие вагонов (план и факт), прицепка, отцепка,
 * переприцепка, порядок и нумерация вагонов, отметка и отмена плана, удаление ошибочного факта, занятость вагонов,
 * поезд вагона.
 */

/** Вагон порядка и нумерации — строка trip_route_wagon_change_item. */
export interface CompositionChangeItem {
  wagon: WagonRef
  /** позиция в составе маршрута рейса, с 1 */
  seq: number
  /** номер вагона в составе */
  num: number
  /** у факта и ожидающего плана: номер вагона до операции; null — вагона в составе не было */
  prevNum: number | null
  /** у ожидающего плана: номер, который вагон получит, если num занят; иначе null */
  expectedNum: number | null
}

/**
 * Запись журнала состава, план или факт: прицепка или отцепка вагона или порядок и нумерация вагонов маршрута рейса;
 * вне рейса — отцепка вагона от поезда на станции.
 */
export interface CompositionChange {
  id: number
  /** маршрут рейса; null — операция вне рейса */
  tripRoute: TripRouteRef | null
  /** вагон прицепки или отцепки; у порядка и нумерации null */
  wagon: WagonRef | null
  /** порядок и нумерация: все вагоны состава по позициям; у прицепки и отцепки пусто */
  tripRouteWagonChangeItem: CompositionChangeItem[]
  /** слой — константы TripRouteWagonKind */
  kind: number
  /** статус плана — константы TripRouteWagonPlanStatus; у факта null */
  planStatus: number | null
  /** вид — константы TripRouteWagonChangeType */
  changeType: number
  /** время, ISO: у плана плановое, у факта фактическое */
  dt: string
  /** позиция, на которую прицепляют вагон, с 1; иначе null */
  seq: number | null
  /** номер, с которым прицепляют вагон; иначе null */
  num: number | null
  /** поезд, в который вагон входит прицепкой или из которого выходит отцепкой; у порядка и нумерации null */
  train: TrainRef | null
  /** у ожидающего плана прицепки: номер, который вагон получит, если num занят; иначе null */
  expectedNum: number | null
  /** у порядка и нумерации (факт или ожидающий план): меняется порядок вагонов */
  seqChanged: boolean
  /** у порядка и нумерации (факт или ожидающий план): меняются номера вагонов */
  numChanged: boolean
  /** станция операции вне рейса — id справочника Station; на маршруте рейса null — см. stopStation */
  station: number | null
  /** остановка маршрута рейса (route_station.id); null — вне рейса */
  routeStation: number | null
  /** станция остановки routeStation; вне рейса null */
  stopStation: number | null
  /** у факта: отработанный им план (id записи журнала); null — факт без плана */
  tripRouteWagonChangePlan: number | null
  /** кто внёс */
  usr: UserRef
  /** у плана на остановке в пути: ответственные выбраны заранее */
  responsibleChosen: boolean
  /** выбранные заранее ответственные; пусто при responsibleChosen — «не назначен» */
  responsibleUsrs: UserRef[]
  /** основания, примечания */
  comment: string | null
  /** у факта по плану: плановое время, ISO */
  planDt: string | null
  /** у факта по плану: плановая станция — id справочника Station */
  planStation: number | null
  /** у отработанного плана: факт, который его отработал (id записи журнала); иначе null */
  fact: number | null
  /** у плана: плановое время прошло, план не отмечен */
  overdue: boolean
  /** текущий сотрудник может отметить план */
  canMark: boolean
  /** текущий сотрудник может отменить план */
  canCancel: boolean
  /** текущий сотрудник может удалить ошибочный факт (если факт последний у маршрута рейса) */
  canUndo: boolean
  /** у отменённого плана: текущий сотрудник может вернуть план */
  canRestore: boolean
  /** текущий сотрудник может исправить запись: ожидающий план — целиком, факт — основания */
  canEdit: boolean
}

/** Станция записи журнала: станция остановки маршрута рейса, вне рейса — станция операции. */
export function changeStation(c: Pick<CompositionChange, 'station' | 'stopStation'>): number | null {
  return c.stopStation ?? c.station
}

/** Участие вагона в составе маршрута рейса: позиция и номер с периодом действия, слой — факт или ожидаемый состав. */
export interface CompositionState {
  id: number
  /** маршрут рейса — trip_route.id */
  tripRoute: number
  /** вагон — wagon.id */
  wagon: number
  /** слой — константы TripRouteWagonKind */
  kind: number
  /** позиция в составе, с 1 */
  seq: number
  /** номер вагона в составе */
  num: number
  /** начало периода, ISO */
  dbeg: string
  /** конец периода, ISO; null — запись открыта */
  dend: string | null
}

/** Вагон состава с текущими расположением, состоянием, ответственными и поездом. */
export interface CompositionWagon {
  /** wagon.id */
  wagon: number
  number: string
  /** тип вагона — id справочника WagonType */
  wagonType: number
  /** класс вагона — константы WagonClass */
  wagonClass: number
  /** модель вагона — id справочника WagonModel; null — не задана */
  modelType: number | null
  /** вид расположения — id справочника LocationKind (константы LocationType) */
  locationType: number | null
  /** место расположения по виду: станция, депо, парк отстоя или маршрут рейса */
  place: number | null
  /** станция расположения: только если вагон стоит на станции */
  station: number | null
  /** участок расположения; у вагона в рейсе — null */
  section: number | null
  /** маршрут рейса, в котором вагон сейчас; null — вагон не в рейсе */
  tripRoute: TripRouteRef | null
  /** состояние — id справочника WagonState */
  wagonStatusType: number
  /** с какого времени текущее состояние, ISO */
  dbegStatus: string
  /** текущая запись журнала ответственных (wagon_responsible.id); null — журнал ответственных пуст */
  wagonResponsible: number | null
  /** текущие ответственные за вагон, по ФИО; пусто — не назначены */
  responsibleUsrs: UserRef[]
  /** пассажирский вагон: норма проводников — только для пассажирских */
  passenger: boolean
  /** поезд вагона сейчас по факту; null — вагон не в поезде */
  train: TrainRef | null
}

/** Маршрут рейса на экране состава: отметки отправления и прибытия, остановки, последний факт. */
export interface CompositionMark {
  tripRoute: TripRouteRef
  /** маршрут — id маршрута */
  route: number
  /** состояние маршрута рейса — константы TripStatus */
  tripStatusType: number
  /** плановое отправление, ISO */
  plannedDt: string
  /** фактическое отправление, ISO; null — не отправлен */
  departedDt: string | null
  /** фактическое прибытие, ISO; null — не прибыл */
  arrivedDt: string | null
  /** плановое прибытие, ISO */
  arrival: string
  /** время последнего факта журнала маршрута рейса, ISO: раньше него факт не вносится; null — фактов нет */
  lastFactDt: string | null
  /** остановки маршрута по порядку — id справочника Station */
  stops: number[]
  /** остановки маршрута по порядку — route_station.id */
  routeStations: number[]
  /** время стоянки на остановках по расписанию маршрута рейса, ISO, по порядку stops */
  stopTimes: string[]
  /** кто отменил маршрут рейса; null — не отменён или в истории действий нет */
  cancelledByUsr: UserRef | null
  /** когда отменили, ISO */
  cancelledDt: string | null
}

/** Состав рейса: маршруты рейса, журнал всех маршрутов рейса одной шкалой и участие вагонов. */
export interface TripComposition {
  trip: TripRef
  /** состояние рейса — константы TripStatus */
  tripStatusType: number
  /** маршруты рейса по порядку */
  tripRoutes: CompositionMark[]
  /** журнал: факты и ожидающие планы всех маршрутов рейса, по времени */
  changes: CompositionChange[]
  /** планы, отменённые вместе с отменёнными маршрутами рейса, по времени: только для показа */
  cancelled: CompositionChange[]
  /** участие вагонов в маршрутах рейса: оба слоя, вся история */
  states: CompositionState[]
  /** вагоны из журнала и участия с текущими расположением и состоянием */
  compositionWagons: CompositionWagon[]
  /** текущий сотрудник может менять состав */
  canEdit: boolean
  /** текущий сотрудник может прицеплять и отцеплять: кто меняет состав, у маршрута рейса в пути — ещё ЛНП и мастер депо */
  canCouple: boolean
}

/** Состав рейса. */
export async function fetchTripComposition(tripId: number): Promise<TripComposition> {
  return (await http.get<TripComposition>(`/trips/${tripId}/composition`)).data
}

/** Расположение, состояние и ответственные вагона на момент. */
export interface CompositionMomentWagon {
  wagon: number
  locationType: number | null
  place: number | null
  station: number | null
  /** маршрут рейса, в котором вагон на момент; null — вагон не в рейсе */
  tripRoute: TripRouteRef | null
  /** состояние — id справочника WagonState; null — на момент неизвестно */
  wagonStatusType: number | null
  /** с какого времени состояние на момент, ISO; null — неизвестно */
  dbegStatus: string | null
  responsibleUsrs: UserRef[]
}

/** Данные вагонов состава на момент. */
export interface CompositionMoment {
  wagons: CompositionMomentWagon[]
  /** id проводников бригады рейса, у которых на момент категория «старший проводник» */
  seniors: number[]
}

/** Расположение, состояние и ответственные вагонов маршрута рейса на момент at (ISO): plan — ожидаемые по планам. */
export async function fetchCompositionMoment(
  tripRoute: number,
  at: string,
  plan: boolean,
  wagons: number[],
): Promise<CompositionMoment> {
  const params = { at, plan, wagons: wagons.join(',') }
  return (await http.get<CompositionMoment>(`/trip-routes/${tripRoute}/moment`, { params })).data
}

/** Занятость вагона в маршруте рейса. */
export interface WagonBusy {
  number: string
  tripRoute: TripRouteRef
  /** с какого времени вагон в составе, ISO */
  dbeg: string
  /** до какого времени, ISO; null — без конца */
  dend: string | null
}

/**
 * Прицепка, отцепка, порядок и нумерация на маршруте рейса. fact — факт или план; time — факт: фактическое время (null
 * — сейчас), план: плановое время (null — время стоянки на остановке); routeStation — остановка маршрута; seq —
 * прицепка: позиция первого вагона, вагоны встают подряд (null — в конец); responsibleUsrs — у факта в маршруте рейса в
 * статусе «выполняется» (пусто — не назначены), у плана — выбранные заранее (null — не выбраны).
 */
export interface CompositionChangeBody {
  /** вагоны — id */
  wagons: number[]
  /** прицепка, порядок и нумерация: номера вагонов в составе, по одному на вагон; null — номер по порядку */
  nums?: (number | null)[]
  fact: boolean
  time: string | null
  routeStation: number | null
  seq: number | null
  comment: string
  responsibleUsrs: number[] | null
}

/**
 * Отметка исполнения плана: time — фактическое время (null — сейчас); seq — фактическая позиция прицепки (null —
 * позиция плана); comment — основания факта (null — как у плана); responsibleUsrs — в маршруте рейса в пути.
 */
export interface MarkBody {
  /** прицепка: номер вагона в составе; null — номер плана, а занят он — свободный */
  num?: number | null
  time: string | null
  seq: number | null
  comment: string | null
  responsibleUsrs: number[] | null
}

/**
 * Формирующая операция перед прицепкой: cause — TimelineCause.DETACH (отцепка от другого маршрута рейса: tripRoute,
 * routeStation, dt — время отцепки по плану) или TimelineCause.TRANSFER (передача из депо или парка отстоя на
 * станцию прицепки: fromDepot, fromYard или fromStation — другая станция узла, где вагон отцеплен; время — dt или
 * время прицепки).
 */
export interface AttachStep {
  cause: number
  dt: string | null
  tripRoute: number | null
  routeStation: number | null
  fromDepot: number | null
  fromYard: number | null
  fromStation: number | null
  /** передача фактом: данные акта; null — ещё не оформлена; у плана и отцепки нет */
  transfer?: AttachTransfer | null
}

/** Данные передачи фактом перед прицепкой: акт проводится сразу принятым. */
export interface AttachTransfer {
  withProperty: boolean
  transferredByUsr: number | null
  receivedByUsr: number | null
  /** основания, примечания */
  comment: string
  /** ответственные за вагон после передачи; пусто — не назначены */
  responsibleUsrs: number[]
}

/** Вагон пакетной прицепки: номер в составе (null — по порядку) и формирующие операции перед прицепкой. */
export interface AttachWagonItem {
  wagon: number
  num: number | null
  steps: AttachStep[]
}

/** Пакетная прицепка: у каждого вагона формирующие операции и сама прицепка, всё одной транзакцией. */
export interface AttachBody {
  fact: boolean
  time: string | null
  routeStation: number | null
  seq: number | null
  comment: string
  responsibleUsrs: number[] | null
  wagons: AttachWagonItem[]
}

/**
 * Проверка операции (прицепки, отцепки, передачи) для одного вагона — сервер: блокеры (сохранение их отклонит),
 * предупреждения и не хватает ли данных предварительного шага: времени или оформленной передачи.
 */
export interface WagonCheck {
  wagon: number
  blockers: Msg[]
  warnings: Msg[]
  stepsUnset: boolean
}

/** Проверка пакетной прицепки: по вагонам и конфликты планов после неё. */
export interface AttachPreview {
  wagons: WagonCheck[]
  problems: PlanProblem[]
}

/** Проверить пакетную прицепку перед сохранением: правила — сервера, те же, что у сохранения. */
export async function fetchAttachProblems(tripRoute: number, body: AttachBody): Promise<AttachPreview> {
  if (body.wagons.length === 0) return { wagons: [], problems: [] }
  return (await http.post<AttachPreview>(`/trip-routes/${tripRoute}/attach-problems`, body)).data
}

/** Проверить передачу фактом перед прицепкой: блокеры всех операций вагона, конфликты планов — только передачи. */
export async function fetchAttachTransferProblems(tripRoute: number, body: AttachBody): Promise<AttachPreview> {
  return (await http.post<AttachPreview>(`/trip-routes/${tripRoute}/attach-transfer-problems`, body)).data
}

/** Прицепить вагоны к маршруту рейса фактом или планом: с формирующими операциями. */
export async function attachWagons(tripRoute: number, body: AttachBody): Promise<TripComposition> {
  return (await http.post<TripComposition>(`/trip-routes/${tripRoute}/attach`, body)).data
}

/** Проверка отцепки по вагонам перед сохранением: блокеры и предупреждения считает сервер. */
export async function fetchDetachChecks(tripRoute: number, body: CompositionChangeBody): Promise<WagonCheck[]> {
  if (body.wagons.length === 0) return []
  return (await http.post<WagonCheck[]>(`/trip-routes/${tripRoute}/detach-check`, body)).data
}

/** Отцепить вагоны от маршрута рейса фактом или планом. */
export async function detachWagons(tripRoute: number, body: CompositionChangeBody): Promise<TripComposition> {
  return (await http.post<TripComposition>(`/trip-routes/${tripRoute}/detach`, body)).data
}

/**
 * Задать порядок и нумерацию вагонов фактом или планом: body.wagons — все вагоны состава в новом порядке, body.nums —
 * их номера; seq и responsibleUsrs не используются.
 */
export async function seqWagons(tripRoute: number, body: CompositionChangeBody): Promise<TripComposition> {
  return (await http.post<TripComposition>(`/trip-routes/${tripRoute}/seq`, body)).data
}

/** Запись журнала состава в адресе: id. */
export type CompositionJournalId = Pick<CompositionChange, 'id'>

const journalUrl = (c: CompositionJournalId) => `/composition-journal/${c.id}`

/** Отметить исполнение плана: факт по плану. */
export async function markChange(c: CompositionJournalId, body: MarkBody): Promise<TripComposition> {
  return (await http.post<TripComposition>(`${journalUrl(c)}/done`, body)).data
}

/** Отменить план. */
export async function cancelChangePlan(c: CompositionJournalId): Promise<TripComposition> {
  return (await http.post<TripComposition>(`${journalUrl(c)}/cancel`)).data
}

/** Вернуть отменённый план: снова «ожидает». */
export async function restoreChangePlan(c: CompositionJournalId): Promise<TripComposition> {
  return (await http.post<TripComposition>(`${journalUrl(c)}/restore`)).data
}

/**
 * Исправить запись журнала: ожидающий план — время, остановку, позицию и основания (wagons и fact не используются),
 * факт — только основания (comment).
 */
export async function editChange(c: CompositionJournalId, body: CompositionChangeBody): Promise<TripComposition> {
  return (await http.put<TripComposition>(journalUrl(c), body)).data
}

/** Удалить ошибочный факт без истории. */
export async function undoChange(c: CompositionJournalId): Promise<TripComposition> {
  return (await http.delete<TripComposition>(journalUrl(c))).data
}

/** Занятость вагонов в маршрутах рейса с времени from (ISO; null — сейчас). */
export async function fetchWagonBusy(wagons: number[], from: string | null): Promise<WagonBusy[]> {
  if (wagons.length === 0) return []
  return (await http.get<WagonBusy[]>('/composition/busy', { params: { wagons, from } })).data
}

/**
 * Неготовность вагона к прицепке или к маршруту рейса: занятость в другом маршруте рейса (tripRoute, dbeg, dend, fact;
 * на каждый маршрут рейса своя запись) или расположение (locationType, place, station, needStation).
 */
export interface WagonProblem {
  wagon: WagonRef
  /** константы WagonProblemType */
  wagonProblemType: number
  /** уровень пункта готовности — константы ReadinessLevel */
  readinessLevel: number
  /** когда нужен вагон, ISO */
  needDt: string
  /** где будет вагон: вид расположения (LocationType) и id по виду; null — неизвестно */
  locationType: number | null
  place: number | null
  /** станция расположения; null — вагон в рейсе */
  station: number | null
  /** на какой станции вагон нужен */
  needStation: number | null
  /** где вагон нужен плану передачи (вид PLACE): вид расположения «откуда» и id по виду; иначе null */
  needLocationType: number | null
  needPlace: number | null
  /** почему вагон окажется в этом расположении — константы WagonLocationCause; null — вид «в другом рейсе» */
  causeType: number | null
  /** время прибытия или отцепки, ISO */
  causeDt: string | null
  /** маршрут рейса прибытия или запланированной отцепки */
  causeTripRoute: TripRouteRef | null
  /** станция прибытия маршрута рейса, в котором вагон сейчас */
  causeStation: number | null
  /** причина — другой план: планы конкурируют за вагон */
  competition: boolean
  /** другой маршрут рейса */
  tripRoute: TripRouteRef | null
  /** с какого времени вагон в другом маршруте рейса, ISO */
  dbeg: string | null
  /** когда вагон освободится, ISO; null — без конца */
  dend: string | null
  /** станция освобождения; null — не известна */
  dendStation: number | null
  /** вагон в другом маршруте рейса по факту; у причины «передача» — передача, которая ожидает приёма */
  fact: boolean
}

/** Маршрут рейса или план передачи, у вагонов которых есть неготовность. */
export interface PlanProblem {
  /** плановое отправление маршрута рейса или плановое время передачи, ISO */
  dt: string
  /** строка плана передачи вагонов */
  transfer: boolean
  /** акт плана передачи в списке проблем планов; иначе null */
  transferAct: number | null
  /** маршрут рейса; null — передача */
  tripRoute: TripRouteRef | null
  problems: WagonProblem[]
}

/**
 * Прицепка или отцепка, которую пользователь собирается сохранить: маршрут рейса, вагоны (id), вид
 * (TripRouteWagonChangeType), факт или план, время (ISO), остановка и исправляемый или отмечаемый план (null — новая
 * запись).
 */
export interface WagonProblemQuery {
  tripRoute: number
  wagons: number[]
  changeType: number
  fact: boolean
  time: string | null
  routeStation: number | null
  plan: number | null
}

/** Что будет мешать планам вагонов, если сохранить прицепку или отцепку. */
export async function fetchWagonProblems(query: WagonProblemQuery): Promise<PlanProblem[]> {
  if (query.wagons.length === 0) return []
  const { tripRoute, ...params } = query
  return (await http.get<PlanProblem[]>(`/trip-routes/${tripRoute}/wagon-problems`, { params })).data
}

/**
 * Где вагон пришлось бы отцепить перед прицепкой: вагон в составе другого маршрута рейса, который проходит станцию
 * прицепки, — отцепка от него на этой станции. Формирующую операцию из этих данных составляет окно прицепки.
 */
export interface AttachDetach {
  wagon: WagonRef
  /** маршрут рейса, от которого отцепят */
  tripRoute: TripRouteRef
  /** станция маршрута (route_station), на которой отцепят */
  routeStation: number
  /** станция отцепки */
  station: number
  /**
   * время отцепки, ISO: план — время маршрута рейса на станции по расписанию; факт — время ожидающего плана отцепки
   * (plan), без него — время прицепки
   */
  dt: string
  /** факт: ожидающий план отцепки не позже прицепки — отцепка фактом отмечает его выполнение; нет — null */
  plan: number | null
  /** на станции у маршрута рейса есть остановка; false — станция следования: предупреждение */
  haveStop: boolean
  /** вагон будет на станции позже времени прицепки: при сохранении — ошибка */
  late: boolean
  /**
   * сотрудник может отцепить вагон фактом от этого маршрута рейса: планировщик вагонов и администратор, у маршрута рейса
   * в пути — ещё ЛНП того рейса и мастер депо станции маршрута
   */
  factDetachAllowed: boolean
  /** фактическое прибытие того маршрута рейса, ISO; null — не прибыл */
  arrivedDt: string | null
  /** станция прибытия того маршрута рейса */
  arrivalStation: number
  /** план: стоянка того маршрута рейса на станции отцепки по расписанию — прибытие и отправление, ISO; факт — null */
  stopFrom: string | null
  stopTo: string | null
}

/** Отцепки от других маршрутов рейса, которые прицепка вагонов сделает сама (запрос — как у предупреждений). */
export async function fetchAttachDetaches(query: WagonProblemQuery): Promise<AttachDetach[]> {
  if (query.wagons.length === 0 || query.routeStation === null) return []
  const { tripRoute, ...params } = query
  return (await http.get<AttachDetach[]>(`/trip-routes/${tripRoute}/attach-detaches`, { params })).data
}

/** Действие над записью журнала, перед которым нужны предупреждения: отмена плана, возврат плана, удаление факта. */
export type JournalAction = 'cancel' | 'restore' | 'undo'

/** Что будет мешать планам вагона после действия над записью журнала. */
export async function fetchJournalProblems(c: CompositionJournalId, action: JournalAction): Promise<PlanProblem[]> {
  return (await http.get<PlanProblem[]>(`${journalUrl(c)}/wagon-problems`, { params: { action } })).data
}

/** Проблемы планов до времени to (ISO): маршруты рейса и планы передачи, у вагонов которых есть неготовность. */
export async function fetchPlanProblems(to: string): Promise<PlanProblem[]> {
  return (await http.get<PlanProblem[]>('/plan-problems', { params: { to } })).data
}

/** Поезд вагона: вагоны, сцепленные с ним по факту. */
export interface WagonTrain {
  /** поезд вагона сейчас по факту; null — вагон не в поезде */
  train: TrainRef | null
  /** вагоны поезда по факту по порядку последнего маршрута рейса */
  wagons: WagonRef[]
  /** почему нельзя отцепить вагон от поезда и расформировать поезд; null — можно */
  disabledReason: string | null
}

/** Отцепка вагона от поезда или расформирование поезда вне рейса: факт или план со временем (null — сейчас). */
export interface TrainBody {
  fact: boolean
  time: string | null
  comment: string
}

/** Поезд вагона. */
export async function fetchWagonTrain(wagon: number): Promise<WagonTrain> {
  return (await http.get<WagonTrain>(`/wagons/${wagon}/train`)).data
}

/** Отцепить вагон от поезда на станции, вне рейса. */
export async function detachFromTrain(wagon: number, body: TrainBody): Promise<WagonTrain> {
  return (await http.post<WagonTrain>(`/wagons/${wagon}/train-detach`, body)).data
}

/** Расформировать поезд: все вагоны становятся одиночными. */
export async function dissolveTrain(train: number, body: TrainBody): Promise<void> {
  await http.post(`/trains/${train}/dissolve`, body)
}
