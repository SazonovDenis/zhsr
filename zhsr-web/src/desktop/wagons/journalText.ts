import type { WagonJournalRow, WagonPlace } from '@/api/wagons'
import { CheckTemplateCode, hasTag } from '@/api/checks'
import { JournalBasis } from '@/api/wagons'
import { t } from '@/boot/i18n'
import { textOf } from '@/shared/checks/texts'
import { LocationType } from '@/shared/constants/systemDicts'
import { tripRouteRefDatedText } from '@/shared/trips/tripRefText'
import { placeText } from '@/shared/wagonPlace'

/** Расположение из журнала для показа: «Астана-1 • станция», вагон в рейсе — «Рейс 655 • … • дд.мм чч:мм». */
export function journalPlace(p: WagonPlace): string {
  if (p.locationType === LocationType.TRIP)
    return placeText(p.locationType, null, p.tripRoute ? tripRouteRefDatedText(p.tripRoute) : null)
  return placeText(p.locationType, p.place)
}

/** Основание записи журнала словами: «Отцепка в рейсе …», «Отправление рейса …», «Ввод вагона». */
export function basisText(row: WagonJournalRow): string {
  const trip = row.basisTripRoute ? tripRouteRefDatedText(row.basisTripRoute) : ''
  switch (row.basisType) {
    case JournalBasis.ENTRY:
      return t('Ввод вагона')
    case JournalBasis.MANUAL:
      return t('Ручная правка')
    case JournalBasis.TRANSFER:
      return t('Акт передачи {n}', { n: row.actNumber ?? '' })
    case JournalBasis.DETACH:
      return t('Отцепка в рейсе {trip}', { trip })
    case JournalBasis.ATTACH:
      return t('Прицепка в рейсе {trip}', { trip })
    case JournalBasis.DEPARTURE:
      return t('Отправление рейса {trip}', { trip })
    case JournalBasis.ARRIVAL:
      return t('Прибытие рейса {trip}', { trip })
    case JournalBasis.CHECK:
      return t(
        hasTag(row.checkListTemplate?.code, CheckTemplateCode.EQUIPMENT)
          ? 'Опись «{name}», нарушений: {n}'
          : 'Проверка «{name}», нарушений: {n}',
        {
          name: textOf(row.checkListTemplate),
          n: row.violationCount ?? 0,
        },
      )
    default:
      return ''
  }
}
