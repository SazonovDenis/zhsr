import type { WagonRef } from '@/api/requests'
import type { StaffRow } from '@/api/staff'
import { t } from '@/boot/i18n'
import { dictManager } from '@/shared/dict/DictManager'
import { formatDateTime } from '@/shared/format'
import { tripRefText } from '@/shared/trips/tripRefText'

/** Вагоны строкой: «ваг. 12, 13»; вагонов нет — пусто. */
export function wagonsText(wagons: WagonRef[]): string {
  return wagons.length ? t('ваг. {list}', { list: wagons.map((w) => w.number).join(', ') }) : ''
}

/** Место принадлежности: станция, парк отстоя, депо или участок; нет — пусто. */
function belongText(row: StaffRow): string {
  if (row.station !== null) return dictManager.getValue('Station', row.station)
  if (row.yard !== null) return dictManager.getValue('Yard', row.yard)
  if (row.depot !== null) return dictManager.getValue('Depot', row.depot)
  return row.section !== null ? sectionText(row.section) : ''
}

/** Где сотрудник сейчас, первой строкой: в рейсе — рейс, иначе место принадлежности; ничего — тире. */
export function factMain(row: StaffRow): string {
  if (row.factTrip) return t('Рейс {trip}', { trip: tripRefText(row.factTrip) })
  return belongText(row) || '—'
}

/** Участок: «Участок Акмолинский». */
function sectionText(section: number): string {
  return t('Участок {name}', { name: dictManager.getValue('Section', section) })
}

/** Где сотрудник сейчас, второй строкой: в рейсе — должность и вагоны, иначе участок места принадлежности и вагоны по факту. */
export function factSub(row: StaffRow): string {
  const parts = row.factTrip
    ? [row.factDuty !== null ? dictManager.getValue('CrewDuty', row.factDuty) : '', wagonsText(row.factWagons)]
    : [
        // участок: у сотрудника с участком вместо места он уже в первой строке
        row.section !== null && (row.station !== null || row.yard !== null || row.depot !== null)
          ? sectionText(row.section)
          : '',
        wagonsText(row.factWagons),
      ]
  return parts.filter(Boolean).join(' • ')
}

/** Ближайшее назначение первой строкой: рейс; не назначен — тире. */
export function planMain(row: StaffRow): string {
  return row.planTrip ? tripRefText(row.planTrip) : '—'
}

/** Ближайшее назначение второй строкой: отправление, должность, вагоны по плану. */
export function planSub(row: StaffRow): string {
  if (!row.planTrip) return ''
  return [
    formatDateTime(row.planTrip.plannedDt),
    row.planDuty !== null ? dictManager.getValue('CrewDuty', row.planDuty) : '',
    wagonsText(row.planWagons),
  ]
    .filter(Boolean)
    .join(' • ')
}

/** Текущая принадлежность сотрудника для подписи в окне перемещения. */
export function placeLabel(row: StaffRow): string {
  return belongText(row) || t('депо не задано')
}
