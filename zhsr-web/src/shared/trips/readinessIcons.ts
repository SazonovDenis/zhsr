import type { IconName } from '@/shared/icons/icons'
import { WagonProblemType } from '@/shared/constants/WagonProblemType'

/** Значки плашек готовности (material-иконки): одни и те же у рейса и у вагона состава. */
export const ReadinessIcon = {
  PLAN_PENDING: 'pending_actions',
  READY: 'check_circle',
} as const

/** Значки плашек - иконки приложения (src/shared/icons): опись - как чек-листы, вагоны - как вагоны меню, ПЭМ и ЛНП - контурная голова в фуражке, проводник - контурный силуэт с погонами, медосмотр - контурный чемоданчик, инструктаж - контурный человек с волнами речи, поезд - контурный локомотив, заявки - гаечный ключ, как в меню. */
export const ReadinessSvg = {
  EQUIP: 'checks',
  CHIEF: 'chief',
  WAGONS: 'wagons',
  MEDICAL: 'medical',
  CONDUCTORS: 'conductor',
  BRIEFING: 'briefing',
  TRAIN: 'train',
  REQUESTS: 'requests',
} as const satisfies Record<string, IconName>

/** Значок неготовности расположения вагона по виду (WagonProblemType). */
export const PROBLEM_ICONS: Record<number, string> = {
  [WagonProblemType.SECTION]: 'map',
  [WagonProblemType.STATION]: 'wrong_location',
  [WagonProblemType.YARD]: 'sync_alt',
  [WagonProblemType.BUSY]: 'sync_problem',
  [WagonProblemType.TAKEN]: 'call_split',
}
