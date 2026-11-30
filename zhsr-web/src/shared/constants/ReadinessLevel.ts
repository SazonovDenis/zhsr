/** Уровень пункта готовности — значения ReadinessLevel сервера. */
export const ReadinessLevel = {
  /** проблемы нет */
  OK: 1,
  /** есть проблема, её можно устранить */
  PROBLEM: 2,
  /** неустранимая проблема */
  CRITICAL: 3,
} as const
