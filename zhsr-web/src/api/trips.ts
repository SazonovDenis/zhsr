import type { TableSort } from '@/shared/components/table/types'
import { TripResponsibleLayer } from '@/shared/constants/TripResponsibleLayer'
import { dayStart, isoDateTime } from '@/shared/format'
import type { Msg } from './http'
import { http } from './http'
import type { UserRef, WagonRef } from './requests'
import type { CompositionChange, CompositionWagon, PlanProblem, WagonBusy, WagonProblem } from './composition'
import type { TripRef, TripRouteRef } from './wagons'
import type { ResponsibleCandidate } from '@/shared/wagons/responsible'

/**
 * API рейсов: список, создание, правка и отмена (рейс — маршруты рейса по порядку), бригада рейса, отправление и
 * прибытие маршрута рейса, прицепка и отцепка в пути. Состав маршрутов рейса меняет api/composition.ts.
 */

/** Строка нормы вагонов маршрута, которая не выполнена. */
export interface WagonNormShort {
  /** тип вагона — id справочника WagonType */
  wagonType: number
  /** класс вагона — константы WagonClass */
  wagonClass: number
  /** сколько вагонов требует норма */
  quantity: number
  /** сколько таких вагонов едет в составе */
  actual: number
}

/**
 * Данные готовности маршрута рейса к отправлению (в пути — по текущему состоянию); тексты пунктов и что блокирует
 * отправление (неготовность первого и следующего маршрута рейса) строит фронт.
 */
export interface TripReadiness {
  /** маршрут рейса — trip_route.id */
  id: number
  /** номера вагонов с ожидающими планами, которые надо отметить или отменить до отправления */
  pending: string[]
  /** номера вагонов прицепок и отцепок, выполненных фактом до отправления */
  done: string[]
  /** сколько вагонов едет в поезде на отправлении */
  riding: number
  /** номера едущих вагонов не на станции отправления */
  away: string[]
  /** неготовность вагонов рейса: едущих на отправлении (в пути — сейчас) и прицепляемых планом на остановках */
  problems: WagonProblem[]
  /** назначен ЛНП */
  lnp: boolean
  /** назначен ПЭМ */
  pem: boolean
  /** в бригаде есть хотя бы один проводник */
  conductors: boolean
  /** номера вагонов, у которых не выполнена норма проводников */
  normNotOk: string[]
  /** проверки бригады по пометке шаблона (CheckTemplateCode): ФИО членов бригады без чек-листа по этому рейсу; пометки
   * нет — бригады нет */
  crewNotChecked: Record<string, string[]>
  /** проверки бригады: время начала последнего чек-листа по пометке шаблона, ISO; чек-листов нет — пометки нет */
  crewCheckedDt: Record<string, string>
  /** пометки шаблонов, которые проверяют рейс целиком (check_object — рейс): в crewNotChecked по ним ФИО не показывают */
  crewTripChecks: string[]
  /** номера едущих вагонов, у которых опись экипировки не проводилась */
  equipNoList: string[]
  /** сколько позиций описей экипировки в недостаче */
  equipShortage: number
  /** незакрытых заявок на едущие вагоны */
  requestOpen: number
  /** из них критических */
  requestCritical: number
  /** у маршрута есть норма вагонов: без нормы пункта нормы нет */
  wagonNorm: boolean
  /** норма вагонов маршрута, которая не выполнена */
  wagonNormShort: WagonNormShort[]
  /** роли (RoleType), отметившие маршрут рейса готовым: без отметки ЛНП маршрут рейса не отправляется */
  readyRoles: number[]
}

/** Маршрут рейса в строке рейса: маршрут, время и остановки. */
export interface TripRouteItem {
  /** маршрут рейса — trip_route.id */
  id: number
  /** рейс — trip.id */
  trip: number
  /** порядок в рейсе, с 1 */
  seq: number
  /** маршрут — id маршрута (api/routes.ts) */
  route: number
  routeNumber: string
  /** название маршрута: «Алматы — Астана» */
  name: string
  /** вид перевозки — id справочника TransportType */
  transportType: number
  /** состояние маршрута рейса — id справочника TripState (константы TripStatus) */
  tripStatusType: number
  /** время в пути, мин */
  duration: number
  /** плановое отправление, ISO */
  plannedDt: string
  /** фактическое отправление, ISO; null — не отправлен */
  departedDt: string | null
  /** фактическое прибытие, ISO; null — не прибыл */
  arrivedDt: string | null
  /** когда отмечено отправление, ISO; null — не отмечено */
  departureMarkedDt: string | null
  /** когда отмечено прибытие, ISO; null — не отмечено */
  arrivalMarkedDt: string | null
  /** длина маршрута, км */
  km: number
  /** остановки маршрута по порядку — id справочника Station */
  stops: number[]
  /** готовность к отправлению — у маршрута рейса в статусе «План»; иначе null */
  readiness: TripReadiness | null
}

/** Рейс как вариант выбора (комбо «Рейс»): рейс и его маршруты рейса. */
export interface TripOption {
  id: number
  /** состояние рейса — константы TripStatus; вычисляется по маршрутам рейса */
  tripStatusType: number
  /** плановое отправление рейса, ISO */
  plannedDt: string
  /** номера неотменённых маршрутов рейса через стрелку: «655 → 656» */
  routeNumbers: string
  /** плановое прибытие рейса, ISO */
  arrival: string
  /** время в пути рейса, мин */
  duration: number
  /** маршруты рейса по порядку, в том числе отменённые */
  tripRoutes: TripRouteItem[]
}

/** Строка таблицы рейсов: вариант выбора рейса и поля таблицы. */
export interface TripRow extends TripOption {
  /** фактическое отправление первого маршрута рейса, ISO; null — рейс не отправлен */
  departedDt: string | null
  /** фактическое прибытие выполненного рейса, ISO; иначе null */
  arrivedDt: string | null
  /** готовность следующего маршрута рейса — у рейса в статусе «План» и «Выполняется»; иначе null */
  readiness: TripReadiness | null
  /** пользователь записан начальником поезда в бригаде рейса */
  myLnp: boolean
  /** записан начальником поезда в рейсе: действующим или сменённым */
  wasLnp: boolean
}

export interface TripFilter {
  /** один рейс — trip.id */
  id?: number | null
  /** маршрут — id маршрута (api/routes.ts): рейсы, у которых есть такой маршрут рейса */
  route: number | null
  /** станция — id справочника Station */
  station: number | null
  /** период по дате планового отправления: ISO-даты «2026-10-30» включительно; null — без ограничения */
  from: string | null
  to: string | null
  /** состояния рейса — id справочника TripState */
  states: number[]
  /** депо: маршрут рейса идёт через станцию депо; null — без ограничения (сервер может ограничить по роли) */
  depot?: number | null
  /** часть номера вагона: вагон в составе маршрутов рейса; остальные фильтры не отменяет */
  wagon?: string
}

/** Маршрут рейса в правке рейса: маршрут и плановое отправление. */
export interface TripRouteDraft {
  /** маршрут рейса — trip_route.id; null — новый */
  id: number | null
  /** маршрут — id маршрута (api/routes.ts); null — ещё не выбран */
  route: number | null
  /** плановое отправление, ISO; null — ещё не задано */
  plannedDt: string | null
}

/** Новый или исправляемый рейс: маршруты рейса по порядку. */
export interface TripDraft {
  routes: TripRouteDraft[]
}

/**
 * Список рейсов по фильтру. sort — поле и направление сортировки; null — порядок сервера по умолчанию. Даты периода
 * уходят на сервер началом дня в поясе браузера: from — с начала первого дня, to — до начала дня после последнего.
 */
export async function fetchTrips(filter: TripFilter, sort: TableSort | null): Promise<TripRow[]> {
  const params = {
    ...filter,
    from: filter.from ? dayStart(filter.from) : null,
    to: filter.to ? dayStart(filter.to, 1) : null,
    sort: sort?.field,
    desc: sort?.desc,
  }
  return (await http.get<TripRow[]>('/trips', { params })).data
}

/**
 * Рейсы как варианты выбора: фильтр — как у списка рейсов; у каждого рейса — вид, длина и остановки его маршрута.
 */
export async function fetchTripOptions(filter: TripFilter): Promise<TripOption[]> {
  const params = {
    ...filter,
    from: filter.from ? dayStart(filter.from) : null,
    to: filter.to ? dayStart(filter.to, 1) : null,
  }
  return (await http.get<TripOption[]>('/trips/options', { params })).data
}

// значение DatePicker — время браузера без пояса, сервер принимает только с поясом
const draftBody = (draft: TripDraft) => ({
  routes: draft.routes.map((r) => ({
    id: r.id,
    route: r.route,
    plannedDt: r.plannedDt ? isoDateTime(new Date(r.plannedDt)) : null,
  })),
})

/** Создать рейс в статусе «План». */
export async function createTrip(draft: TripDraft): Promise<TripRow> {
  return (await http.post<TripRow>('/trips', draftBody(draft))).data
}

/** Исправить маршруты рейса: маршрут и плановое отправление неотправленных, порядок, добавить и убрать. */
export async function updateTrip(tripId: number, draft: TripDraft): Promise<TripRow> {
  return (await http.put<TripRow>(`/trips/${tripId}`, draftBody(draft))).data
}

/** Записи журнала состава, которые изменит правка рейса: сдвинутые и отменённые планы. */
export async function previewTripUpdate(tripId: number, draft: TripDraft): Promise<CompositionChange[]> {
  return (await http.post<CompositionChange[]>(`/trips/${tripId}/update-preview`, draftBody(draft))).data
}

/** План ответственных за вагон, который отменит отмена маршрута рейса. */
export interface CancelledResponsible {
  id: number
  wagon: WagonRef
  /** стадия маршрута рейса — константы WagonResponsibleTripPoint */
  tripPoint: number
  /** ответственные по ФИО; пусто — ответственных нет */
  usrs: UserRef[]
}

/** Что отменит отмена маршрута рейса: ожидающие планы операций с составом и ответственных. */
export interface TripRouteCancelPlans {
  tripRoute: TripRouteRef
  /** по времени */
  changes: CompositionChange[]
  /** по номеру вагона */
  responsibles: CancelledResponsible[]
}

/** Что отменит отмена рейса: по маршрутам рейса в статусе «План», по порядку. */
export async function previewTripCancel(tripId: number): Promise<TripRouteCancelPlans[]> {
  return (await http.get<TripRouteCancelPlans[]>(`/trips/${tripId}/cancel-preview`)).data
}

/** Что отменит отмена маршрута рейса. */
export async function previewTripRouteCancel(tripRoute: number): Promise<TripRouteCancelPlans> {
  return (await http.get<TripRouteCancelPlans>(`/trip-routes/${tripRoute}/cancel-preview`)).data
}

/** Отменить рейс в статусе «План»: все его маршруты рейса. */
export async function cancelTrip(tripId: number): Promise<TripRow> {
  return (await http.post<TripRow>(`/trips/${tripId}/cancel`)).data
}

/** Отменить маршрут рейса в статусе «План»: его планы состава отменяются. */
export async function cancelTripRoute(tripRoute: number): Promise<TripRow> {
  return (await http.post<TripRow>(`/trip-routes/${tripRoute}/cancel`)).data
}

/** План операции с составом при возврате отменённого. */
export interface RestoredChange {
  change: CompositionChange
  /** почему план не вернётся; null — вернётся */
  blocker: Msg | null
  /** предупреждения о плане, который вернётся */
  warnings: Msg[]
}

/** План ответственных за вагон при возврате отменённого. */
export interface RestoredResponsible {
  /** план; ответственные — те, кого можно назначить и сейчас */
  plan: CancelledResponsible
  /** ответственные, которых назначить уже нельзя */
  dropped: UserRef[]
  /** почему план не вернётся; null — вернётся */
  blocker: Msg | null
}

/** Планы маршрута рейса, отменённые вместе с ним. */
export interface RestoredTripRoute {
  tripRoute: TripRouteRef
  /** по времени */
  changes: RestoredChange[]
  /** по номеру вагона */
  responsibles: RestoredResponsible[]
}

/** Что вернёт возврат отменённого рейса или маршрута рейса. */
export interface TripRestorePreview {
  tripRoutes: RestoredTripRoute[]
  /** проблемы планов вагонов после возврата */
  problems: PlanProblem[]
}

/** Планы, которые окно показало возвращаемыми: вернуть такой план нельзя — сервер отклоняет возврат. */
export interface RestoreBody {
  changes: number[]
  responsibles: number[]
}

/** Что вернёт возврат отменённого рейса. */
export async function previewTripRestore(tripId: number): Promise<TripRestorePreview> {
  return (await http.get<TripRestorePreview>(`/trips/${tripId}/restore-preview`)).data
}

/** Что вернёт возврат отменённого маршрута рейса. */
export async function previewTripRouteRestore(tripRoute: number): Promise<TripRestorePreview> {
  return (await http.get<TripRestorePreview>(`/trip-routes/${tripRoute}/restore-preview`)).data
}

/** Вернуть отменённый рейс: маршруты рейса, отменённые последней отменой, и их планы. */
export async function restoreTrip(tripId: number, body: RestoreBody): Promise<TripRow> {
  return (await http.post<TripRow>(`/trips/${tripId}/restore`, body)).data
}

/** Вернуть отменённый маршрут рейса и планы, отменённые вместе с ним. */
export async function restoreTripRoute(tripRoute: number, body: RestoreBody): Promise<TripRow> {
  return (await http.post<TripRow>(`/trip-routes/${tripRoute}/restore`, body)).data
}

/** Сотрудник бригады рейса. */
export interface CrewMember {
  usr: UserRef
  /** должность — id справочника CrewDuty (константы CrewDuty) */
  crewDutyType: number
  /** категория «старший проводник» — нужна для хвостовых вагонов */
  senior: boolean
  /**
   * вагоны, за которые сотрудник отвечает на маршрут рейса (журнал ответственных: до отправления — план на маршрут
   * рейса, в пути — факт), по номеру; пусто — сотрудник не распределён
   */
  wagons: string[]
  /** проверки сотрудника по рейсу: пометка шаблона (CheckTemplateCode.MEDICAL, BRIEFING) — id последнего чек-листа */
  checkLists: Record<string, number>
}

/** Вагон состава маршрута рейса: до отправления — по ожидаемому составу, после — по факту. */
export interface CrewWagon extends CompositionWagon {
  /** позиция в составе: на отправлении (у прицепляемого в пути — при прицепке) */
  seq: number
  /** номер вагона в составе тогда же */
  num: number
  /**
   * вагон едет в составе маршрута рейса: «план» — на отправлении, «выполняется» — сейчас, «выполнен» — на прибытии;
   * иначе отцеплен или прицепляется в пути
   */
  riding: boolean
  /** прицепки и отцепки вагона на этом маршруте рейса: факты и ожидающие планы, по времени */
  changes: CompositionChange[]
}

/** Вагон для прицепки или отцепки в рейсе. */
export interface CouplingWagon {
  /** id вагона */
  wagon: number
  number: string
  /** отцепка: позиция вагона в составе; прицепка — null */
  seq: number | null
  /** отцепка: номер вагона в составе; прицепка — null */
  num: number | null
  /** тип вагона — id справочника WagonType */
  wagonType: number
  /** вид расположения — id справочника LocationKind */
  locationType: number | null
  place: number | null
  /** станция расположения вагона (id справочника Station); у отцепки — null */
  station: number | null
  /** состояние вагона — id справочника WagonState */
  wagonStatusType: number
  /** занятость вагона в другом маршруте рейса; null — вагон свободен */
  busy: WagonBusy | null
  /** можно отцепить или прицепить; иначе показан, но отметить нельзя */
  available: boolean
}

/** Маршрут рейса в составе маршрута рейса и рейса целиком. */
export interface TripRouteInfo {
  /** маршрут рейса — trip_route.id */
  id: number
  /** рейс — trip.id */
  trip: number
  /** порядок в рейсе, с 1 */
  seq: number
  /** маршрут — id маршрута */
  route: number
  routeNumber: string
  /** маршрут: «Алматы — Астана» */
  name: string
  /** состояние маршрута рейса — id справочника TripState */
  tripStatusType: number
  /** вид перевозки — id справочника TransportType */
  transportType: number
  /** время в пути, мин */
  duration: number
  /** плановое отправление, ISO */
  plannedDt: string
  /** фактическое отправление, ISO; null — не отправлен */
  departedDt: string | null
  /** фактическое прибытие, ISO; null — не прибыл */
  arrivedDt: string | null
  /** когда отмечено отправление, ISO; null — не отмечено */
  departureMarkedDt: string | null
  /** когда отмечено прибытие, ISO; null — не отмечено */
  arrivalMarkedDt: string | null
  /** отправление: фактическое, если было, иначе плановое; ISO */
  departure: string
  /** плановое прибытие, ISO */
  arrival: string
  /** станция отправления — id справочника Station; null — у маршрута нет остановок */
  departureStation: number | null
  /** станция прибытия — id справочника Station; null — у маршрута нет остановок */
  arrivalStation: number | null
  /** остановки маршрута по порядку — id справочника Station */
  stops: number[]
  /** остановки маршрута — route_station.id, по порядку stops */
  routeStations: number[]
  /** время стоянки на остановках по расписанию маршрута рейса, ISO, по порядку stops */
  stopTimes: string[]
  /** кто отменил маршрут рейса; null — не отменён или в истории действий нет */
  cancelledByUsr: UserRef | null
  /** когда отменили, ISO */
  cancelledDt: string | null
}

/** Маршрут рейса: вагоны его состава по порядку, бригада рейса и прицепки и отцепки маршрута рейса. */
export interface TripCrew {
  tripRoute: TripRouteInfo
  /** вошедший сотрудник записан начальником поезда рейса: действующим или сменённым в рейсе */
  wasChief: boolean
  /** время начала последнего чек-листа проверки бригады по пометке шаблона, ISO */
  crewCheckedDt: Record<string, string>
  /** проверки бригады по пометке шаблона: ФИО членов бригады без чек-листа по этому рейсу; пометки нет — бригады нет */
  crewNotChecked: Record<string, string[]>
  /** пометки шаблонов, которые проверяют рейс целиком (check_object — рейс); у них проверка одна на рейс */
  crewTripChecks: string[]
  /** проверки рейса целиком: пометка шаблона — id последнего чек-листа без сотрудника; чек-листа нет — пометки нет */
  tripCheckLists: Record<string, number>
  /** неготовность вагонов маршрута рейса; у выполненного и отменённого пусто */
  problems: WagonProblem[]
  /** вагоны состава на время маршрута рейса: до отправления — ожидаемый состав, после — факт; по позиции */
  wagons: CrewWagon[]
  /** бригада рейса — одна на все маршруты рейса; вагоны сотрудника — этого маршрута рейса */
  crew: CrewMember[]
  /** должности, которые рейсу не требуются (CrewDuty.LNP, CrewDuty.PEM): строка бригады без сотрудника */
  notRequired: number[]
  /** текущие отметки готовности маршрута рейса ролями, по времени */
  ready: TripReady[]
  /** прицепки и отцепки маршрута рейса: факты и ожидающие планы, по времени */
  changes: CompositionChange[]
  /** ожидающие планы, которые надо отметить или отменить до отправления */
  pending: CompositionChange[]
  /** отменённые планы маршрута рейса, по времени: их можно вернуть */
  cancelled: CompositionChange[]
  /** отработанные (подтверждённые) планы маршрута рейса, по времени */
  done: CompositionChange[]
  /** время последнего факта прицепки или отцепки маршрута рейса, ISO: удалить можно только факт этого времени */
  lastFactDt: string | null
}

/** Рейс целиком: маршруты рейса по порядку, у каждого — состав, бригада рейса и операции с составом. */
export interface TripCard {
  trip: {
    id: number
    /** состояние рейса — константы TripStatus, вычисляется по маршрутам рейса */
    tripStatusType: number
    /** плановое отправление рейса, ISO */
    plannedDt: string
    /** номера маршрутов рейса через стрелку: «655 → 656» */
    routeNumbers: string
    /** плановое прибытие рейса, ISO */
    arrival: string
    /** станция отправления первого маршрута рейса; null — у маршрута нет остановок */
    departureStation: number | null
    /** маршрут рейса, который отправляется следующим; null — такого нет */
    nextTripRoute: number | null
  }
  /** маршруты рейса по порядку */
  tripRoutes: TripCrew[]
  /** неготовность рейса целиком: по всем маршрутам рейса */
  problems: WagonProblem[]
}

/** Проводник для набора в бригаду рейса (диалог «Проводники…»). */
export interface ConductorCandidate extends UserRef {
  senior: boolean
  /** уже в бригаде этого рейса */
  assigned: boolean
  /** занят в другом рейсе, пересекающемся по времени с этим: назначить его нельзя */
  busy: boolean
  /** другой рейс проводника: пересекающийся с этим (busy), иначе тот, после которого он освободится; null — рейсов нет */
  busyTrip: TripRef | null
  /** когда этот рейс прибудет */
  busyUntil: string | null
}

/** Сотрудник для должности начальника поезда или ПЭМ; занятый тоже в списке, назначить его не даст сервер. */
export interface StaffCandidate extends UserRef {
  /** рейс, на котором сотрудник занят во время этого рейса; null — свободен */
  busyTrip: TripRef | null
  /** до какого времени занят: фактическое прибытие того рейса, а если его нет — плановое; ISO */
  busyUntil: string | null
}

/** Рейс целиком: маршруты рейса с составом и бригада. */
export async function fetchTripCard(tripId: number): Promise<TripCard> {
  return (await http.get<TripCard>(`/trips/${tripId}/crew`)).data
}

/** Маршрут рейса: состав, бригада рейса и операции с составом. */
export async function fetchTripRouteCrew(tripRoute: number): Promise<TripCrew> {
  return (await http.get<TripCrew>(`/trip-routes/${tripRoute}/crew`)).data
}

/** Проводники станции отправления и уже назначенные в рейс — для набора проводников рейса. */
export async function fetchConductorCandidates(tripId: number): Promise<ConductorCandidate[]> {
  return (await http.get<ConductorCandidate[]>(`/trips/${tripId}/conductor-candidates`)).data
}

/**
 * Поездная бригада рейса одной операцией: начальник поезда и ПЭМ (null — не назначен; lnpNotRequired и pemNotRequired —
 * должность рейсу не требуется, вместе с сотрудником не задаются) и проводники. Проводник, которого нет в списке,
 * убирается из бригады и с вагона; новые проводники становятся нераспределёнными.
 */
export async function setTripCrew(
  tripId: number,
  crew: {
    lnp: number | null
    pem: number | null
    lnpNotRequired: boolean
    pemNotRequired: boolean
    conductors: number[]
  },
): Promise<TripCard> {
  return (await http.put<TripCard>(`/trips/${tripId}/crew`, crew)).data
}

/** Сотрудники для должности начальника поезда или ПЭМ. duty — CrewDuty.LNP или CrewDuty.PEM. */
export async function fetchStaffCandidates(tripId: number, duty: number): Promise<StaffCandidate[]> {
  return (await http.get<StaffCandidate[]>(`/trips/${tripId}/staff-candidates`, { params: { duty } })).data
}

/** Сотрудник для должности начальника поезда или ПЭМ в диалоге смены. */
export interface CrewDutyCandidate extends StaffCandidate {
  /** роли сотрудника — id справочника Role */
  roles: number[]
  /** должности сотрудника в бригаде этого рейса сейчас — id справочника CrewDuty; пусто — не в бригаде; их может быть
   * несколько: проводник остаётся проводником, когда его назначают начальником поезда */
  crewDutyTypes: number[]
  /** станции рейса (остановки маршрута), в узле которых сотрудник находится сейчас (фактическое расположение); пусто — ни в одном */
  depotStations: number[]
}

/** Должность начальника поезда или ПЭМ рейса. */
export interface TripCrewDuty {
  /** должность — id справочника CrewDuty */
  crewDutyType: number
  /** кто на должности сейчас; null — не назначен */
  usr: UserRef | null
  /** должность рейсу не требуется; usr при этом null */
  notRequired: boolean
  /** с какого времени на должности, ISO; null — с отправления или рейс не отправился */
  dbeg: string | null
}

/** Начальник поезда и ПЭМ рейса и кем их можно заменить. */
export interface TripCrewDuties {
  trip: number
  /** статус рейса — константы TripStatus */
  tripStatusType: number
  /** показан план: смена действует с планового отправления, без времени */
  plan: boolean
  plannedDt: string
  departedDt: string | null
  arrivedDt: string | null
  /** время последней смены после отправления, ISO; её можно отменить; null — смен не было */
  lastChangeDt: string | null
  /** почему пользователь не может менять; null — может */
  readonlyReason: string | null
  /** станции рейса — остановки маршрута по порядку: из них выбирают, чьих сотрудников показать */
  stations: number[]
  /** время стоянки на станциях рейса по расписанию, ISO, по порядку stations */
  stopTimes: string[]
  /** начальник поезда и ПЭМ, в этом порядке */
  duties: TripCrewDuty[]
  /** кого можно назначить, по ФИО */
  candidates: CrewDutyCandidate[]
}

/** Начальник поезда и ПЭМ рейса и кем их можно заменить. */
export async function fetchTripCrewDuties(tripId: number): Promise<TripCrewDuties> {
  return (await http.get<TripCrewDuties>(`/trips/${tripId}/crew-duties`)).data
}

/**
 * Заменить или снять (null) начальника поезда и ПЭМ. До отправления — план без времени, после — факт временем time
 * (ISO с часовым поясом; null — сейчас).
 */
export async function saveTripCrewDuties(
  tripId: number,
  time: string | null,
  lnp: number | null,
  pem: number | null,
): Promise<TripCrewDuties> {
  return (await http.put<TripCrewDuties>(`/trips/${tripId}/crew-duties`, { time, lnp, pem })).data
}

/**
 * Отменить последнюю смену начальника поезда или ПЭМ после отправления (всё, что записано одним временем): прежние
 * снова на должностях. Исправить ошибочную смену — отменить и записать верную.
 */
export async function cancelTripCrewDutiesChange(tripId: number): Promise<TripCrewDuties> {
  return (await http.delete<TripCrewDuties>(`/trips/${tripId}/crew-duties`)).data
}

/** Ответственные одного вагона: usrs — id сотрудников, пусто — ответственный не назначен. */
export interface WagonUsrs {
  /** вагон — wagon.id */
  wagon: number
  usrs: number[]
}

/** Ответственные за вагоны маршрута рейса: вагоны состава с ответственными слоя layer и кого можно назначить. */
export interface TripResponsibles {
  tripRoute: number
  trip: number
  /** статус маршрута рейса — константы TripStatus */
  tripStatusType: number
  /** что показано — константы TripResponsibleLayer */
  layer: number
  /** показан план: изменения записываются планом, без времени изменения */
  plan: boolean
  /** станция, сотрудники депо которой могут быть ответственными; null — только бригада рейса */
  station: number | null
  /** почему пользователь не может менять ответственных; null — может */
  readonlyReason: string | null
  /** вагоны состава маршрута рейса, по позиции */
  wagons: {
    /** вагон: номер и тип — id справочника WagonType */
    wagon: { id: number; number: string; wagonType: number }
    seq: number
    /** номер вагона в составе */
    num: number
    /** начало показанных ответственных — записи факта или плана, ISO; null — ответственных нет */
    dbeg: string | null
    /** показанные ответственные, по ФИО: факт или план слоя layer */
    usrs: UserRef[]
  }[]
  /** кого можно назначить: бригада рейса, затем сотрудники депо станции; по ФИО */
  candidates: ResponsibleCandidate[]
}

/** Ответственные за вагоны маршрута рейса. layer — константы TripResponsibleLayer. */
export async function fetchTripResponsibles(
  tripRoute: number,
  layer: number = TripResponsibleLayer.TRIP,
): Promise<TripResponsibles> {
  return (await http.get<TripResponsibles>(`/trip-routes/${tripRoute}/responsibles`, { params: { layer } })).data
}

/**
 * Сменить ответственных за вагоны маршрута рейса: только изменённые вагоны. layer — TripResponsibleLayer.TRIP, AFTER
 * или FACT. План записывается без времени, факт — одним временем time (ISO с часовым поясом; null — сейчас).
 */
export async function saveTripResponsibles(
  tripRoute: number,
  time: string | null,
  wagons: WagonUsrs[],
  layer: number = TripResponsibleLayer.TRIP,
): Promise<TripResponsibles> {
  return (await http.post<TripResponsibles>(`/trip-routes/${tripRoute}/responsibles`, { layer, time, wagons })).data
}

/**
 * Отметить отправление маршрута рейса. time — ISO с часовым поясом. Отправление отрабатывает план ответственных;
 * responsibles — правки плана в окне отправления; null — только план.
 */
export async function markDeparture(
  tripRoute: number,
  time: string,
  responsibles: WagonUsrs[] | null = null,
): Promise<TripCrew> {
  return (await http.post<TripCrew>(`/trip-routes/${tripRoute}/depart`, { time, responsibles })).data
}

/**
 * Отметить прибытие маршрута рейса. time — ISO с часовым поясом. Прибытие отрабатывает план ответственных после
 * маршрута рейса; responsibles — правки в окне прибытия; null — только план.
 */
export async function markArrival(
  tripRoute: number,
  time: string,
  responsibles: WagonUsrs[] | null = null,
): Promise<TripCrew> {
  return (await http.post<TripCrew>(`/trip-routes/${tripRoute}/arrive`, { time, responsibles })).data
}

/** Исправить время отправления (10 минут после отметки). time — ISO с часовым поясом. */
export async function retimeDeparture(tripRoute: number, time: string): Promise<TripCrew> {
  return (await http.put<TripCrew>(`/trip-routes/${tripRoute}/depart`, { time })).data
}

/** Текущая отметка готовности маршрута рейса ролью. */
export interface TripReady {
  /** роль (RoleType) — одна из TRIP_READY_ROLES */
  roleType: number
  /** кто поставил отметку */
  usr: UserRef
  /** true — готов, false — отметка отменена */
  ready: boolean
  /** когда поставлена отметка, ISO */
  dbeg: string
}

/** Отметить готовность маршрута рейса ролью (ready = true) или отменить отметку (ready = false). */
export async function markTripReady(tripRoute: number, role: number, ready: boolean): Promise<TripCrew> {
  return (await http.post<TripCrew>(`/trip-routes/${tripRoute}/ready`, { role, ready })).data
}

/** Отменить отправление (10 минут после отметки): маршрут рейса снова «план». */
export async function cancelDeparture(tripRoute: number): Promise<TripCrew> {
  return (await http.delete<TripCrew>(`/trip-routes/${tripRoute}/depart`)).data
}

/** Исправить время прибытия (10 минут после отметки). time — ISO с часовым поясом. */
export async function retimeArrival(tripRoute: number, time: string): Promise<TripCrew> {
  return (await http.put<TripCrew>(`/trip-routes/${tripRoute}/arrive`, { time })).data
}

/** Отменить прибытие (10 минут после отметки): маршрут рейса снова «выполняется». */
export async function cancelArrival(tripRoute: number): Promise<TripCrew> {
  return (await http.delete<TripCrew>(`/trip-routes/${tripRoute}/arrive`)).data
}

/**
 * Вагоны для прицепки или отцепки в пути: для отцепки — едущие в составе маршрута рейса, для прицепки — станции, её
 * депо и парка отстоя. type — константы TripRouteWagonChangeType.
 */
export async function fetchCouplingWagons(
  tripRoute: number,
  type: number,
  station: number | null,
): Promise<CouplingWagon[]> {
  const params = { type, station }
  return (await http.get<CouplingWagon[]>(`/trip-routes/${tripRoute}/coupling-wagons`, { params })).data
}

/** Прицепить или отцепить вагоны в пути сразу, без плана. */
export async function coupleWagons(
  tripRoute: number,
  body: {
    /** константы TripRouteWagonChangeType */
    changeType: number
    /** промежуточная остановка маршрута — route_station.id */
    routeStation: number
    /** основания, примечания: приказ, причина */
    comment: string
    /** вагоны — id */
    wagons: number[]
    /** фактическое время, ISO */
    time: string
    /** прицепка: позиция первого вагона в составе, с 1; null — в конец */
    seq: number | null
    /** прицепка: номера вагонов в составе, по одному на вагон */
    nums?: number[]
    /** ответственные за вагоны; пусто — не назначены */
    responsibleUsrs: number[]
  },
): Promise<TripCrew> {
  return (await http.post<TripCrew>(`/trip-routes/${tripRoute}/coupling`, body)).data
}

/** Удалить рейс: на него ссылаются другие записи — ошибка 409 с причиной. */
export async function deleteTrip(id: number): Promise<void> {
  await http.delete(`/trips/${id}`)
}
