import type { IconName } from '@/shared/icons/icons'
import { WagonProblemType } from '@/shared/constants/WagonProblemType'

/** Значки плашек готовности (material-иконки): одни и те же у рейса и у вагона состава. */
export const ReadinessIcon = {
  TRAIN: 'train',
  PLAN_PENDING: 'pending_actions',
  BRIEFING: 'record_voice_over',
  REQUESTS: 'build',
  READY: 'check_circle',
} as const

/** Значки плашек - иконки приложения (src/shared/icons): опись - как чек-листы, вагоны - как вагоны меню, ПЭМ и ЛНП - контурная голова в фуражке, проводник - силуэт с погонами, медосмотр - контурный чемоданчик. */
export const ReadinessSvg = {
  EQUIP: 'checks',
  CHIEF: 'chief',
  WAGONS: 'wagons',
  MEDICAL: 'medical',
  CONDUCTORS: 'conductor',
} as const satisfies Record<string, IconName>

/** Значок неготовности расположения вагона по виду (WagonProblemType). */
export const PROBLEM_ICONS: Record<number, string> = {
  [WagonProblemType.SECTION]: 'map',
  [WagonProblemType.STATION]: 'wrong_location',
  [WagonProblemType.YARD]: 'sync_alt',
  [WagonProblemType.BUSY]: 'sync_problem',
}
