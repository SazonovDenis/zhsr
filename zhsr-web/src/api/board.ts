import type { MapPoint } from './stages'
import { http } from './http'

/** API онлайн-табло поездов: открыт без входа, только чтение (BoardController, /public/board). */

/** Вид табло (BoardKind на сервере). */
export const BoardKind = { DEPARTURE: 1, ARRIVAL: 2 } as const

/** Состояние поезда в строке табло (BoardState на сервере). */
export const BoardState = {
  SCHEDULED: 1,
  BOARDING: 2,
  PRESENT: 3,
  DONE: 4,
  CANCELLED: 5,
  ARRIVING: 6,
  RETURNING: 7,
} as const

/** Состояние поезда для цвета (BoardTrainStatus на сервере): чёрный, синий, оранжевый, тёмно-зелёный. */
export const BoardTrainStatus = { WAITING: 1, BOARDING: 2, LATE: 3, ON_TIME: 4 } as const

/** Станция табло. */
export interface BoardStation {
  id: number
  /** код станции: по нему станция указывается в адресе табло */
  code: string
  name: string
  /** точка на карте; null — у станции точки нет */
  point: MapPoint | null
}

/** Строка табло станции. */
export interface BoardRow {
  /** рейс */
  trip: number
  /** номер остановки станции в маршруте */
  seq: number
  trainNumber: string
  routeName: string
  /** станция назначения (табло отправления) или отправления (табло прибытия) */
  city: string
  /** остановки между этой станцией и city; пусто — без остановок */
  via: string[]
  /** время события на станции по расписанию, ISO со смещением */
  planned: string
  /** время события с учётом опоздания */
  forecast: string
  /** опоздание, минут; 0 — вовремя */
  delayMin: number
  /** BoardState */
  state: number
  /** расстояние от поезда до станции, км; null — неизвестно или поезд не в пути */
  distanceKm: number | null
  /** станция, на которой стоит поезд; null — не стоит */
  standsAt: string | null
  /** состояние поезда для цвета: BoardTrainStatus */
  trainStatus: number
}

/** Табло станции. */
export interface Board {
  station: BoardStation
  kind: number
  /** по времени события; пусто — поездов нет */
  rows: BoardRow[]
  /** поезда для карты: рейсы списка этого вида табло; не отправившиеся — на начальной станции */
  trains: BoardTrain[]
}

/** Остановка рейса в карточке поезда. */
export interface BoardStop {
  seq: number
  station: BoardStation
  /** расстояние от начальной станции маршрута, км */
  km: number
  /** по расписанию; null — у начальной станции прибытия нет */
  arrival: string | null
  /** по расписанию; null — у конечной станции отправления нет */
  departure: string | null
  /** с учётом опоздания или фактическое */
  forecastArrival: string | null
  forecastDeparture: string | null
  /** поезд уже проехал станцию */
  passed: boolean
}

/** Карточка поезда. */
export interface BoardTrip {
  id: number
  trainNumber: string
  routeName: string
  /** плановое отправление с начальной станции */
  planned: string
  /** фактическое отправление; null — ещё не отправился */
  departed: string | null
  cancelled: boolean
  /** опоздание сейчас, минут */
  delayMin: number
  /** положение поезда; null — неизвестно или поезд не в пути */
  position: MapPoint | null
  /** километр маршрута, на котором поезд; null — положение неизвестно */
  positionKm: number | null
  /** BoardTrainStatus */
  trainStatus: number
  stops: BoardStop[]
  /** линия маршрута на карте; пусто — линии нет */
  line: MapPoint[]
}

/** Поезд на карте. */
export interface BoardTrain {
  trip: number
  trainNumber: string
  routeName: string
  /** положение поезда; не отправившегося — начальная станция */
  point: MapPoint
  delayMin: number
  /** BoardTrainStatus */
  status: number
  /** весь маршрут по порядку; пусто — линии нет */
  route: MapPoint[]
  /** сколько первых точек route поезд уже проехал */
  passed: number
  /** точка маршрута чуть впереди поезда: куда он направлен; null — нет */
  ahead: MapPoint | null
}

/** Станции с остановкой пассажирских поездов. */
export async function fetchBoardStations(): Promise<BoardStation[]> {
  return (await http.get<BoardStation[]>('/public/board/stations')).data
}

/** Ближайшая к точке станция. */
export async function fetchNearestStation(x: number, y: number): Promise<BoardStation> {
  return (await http.get<BoardStation>('/public/board/nearest', { params: { x, y } })).data
}

/** Табло станции по её коду. */
export async function fetchBoard(station: string, kind: number): Promise<Board> {
  return (await http.get<Board>('/public/board', { params: { station, kind } })).data
}

/** Карточка поезда. */
export async function fetchBoardTrip(id: number): Promise<BoardTrip> {
  return (await http.get<BoardTrip>(`/public/board/trips/${id}`)).data
}

/** Поезда в пути с положением. */
export async function fetchBoardTrains(): Promise<BoardTrain[]> {
  return (await http.get<BoardTrain[]>('/public/board/trains')).data
}

/** Имя бота уведомлений о рейсе (без @); null — бот не настроен. */
export async function fetchBoardTelegramBot(): Promise<string | null> {
  return (await http.get<{ bot: string | null }>('/public/board/telegram')).data.bot
}

/** Рейс вагона по его номеру. */
export async function fetchBoardWagonTrip(number: string): Promise<number> {
  return (await http.get<{ trip: number }>('/public/board/wagon', { params: { number } })).data.trip
}
