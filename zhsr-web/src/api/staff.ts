import type { TableSort } from '@/shared/components/table/types'
import type { WagonRef } from './requests'
import type { TripRef } from './wagons'
import { http } from './http'

/**
 * API сотрудников: список (GET /staff), перемещение в другое депо (POST /staff/{id}/depot), смена категории
 * проводника (POST /staff/{id}/category). Доступно планировщикам и администратору.
 */

/** Фильтр списка сотрудников. */
export interface StaffFilter {
  /** часть ФИО, логина или телефона */
  search: string
  /** организация сотрудника — id справочника Organization */
  organization: number | null
  /** филиал сотрудника (явный или филиал его участка) — id справочника Branch */
  branch: number | null
  /** участок принадлежности (явный или участок станции депо) — id справочника Section */
  section: number | null
  /** рейс: сотрудник в бригаде этого рейса */
  trip: number | null
  /** поезд: сотрудник в бригаде рейса этого поезда в статусе «план» или «выполняется» */
  train: number | null
  /** «недавно добавленные» — только администратору: включённые сотрудники, заведённые в период createdFrom — createdTo */
  recent: boolean
  /** заведены с этой даты включительно, YYYY-MM-DD; null — без ограничения */
  createdFrom: string | null
  /** заведены по эту дату включительно, YYYY-MM-DD; null — без ограничения */
  createdTo: string | null
}

/** Сотрудник в списке: роли, текущие депо и категория, где сейчас (факт) и куда назначен (план). */
export interface StaffRow {
  id: number
  fullName: string
  /** логин; виден только администратору, остальным — null */
  login: string | null
  disabled: boolean
  /** когда заведён, ISO с поясом */
  createdDt: string
  /** организация сотрудника — id справочника Organization */
  organization: number
  /** филиал: явный или филиал участка сотрудника — id справочника Branch; null — нет */
  branch: number | null
  /** роли — id справочника Role */
  roles: number[]
  /** депо текущей принадлежности — id справочника Depot; null — принадлежность не депо или её нет */
  depot: number | null
  /** парк отстоя текущей принадлежности — id справочника Yard; null — принадлежность не парк или её нет */
  yard: number | null
  /** станция текущей принадлежности — id справочника Station; null — принадлежность не станция или её нет */
  station: number | null
  /** участок принадлежности (явный или участок станции, депо, парка отстоя) — id справочника Section; null — нет */
  section: number | null
  /** категория проводника — id справочника Category (kind = CategoryKind.CONDUCTOR); null — нет */
  conductorCategory: number | null
  /** категория ЛНП — id справочника Category (kind = CategoryKind.LNP); null — нет */
  lnpCategory: number | null
  /** выполняющийся рейс, в бригаде которого сотрудник; null — не в рейсе */
  factTrip: TripRef | null
  /** должность в рейсе factTrip — id справочника CrewDuty; null — не в рейсе */
  factDuty: number | null
  /** вагоны, за которые сотрудник отвечает сейчас */
  factWagons: WagonRef[]
  /** ближайший плановый рейс, в бригаде которого сотрудник; null — не назначен */
  planTrip: TripRef | null
  /** должность в рейсе planTrip — id справочника CrewDuty; null — не назначен */
  planDuty: number | null
  /** вагоны рейса planTrip по плану ответственных */
  planWagons: WagonRef[]
}

export async function fetchStaff(filter: StaffFilter, sort: TableSort | null): Promise<StaffRow[]> {
  return (await http.get<StaffRow[]>('/staff', { params: { ...filter, sort: sort?.field, desc: sort?.desc } })).data
}

/** Переместить сотрудника в депо depot со времени time (ISO с поясом; null — сейчас). Ответ — сотрудник после. */
export async function moveStaffDepot(id: number, depot: number, time: string | null): Promise<StaffRow> {
  return (await http.post<StaffRow>(`/staff/${id}/depot`, { value: depot, time })).data
}

/** Сменить категорию проводника со времени time (ISO с поясом; null — сейчас). Ответ — сотрудник после. */
export async function changeStaffCategory(id: number, category: number, time: string | null): Promise<StaffRow> {
  return (await http.post<StaffRow>(`/staff/${id}/category`, { value: category, time })).data
}

/** Пользователь, добавленный по месту ввода ФИО строкой: логина и пароля у него нет, войти в Систему он не может. */
export async function addUser(body: NewUser): Promise<StaffRow> {
  return (await http.post<StaffRow>('/staff/new', body)).data
}

/** Новый пользователь, добавленный по месту: принадлежность - ровно одно из depot, branch, section, station, yard или все null. */
export interface NewUser {
  fullName: string
  organization: number
  roles: number[]
  depot: number | null
  branch: number | null
  section: number | null
  station: number | null
  yard: number | null
}
