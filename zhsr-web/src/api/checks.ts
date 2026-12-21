import type { TableSort } from '@/shared/components/table/types'
import { http } from './http'
import type { UserRef, WagonRef } from './requests'
import type { TripOption } from './trips'
import type { TripRouteRef } from './wagons'

/**
 * API чек-листов и описей (Ф-ЧЕК-01 … Ф-ЧЕК-04): сервер zhsr-app, CheckController. Опись экипировки — чек-лист с
 * шаблоном с пометкой CheckTemplateCode.EQUIPMENT. Завершённый чек-лист — multipart: часть draft (JSON) и фото пунктов
 * частями photo_<id пункта шаблона>. Поля — как колонки БД в camelCase.
 */

/** Название на трёх языках: на русском обязательно, на казахском и английском — null, если не задано. */
export interface Texts {
  textRu: string
  textKk: string | null
  textEn: string | null
}

/** Что проверяют по чек-листу — check_list_template.check_object (константы CheckObject). */
export const CheckObject = {
  WAGON: 1,
  USR: 2,
  TRIP: 3,
} as const

/** Вид значения пункта — check_list_template_item.value_kind (константы CheckValueKind). */
export const CheckValueKind = {
  STRING: 1,
  NUMBER: 2,
  DICT_VALUE: 3,
} as const

/**
 * Пометки (теги) шаблонов — check_list_template.code (константы CheckTemplateCode). У шаблона может быть несколько пометок
 * через запятую: «transfer:check-list,trip-check:equipment»; сравнивать только через hasTag, не через ===.
 */
export const CheckTemplateCode = {
  /** чек-лист, который обнуляет передача вагона без имущества */
  TRANSFER_ZERO: 'transfer:check-list',
  /** опись экипировки вагона */
  EQUIPMENT: 'trip-check:equipment',
  /** медосмотр члена бригады */
  MEDICAL: 'trip-check:medical',
  /** инструктаж члена бригады */
  BRIEFING: 'trip-check:briefing',
} as const

/** Есть ли среди пометок code (через запятую, пробелы не учитываются) пометка tag; code пуст — нет. */
export function hasTag(code: string | null | undefined, tag: string): boolean {
  return !!code && code.split(',').some((part) => part.trim() === tag)
}

/** База расчёта границ числа по вагону — check_list_item_norm.basis (константы EquipBasis). */
export const EquipBasis = {
  WAGON: 1,
  SEAT: 2,
  COMPARTMENT: 3,
  WINDOW: 4,
} as const

/** Способ сравнения расчётной нормы — check_list_item_norm.quantity_kind (константы EquipQuantityKind). */
export const EquipQuantityKind = {
  EXACT: 1,
  AT_LEAST: 2,
} as const

/** Шаблон ответов (check_dict). */
export interface CheckDict extends Texts {
  id: number
  sortOrder: number
  disabled: boolean
}

export type CheckDictBody = Omit<CheckDict, 'id'>

/** Вариант ответа (check_dict_value). */
export interface CheckDictValue extends Texts {
  id: number
  checkDict: number
  sortOrder: number
  disabled: boolean
}

export type CheckDictValueBody = Omit<CheckDictValue, 'id' | 'checkDict'>

/** Шаблон чек-листа (check_list_template). */
export interface CheckTemplate extends Texts {
  id: number
  /** пометка шаблона — CheckTemplateCode или своя строка; null — без пометки */
  code: string | null
  /** что проверяют — CheckObject */
  checkObject: number
  sortOrder: number
  disabled: boolean
  /** правила шаблона: неисправность заявки на весь чек-лист — id справочника FaultType; null — заявки по пунктам */
  faultType: number | null
  /** правила шаблона: сравнивать с прошлым чек-листом вагона */
  comparePrevious: boolean
}

export type CheckTemplateBody = Omit<CheckTemplate, 'id'>

/** Пункт шаблона чек-листа (check_list_template_item): раздел (valueKind = null) или пункт со значением. */
export interface CheckItem extends Texts {
  id: number
  checkListTemplate: number
  /** раздел, в который входит пункт; null — верхний уровень */
  parentItem: number | null
  /** вид значения — CheckValueKind; null — раздел */
  valueKind: number | null
  /** шаблон ответов — у пункта с вариантом ответа */
  checkDict: number | null
  /** единица измерения — у пункта с числом; null — без единицы (пункт с единицей — количество) */
  unit: string | null
  /** к значению можно приложить фото */
  allowedPhoto: boolean
  /** к значению можно написать комментарий */
  allowedComment: boolean
  sortOrder: number
  disabled: boolean
}

export type CheckItemBody = Omit<CheckItem, 'id' | 'checkListTemplate'>

/** Норматив пункта чек-листа (check_list_item_norm). Числа — строкой или числом, как пришло (numeric). */
export interface CheckNorm {
  id: number
  checkListTemplateItem: number
  /** тип вагона — id справочника WagonType; null — для всех типов вагона */
  wagonType: number | null
  required: boolean
  numMin: number | null
  numMax: number | null
  /** база расчёта границ по вагону — EquipBasis; null — границы заданы вручную */
  basis: number | null
  quantityPerBasis: number | null
  /** способ сравнения — EquipQuantityKind; задан вместе с базой расчёта */
  quantityKind: number | null
  headTailExtra: number
  /** норма текстом, как в приказе */
  normText: string | null
  critical: boolean
  /** неисправность заявки — id справочника FaultType; null — нарушение без заявки */
  faultType: number | null
  dbeg: string
  dend: string | null
  /** допустимые варианты ответа */
  checkDictValues: number[]
}

export type CheckNormBody = Omit<CheckNorm, 'id' | 'checkListTemplateItem' | 'dbeg' | 'dend'>

/** Пункт чек-листа для заполнения: пункт шаблона и подсказки норматива для объекта проверки. */
export interface CheckFormItem extends CheckItem {
  /** норматив для объекта проверки; null — норматива нет */
  checkListItemNorm: number | null
  required: boolean
  numMin: number | null
  numMax: number | null
  /** способ сравнения расчётной нормы — EquipQuantityKind; null — границы заданы вручную или нормы нет */
  quantityKind: number | null
  /** норма текстом, как в приказе */
  normText: string | null
  /** число в прошлом чек-листе вагона по этому шаблону (если у шаблона включено сравнение); null — его нет */
  numPrevious: number | null
  critical: boolean
  checkDictValues: number[]
  /** неисправность заявки по нарушению; null — без заявки */
  faultType: number | null
}

/** Чек-лист для заполнения. */
export interface CheckForm {
  template: CheckTemplate
  items: CheckFormItem[]
  dictValues: CheckDictValue[]
}

/** Значение пункта в завершённом чек-листе. */
export interface CheckValueDraft {
  checkListTemplateItem: number
  valueString: string | null
  valueNumber: number | null
  valueCheckDictValue: number | null
  comment: string | null
  /** сохранённые фото, которые остаются при исправлении чек-листа */
  photos: number[]
}

/** Завершённый чек-лист (Ф-ЧЕК-03). photos — новые фото по id пункта шаблона; при исправлении шаблон и объект — из чек-листа. */
export interface CheckListDraft {
  checkListTemplate: number
  wagon: number | null
  /** маршрут рейса — trip_route.id: при проверке сотрудника и рейса */
  tripRoute: number | null
  usr: number | null
  /** когда проверка начата, ISO */
  createdDt: string
  values: CheckValueDraft[]
  photos: Map<number, Blob[]>
}

/** Шаблон чек-листа в данных. */
export interface CheckTemplateRef extends Texts {
  id: number
  /** пометка шаблона; null — без пометки */
  code: string | null
}

/** Заявка в данных. */
export interface RequestRef {
  id: number
  number: string
}

/** Проверка — строка списка (check_list). */
export interface CheckListRow {
  id: number
  checkListTemplate: CheckTemplateRef
  wagon: WagonRef | null
  /** маршрут рейса проверки; null — без рейса */
  tripRoute: TripRouteRef | null
  usr: UserRef | null
  createdByUsr: UserRef
  createdDt: string
  completedDt: string
  /** заявка на весь чек-лист; null — заявки на весь чек-лист нет */
  repairRequest: RequestRef | null
  violationCount: number
  requestCount: number
  /** акт передачи, который обнулил имущество вагона этим чек-листом; null — чек-лист составлен сотрудником */
  transferAct: number | null
}

/** Значение пункта проверки. */
export interface CheckListValue {
  id: number
  checkListTemplateItem: number
  valueString: string | null
  valueNumber: number | null
  valueCheckDictValue: number | null
  /** границы числа, по которым оно проверено; null — без границы */
  numMin: number | null
  numMax: number | null
  comment: string | null
  checkListItemNorm: number | null
  violation: boolean
  repairRequest: RequestRef | null
  /** фото — id; файл — photoUrl(id) */
  photos: number[]
}

/** Карточка проверки. */
export interface CheckListDetail extends CheckListRow {
  items: CheckItem[]
  values: CheckListValue[]
  dictValues: CheckDictValue[]
}

/** Фильтр списка проверок (Ф-ЧЕК-04): даты — 'YYYY-MM-DD'. */
export interface CheckListFilter {
  template: number | null
  /** пометка шаблона; null — любая */
  code?: string | null
  /** вагон — id вагона; null — все вагоны */
  wagon: number | null
  /** рейс — id рейса; не задан — все рейсы */
  trip?: number | null
  /** проверяемый сотрудник — id; null — все */
  usr?: number | null
  /** набор вагонов — id вагонов; пусто — все вагоны */
  wagons?: number[]
  query: string
  from: string | null
  to: string | null
}

// --- проверки

export async function fetchCheckTemplates(): Promise<CheckTemplate[]> {
  return (await http.get<CheckTemplate[]>('/check-templates')).data
}

/**
 * Рейсы проверок — варианты фильтра списка проверок: у которых есть чек-листы, и выбранный рейс trip, даже без
 * чек-листов; сначала поздние.
 */
export async function fetchCheckTrips(trip: number | null): Promise<TripOption[]> {
  return (await http.get<TripOption[]>('/check-lists/trips', { params: { trip } })).data
}

/** Проверяемые сотрудники — варианты фильтра списка проверок: у кого есть чек-листы, по ФИО. */
export async function fetchCheckUsrs(): Promise<UserRef[]> {
  return (await http.get<UserRef[]>('/check-lists/usrs')).data
}

/** Чек-лист для заполнения; wagon — при проверке вагона; exclude — исправляемый чек-лист: «было» — из чек-листа до него. */
export async function fetchCheckForm(
  template: number,
  wagon: number | null,
  exclude: number | null = null,
): Promise<CheckForm> {
  return (await http.get<CheckForm>('/check-lists/form', { params: { template, wagon, exclude } })).data
}

/** Последний чек-лист вагона с шаблонами с пометкой code — например, список имущества вагона; таких нет — null. */
export async function fetchLastCheckList(wagon: number, code: string): Promise<CheckListDetail | null> {
  return (await http.get<CheckListDetail | ''>('/check-lists/last', { params: { wagon, code } })).data || null
}

/** Последний чек-лист вагона по шаблону с пометкой и недостача в нём — готовность вагона к рейсу. */
export interface CheckListShortage {
  id: number
  checkListTemplate: CheckTemplateRef
  wagon: WagonRef
  createdDt: string
  /** сколько чисел ниже нижней границы; 0 — недостачи нет */
  shortageCount: number
}

/** Последние описи вагонов по шаблонам с недостачей; вагона без описей в ответе нет. */
export async function fetchCheckShortages(wagons: number[], at: string | null = null): Promise<CheckListShortage[]> {
  // at — только чек-листы, завершённые не позже этого момента
  const params = { wagons: wagons.join(','), at }
  return (await http.get<CheckListShortage[]>('/check-lists/shortages', { params })).data
}

/** Проверки по фильтру. sort — поле и направление сортировки; null — сначала новые. */
export async function fetchCheckLists(filter: CheckListFilter, sort: TableSort | null = null): Promise<CheckListRow[]> {
  const params = { ...filter, sort: sort?.field, desc: sort?.desc }
  return (await http.get<CheckListRow[]>('/check-lists', { params })).data
}

export async function fetchCheckList(id: number): Promise<CheckListDetail> {
  return (await http.get<CheckListDetail>(`/check-lists/${id}`)).data
}

/** Отправить завершённый чек-лист: Система проверяет значения и создаёт заявки по нарушениям. */
function checkForm(draft: CheckListDraft): FormData {
  const form = new FormData()
  const { photos, ...fields } = draft
  form.append('draft', new Blob([JSON.stringify(fields)], { type: 'application/json' }))
  photos.forEach((files, item) => files.forEach((f) => form.append(`photo_${item}`, f)))
  return form
}

export async function createCheckList(draft: CheckListDraft): Promise<CheckListDetail> {
  return (await http.post<CheckListDetail>('/check-lists', checkForm(draft))).data
}

/** Исправить чек-лист: автор в течение 10 минут после последнего сохранения; заявки по пунктам пересчитываются. */
export async function updateCheckList(id: number, draft: CheckListDraft): Promise<CheckListDetail> {
  return (await http.put<CheckListDetail>(`/check-lists/${id}`, checkForm(draft))).data
}

/** Адрес файла фото к значению пункта. */
export function checkPhotoUrl(id: number): string {
  return http.getUri({ url: `/check-lists/photos/${id}` })
}

// --- администрирование

export async function fetchCheckDicts(): Promise<CheckDict[]> {
  return (await http.get<CheckDict[]>('/admin/check-dicts')).data
}

export async function saveCheckDict(id: number | null, body: CheckDictBody): Promise<CheckDict> {
  return id === null
    ? (await http.post<CheckDict>('/admin/check-dicts', body)).data
    : (await http.put<CheckDict>(`/admin/check-dicts/${id}`, body)).data
}

export async function deleteCheckDict(id: number): Promise<void> {
  await http.delete(`/admin/check-dicts/${id}`)
}

export async function fetchCheckDictValues(dict: number): Promise<CheckDictValue[]> {
  return (await http.get<CheckDictValue[]>(`/admin/check-dicts/${dict}/values`)).data
}

/** Сохранить вариант ответа: id = null — новый вариант шаблона ответов dict. */
export async function saveCheckDictValue(
  dict: number,
  id: number | null,
  body: CheckDictValueBody,
): Promise<CheckDictValue> {
  return id === null
    ? (await http.post<CheckDictValue>(`/admin/check-dicts/${dict}/values`, body)).data
    : (await http.put<CheckDictValue>(`/admin/check-dict-values/${id}`, body)).data
}

export async function deleteCheckDictValue(id: number): Promise<void> {
  await http.delete(`/admin/check-dict-values/${id}`)
}

export async function fetchAdminCheckTemplates(): Promise<CheckTemplate[]> {
  return (await http.get<CheckTemplate[]>('/admin/check-templates')).data
}

export async function saveCheckTemplate(id: number | null, body: CheckTemplateBody): Promise<CheckTemplate> {
  return id === null
    ? (await http.post<CheckTemplate>('/admin/check-templates', body)).data
    : (await http.put<CheckTemplate>(`/admin/check-templates/${id}`, body)).data
}

export async function deleteCheckTemplate(id: number): Promise<void> {
  await http.delete(`/admin/check-templates/${id}`)
}

export async function fetchCheckItems(template: number): Promise<CheckItem[]> {
  return (await http.get<CheckItem[]>(`/admin/check-templates/${template}/items`)).data
}

/** Сохранить пункт: id = null — новый пункт шаблона template. */
export async function saveCheckItem(template: number, id: number | null, body: CheckItemBody): Promise<CheckItem> {
  return id === null
    ? (await http.post<CheckItem>(`/admin/check-templates/${template}/items`, body)).data
    : (await http.put<CheckItem>(`/admin/check-items/${id}`, body)).data
}

export async function deleteCheckItem(id: number): Promise<void> {
  await http.delete(`/admin/check-items/${id}`)
}

export async function fetchCheckNorms(item: number): Promise<CheckNorm[]> {
  return (await http.get<CheckNorm[]>(`/admin/check-items/${item}/norms`)).data
}

/** Сохранить норматив: id = null — новый норматив пункта item. По нормативу проверены значения — сервер заводит новый. */
export async function saveCheckNorm(item: number, id: number | null, body: CheckNormBody): Promise<CheckNorm> {
  return id === null
    ? (await http.post<CheckNorm>(`/admin/check-items/${item}/norms`, body)).data
    : (await http.put<CheckNorm>(`/admin/check-norms/${id}`, body)).data
}

export async function deleteCheckNorm(id: number): Promise<void> {
  await http.delete(`/admin/check-norms/${id}`)
}
