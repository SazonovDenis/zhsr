import type { CancelledResponsible } from '@/api/trips'
import { t } from '@/boot/i18n'
import { WagonResponsibleTripPoint } from '@/shared/constants/WagonResponsible'

/** План ответственных за вагон строкой: «Вагон 15030 • На маршрут • Иванов И. И., Петров П. П.» */
export const responsiblePlanText = (r: CancelledResponsible) =>
  [
    t('Вагон {number}', { number: r.wagon.number }),
    r.tripPoint === WagonResponsibleTripPoint.ARRIVAL ? t('После маршрута') : t('На маршрут'),
    r.usrs.map((u) => u.name).join(', ') || t('не назначен'),
  ].join(' • ')
