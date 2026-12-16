import { date } from 'quasar'

import type { PlanProblem, WagonProblem } from '@/api/trains'
import { t } from '@/boot/i18n'
import { WagonLocationCause } from '@/shared/constants/WagonLocationCause'
import { WagonProblemType } from '@/shared/constants/WagonProblemType'
import { LocationType } from '@/shared/constants/systemDicts'
import { dictManager } from '@/shared/dict/DictManager'
import { formatDateTime } from '@/shared/format'
import { tripRefDatedText } from '@/shared/trips/tripRefText'
import { placeText } from '@/shared/wagonPlace'
import type { Phrase } from './phrase'

/**
 * Вид плашки неготовности: если причина — другой план, обе стороны показаны одинаково — «вагон занят».
 */
export function chipType(p: WagonProblem): number {
  return p.competition ? WagonProblemType.TAKEN : p.wagonProblemType
}

/** Неготовность вагона словами. Справочники Station, Depot, Yard и LocationKind должен загрузить вызывающий. */
export function wagonProblemText(p: WagonProblem): string {
  const detail = wagonProblemDetail(p)
  const text =
    chipType(p) === WagonProblemType.YARD ? t('нужна передача на станцию: {place}', { place: detail }) : detail
  return t('Вагон {n}: {text}', { n: p.wagon.number, text })
}

/**
 * Предупреждение перед сохранением без номера вагона: «будет на станции …, а нужен будет на станции … 26.11 в 09:35,
 * для рейса 655/656.» — где окажется вагон, где, когда и для чего вагон нужен. Станции — жирным, рейс — ссылкой. Время
 * отправления рейса — после номера, только если отличается от времени, когда нужен вагон. Справочники — как у
 * wagonProblemText.
 */
export function planProblemPhrase(row: PlanProblem, p: WagonProblem): Phrase {
  const station = (id: number | null): Phrase => ({
    key: 'на станции {station}',
    params: { station: { bold: dictManager.getValue('Station', id) } },
  })
  const dayTime = (dt: string): Phrase => ({
    key: '{date} в {time}',
    params: { date: { bold: date.formatDate(dt, 'DD.MM') }, time: { bold: date.formatDate(dt, 'HH:mm') } },
  })
  if (p.wagonProblemType === WagonProblemType.TAKEN) return takenPhrase(row, p, dayTime(p.needDt))
  const busy = p.wagonProblemType === WagonProblemType.BUSY
  const inStation =
    p.wagonProblemType === WagonProblemType.PLACE
      ? p.locationType === LocationType.STATION || p.locationType === LocationType.TRIP || p.locationType === null
      : p.wagonProblemType === WagonProblemType.STATION || p.wagonProblemType === WagonProblemType.SECTION
  let where: Phrase
  if (busy) {
    const detach = p.dend
      ? p.dendStation === null
        ? { key: 'отцепка запланирована на {time}', params: { time: { bold: formatDateTime(p.dend) } } }
        : {
            key: 'отцепка запланирована на {time} на станции {station}',
            params: {
              time: { bold: formatDateTime(p.dend) },
              station: { bold: dictManager.getValue('Station', p.dendStation) },
            },
          }
      : t('отцепка не запланирована')
    where = { key: 'в поезде {train} ({detach})', params: { train: { bold: p.train!.name }, detach } }
  } else if (inStation) {
    where = p.station === null ? t('в рейсе') : station(p.station)
  } else {
    where = {
      key: p.locationType === LocationType.DEPOT ? 'в депо: {place}' : 'в парке отстоя: {place}',
      params: { place: { bold: placeText(p.locationType, p.place) } },
    }
  }
  if (row.transfer) {
    const need = placeText(p.needLocationType, p.needPlace)
    return {
      key: 'перед планируемой передачей {when} вагон будет {where}, а должен быть {target}.',
      params: {
        where,
        when: dayTime(p.needDt),
        target:
          p.needLocationType === LocationType.STATION
            ? station(p.needPlace)
            : {
                key: p.needLocationType === LocationType.DEPOT ? 'в депо: {place}' : 'в парке отстоя: {place}',
                params: { place: { bold: need } },
              },
      },
    }
  }
  const train = row.train!
  let purpose: Phrase
  if (row.trip) {
    const link = { trip: row.trip.id, train: train.id, text: row.trip.trainNumber }
    const sameTime = date.getDateDiff(row.trip.plannedDt, p.needDt, 'minutes') === 0
    purpose = {
      key: 'для рейса {trip}',
      params: {
        trip: sameTime
          ? link
          : { key: '{number} от {when}', params: { number: link, when: dayTime(row.trip.plannedDt) } },
      },
    }
  } else if (busy) purpose = t('для прицепки вне рейса')
  else purpose = { key: 'для прицепки к поезду {train} вне рейса', params: { train: { bold: train.name } } }
  // вагон окажется не там из-за передачи: конфликт передачи с этим планом
  const afterTransfer = p.causeType === WagonLocationCause.TRANSFER
  return {
    key: afterTransfer
      ? 'после запланированной передачи {transfer} будет {where}, а должен быть {when} {target}, {purpose}.'
      : 'будет {where}, а нужен будет {when} {target}, {purpose}.',
    params: {
      transfer: p.causeDt ? dayTime(p.causeDt) : '',
      where,
      target: busy ? { key: 'в поезде {train}', params: { train: { bold: train.name } } } : station(p.needStation),
      when: dayTime(p.needDt),
      purpose,
    },
  }
}

/** Встречная проблема фразой: план строки row забирает вагон у другого плана. */
function takenPhrase(row: PlanProblem, p: WagonProblem, when: Phrase): Phrase {
  const target: Phrase = p.trip
    ? { key: 'рейсу {trip}', params: { trip: { trip: p.trip.id, train: p.train!.id, text: p.trip.trainNumber } } }
    : p.train
      ? { key: 'прицепке к поезду {train}', params: { train: { bold: p.train.name } } }
      : t('передаче')
  const cause = row.trip ? t('этот рейс') : t('этот план')
  return p.locationType === null
    ? { key: 'нужен {target} {when}, а {cause} занимает вагон.', params: { target, when, cause } }
    : {
        key: 'нужен {target} {when} {needed}, а {cause} увозит вагон: вагон окажется {where}.',
        params: { target, when, needed: takenNeedText(p), cause, where: takenWhereText(p) },
      }
}

/** Где вагон нужен другому плану. */
function takenNeedText(p: WagonProblem): string {
  if (p.needStation !== null)
    return t('на станции {place}', { place: dictManager.getValue('Station', p.needStation) })
  const place = placeText(p.needLocationType, p.needPlace)
  if (p.needLocationType === LocationType.DEPOT) return t('в депо {place}', { place })
  if (p.needLocationType === LocationType.YARD) return t('в парке отстоя {place}', { place })
  return t('на станции {place}', { place })
}

/** Куда план уводит вагон. */
function takenWhereText(p: WagonProblem): string {
  return p.locationType === LocationType.TRIP ? t('в рейсе') : wagonStandText(p)
}

/** Встречная проблема рейса двумя строками: кому ещё нужен вагон и куда этот рейс уводит вагон. */
function takenLines(p: WagonProblem): string[] {
  const target = p.trip
    ? t('рейсу {trip}', { trip: tripRefDatedText(p.trip) })
    : p.train
      ? t('прицепке к поезду {train}', { train: p.train.name })
      : t('передаче')
  const when = formatDateTime(p.needDt)
  return p.locationType === null
    ? [t('Вагон нужен и {target} с {when}', { target, when }), t('Этот рейс занимает вагон')]
    : [
        t('Вагон нужен и {target} с {when} {needed}', { target, when, needed: takenNeedText(p) }),
        t('Этот рейс увозит вагон: вагон окажется {where}', { where: takenWhereText(p) }),
      ]
}

/** Конкуренция со стороны плана, которому вагона не хватает: какой другой план уводит вагон и куда. */
function rivalLines(p: WagonProblem): string[] {
  const where = takenWhereText(p)
  const rival =
    p.causeType === WagonLocationCause.ARRIVAL
      ? t('Вагон нужен и рейсу {trip}: тот рейс увозит вагон, вагон окажется {where}', {
          trip: tripRefDatedText(p.causeTrip!),
          where,
        })
      : p.causeType === WagonLocationCause.DETACH
        ? t('Вагон участвует и в отцепке от поезда {train} {when}: вагон окажется {where}', {
            train: p.causeTrain!.name,
            when: formatDateTime(p.causeDt),
            where,
          })
        : t('Вагон участвует и в передаче {when}: вагон окажется {where}', {
            when: formatDateTime(p.causeDt),
            where,
          })
  const time = formatDateTime(p.needDt)
  return [
    rival,
    p.needStation === null
      ? t('Вагон нужен с {time} {needed}', { time, needed: takenNeedText(p) })
      : t('Нужен на станции {station} с {time}', {
          station: dictManager.getValue('Station', p.needStation),
          time,
        }),
  ]
}

/**
 * Неготовность по расположению развёрнуто: где вагон окажется, когда и за счёт чего, затем где и когда он нужен; вагон,
 * который стоит на месте, — одной строкой «Находится …, а нужен …». Занятость в другом поезде — одной строкой
 * wagonProblemDetail. Справочники — как у wagonProblemText.
 */
export function wagonProblemLines(p: WagonProblem): string[] {
  if (p.wagonProblemType === WagonProblemType.BUSY) return [wagonProblemDetail(p)]
  if (p.wagonProblemType === WagonProblemType.TAKEN) return takenLines(p)
  if (p.competition) return rivalLines(p)
  const needStation = dictManager.getValue('Station', p.needStation)
  const needTime = formatDateTime(p.needDt)
  const cause = wagonCauseText(p)
  if (cause) return [cause, t('Нужен на станции {station} с {time}', { station: needStation, time: needTime })]
  // вагон просто стоит на месте — одной строкой: где находится и где нужен
  return [
    t('Находится {where}, а нужен на станции {station} с {time}', {
      where: wagonStandText(p),
      station: needStation,
      time: needTime,
    }),
  ]
}

/** Где вагон стоит: «на станции Астана-1», «в депо …», «в парке отстоя …». */
function wagonStandText(p: WagonProblem): string {
  const place = placeText(p.locationType, p.place)
  if (p.locationType === LocationType.DEPOT) return t('в депо {place}', { place })
  if (p.locationType === LocationType.YARD) return t('в парке отстоя {place}', { place })
  return t('на станции {place}', { place })
}

/** Где вагон окажется к нужному времени, когда и за счёт чего; пусто — вагон остаётся на месте. */
function wagonCauseText(p: WagonProblem): string {
  const station = (id: number | null) => (id === null ? t('не задана') : dictManager.getValue('Station', id))
  const time = p.causeDt ? formatDateTime(p.causeDt) : ''
  const trip = p.causeTrip ? tripRefDatedText(p.causeTrip) : ''
  if (p.causeType === WagonLocationCause.ARRIVAL)
    return t('Окажется на станции {station}: {time} по плану туда прибывает рейс {trip}', {
      station: station(p.station),
      time,
      trip,
    })
  if (p.causeType === WagonLocationCause.DETACH)
    return t('Окажется на станции {station}: на {time} запланирована отцепка от поезда {train}', {
      station: station(p.station),
      time,
      train: p.causeTrain!.name,
    })
  if (p.causeType === WagonLocationCause.TRANSFER)
    return t('Окажется {where}: на {time} запланирована передача', { where: wagonStandText(p), time })
  if (p.locationType === LocationType.TRIP)
    return p.causeDt
      ? t('Окажется в рейсе: сейчас едет в рейсе {trip}, по плану прибытие {time} на станцию {station}', {
          trip,
          time,
          station: station(p.causeStation),
        })
      : t('Окажется в рейсе: сейчас едет в рейсе {trip}', { trip })
  return ''
}

/**
 * Занятость вагона в другом поезде тремя частями: «На период рейса вагон будет занят в поезде Сборный-2», рейс этого
 * поезда (null — рейса нет) и «с 08.12 15:21 до 14.12 07:13». Рейс — отдельно, чтобы показать его ссылкой.
 */
export function wagonBusyParts(p: WagonProblem): {
  prefix: string
  head: string
  tripText: string | null
  tail: string
} {
  const prefix = t(p.fact ? 'На период рейса вагон занят в поезде' : 'На период рейса вагон будет занят в поезде')
  const from = formatDateTime(p.dbeg)
  const tail = p.dend
    ? t('с {from} до {to}', { from, to: formatDateTime(p.dend) })
    : t('с {from}, отцепка не запланирована', { from })
  return { prefix, head: `${prefix} ${p.train!.name}`, tripText: p.trip ? tripRefDatedText(p.trip) : null, tail }
}

/** Подробности неготовности без номера вагона — для ячейки в строке вагона. Справочники — как у wagonProblemText. */
export function wagonProblemDetail(p: WagonProblem): string {
  if (p.wagonProblemType === WagonProblemType.BUSY) {
    const { head, tripText, tail } = wagonBusyParts(p)
    return tripText ? `${head} (${t('рейс {trip}', { trip: tripText })}) ${tail}` : `${head} ${tail}`
  }
  if (p.wagonProblemType === WagonProblemType.TAKEN) return takenLines(p).join('. ')
  if (p.competition) return rivalLines(p).join('. ')
  const station = (id: number | null) => dictManager.getValue('Station', id)
  if (p.wagonProblemType === WagonProblemType.STATION) {
    return t('будет на станции {station}, а нужен на станции {need}: требуется передача на станцию', {
      station: station(p.station),
      need: station(p.needStation),
    })
  }
  if (p.wagonProblemType === WagonProblemType.SECTION) {
    const need = station(p.needStation)
    return p.station === null
      ? t('будет в рейсе, а нужен на станции {need}: требуется перегоночный рейс', { need })
      : t('будет на станции {station} в другом участке, а нужен на станции {need}: требуется перегоночный рейс', {
          station: station(p.station),
          need,
        })
  }
  return `${placeText(p.locationType, p.place)} • ${dictManager.getValue('LocationKind', p.locationType)}`
}
