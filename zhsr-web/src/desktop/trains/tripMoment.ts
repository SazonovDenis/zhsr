import type { InjectionKey } from 'vue'

import type { TrainChange, WagonProblem } from '@/api/trains'
import type { CrewMember } from '@/api/trips'
import type { IconName } from '@/shared/icons/icons'

/** Рейс поезда, выбранный на экране поезда: состав показывается на его отправление. */
export interface TripMoment {
  id: number
  /** рейс словами: «002 • Алматы — Астана • 22.11 10:00» */
  text: string
  /** номер поезда маршрута: «655/656» */
  number: string
  /** момент состава, ISO: фактическое отправление, если было, иначе плановое */
  at: string
  /** рейс отправлен: состав на отправление — по факту; иначе — ожидаемый по плану */
  fact: boolean
  /** статус рейса — константы TripStatus */
  tripStatusType: number
  /** плановое отправление, ISO */
  plannedDt: string
  /** остановка отправления — route_station.id; null — у маршрута нет остановок */
  departureRouteStation: number | null
  /** станция отправления — id справочника Station; null — у маршрута нет остановок */
  departureStation: number | null
  /** неготовность вагонов рейса — расчёт сервера по планам */
  problems: WagonProblem[]
  /** бригада рейса */
  crew: CrewMember[]
  /** проверки бригады по пометке шаблона: ФИО членов бригады без чек-листа по этому рейсу */
  crewNotChecked: Record<string, string[]>
  /** время начала последнего чек-листа проверки бригады по пометке шаблона, ISO */
  crewCheckedDt: Record<string, string>
}

/** Действие пункта неготовности — мягкая ссылка. */
export interface ReadinessLink {
  /** текст на русском: переводит SoftLink */
  text: string
  /** текст после ссылки: «от 25.11 14:30» */
  suffix?: string
  /** зелёная плашка перед ссылкой (проводники по норме): «Ответственные назначены» */
  chip?: string
  disabled?: boolean
  /** подсказка: причина недоступности или пояснение */
  title?: string
  run: () => void
}

/** Неготовность вагона состава: плашка, пояснения и действия; тексты готовые (переведены). */
export interface ReadinessEntry {
  title: string
  /** недостача или опись: панель вагона показывает её одним блоком со списком описей */
  equip?: boolean
  /** константы ReadinessLevel */
  level: number
  lines: string[]
  links: ReadinessLink[]
  /** текст плашки в панели вагона, если он короче title колонки: «Не закрыто:» — дальше идут ссылки */
  panelTitle?: string
  /** слово между ссылками в панели: «2 заявки, из них 1 критическая»; без него ссылки идут подряд */
  linkJoin?: string
  /** значок плашки слева (material-иконка) */
  icon?: string | undefined
  /** значок плашки слева — иконка приложения (src/shared/icons); важнее icon */
  svg?: IconName | undefined
}

/** Выполненный пункт готовности вагона: текст плашки и значок. */
export interface ReadyItem {
  text: string
  icon?: string | undefined
  svg?: IconName | undefined
}

/** Пункты готовности вагона: неготовности и выполненные пункты. */
export interface WagonReadiness {
  entries: ReadinessEntry[]
  ready: ReadyItem[]
  /** действия вагона вне неготовностей: смена ответственных, когда норма не нарушена */
  links: ReadinessLink[]
  /** описи, на основании которых сделано заключение о готовности; показываются всегда */
  nav: ReadinessLink[]
}

/** Готовность вагона состава по ключу строки — для ячейки (provide/inject). */
export const TRIP_READINESS: InjectionKey<(key: number) => WagonReadiness | undefined> = Symbol('tripReadiness')

/** Выделенный вагон состава для панели поезда: готовность и планы. */
export interface MomentWagonDetails {
  /** готовность с заголовком; null — рейс не выбран */
  readiness: ({ title: string } & WagonReadiness) | null
  /** планы вагона — те же, что в колонке планов; пусто — подраздела нет */
  plans: TrainChange[]
  /** заголовок планов — на русском */
  plansTitle: string
  /** выбранная запись журнала (changeKey) */
  selectedPlan: string | null
  selectedTrip: number | null
}

/** Действия над планами вагона в ячейке «Запланировано» состава — как в журнале (provide/inject). */
export interface MomentPlans {
  /** выбрать запись плана журнала (changeKey) */
  select: (key: string) => void
  /** выбрать рейс поезда */
  pickTrip: (id: number) => void
}

export const MOMENT_PLANS: InjectionKey<MomentPlans> = Symbol('momentPlans')
