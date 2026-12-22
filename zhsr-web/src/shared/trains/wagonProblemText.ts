import { date } from 'quasar'

import type { PlanProblem, WagonProblem } from '@/api/composition'
import { t } from '@/boot/i18n'
import { WagonLocationCause } from '@/shared/constants/WagonLocationCause'
import { WagonProblemType } from '@/shared/constants/WagonProblemType'
import { LocationType } from '@/shared/constants/systemDicts'
import { dictManager } from '@/shared/dict/DictManager'
import { formatClock, formatDateTime, formatDay } from '@/shared/format'
import { tripRouteRefDatedText, tripRouteRefText } from '@/shared/trips/tripRefText'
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
 * для маршрута 655 • Астана-1 — Аркалык.» — где окажется вагон, где, когда и для чего вагон нужен. Станции — жирным,
 * маршрут рейса — ссылкой с номером и названием. Время отправления маршрута рейса — после названия, только если
 * отличается от времени, когда нужен вагон. Справочники — как у wagonProblemText.
 *
 * @param links маршрут рейса ссылкой; false — выделен жирным, без ссылки, и у каждого маршрута рейса — плановое
 *   отправление (информационные панели окон прицепки и отцепки)
 */
export function planProblemPhrase(row: PlanProblem, p: WagonProblem, links = true): Phrase {
  const tripLink = (tripRoute: TripRouteLike): Phrase =>
    links ? tripRouteLink(tripRoute) : { bold: tripRouteRefDatedText(tripRoute) }
  const station = (id: number | null): Phrase => ({
    key: 'на станции {station}',
    params: { station: { bold: dictManager.getValue('Station', id) } },
  })
  const dayTime = (dt: string): Phrase => ({
    key: '{date} в {time}',
    params: { date: { bold: formatDay(new Date(dt)) }, time: { bold: formatClock(new Date(dt)) } },
  })
  if (p.wagonProblemType === WagonProblemType.TAKEN) {
    // время, когда вагон нужен, уже названо: без даты отправления у маршрута рейса, если она та же
    const takenLink = (tripRoute: TripRouteLike): Phrase =>
      !links && date.getDateDiff(tripRoute.plannedDt, p.needDt, 'minutes') === 0
        ? { bold: tripRouteRefText(tripRoute) }
        : tripLink(tripRoute)
    return takenPhrase(row, p, dayTime(p.needDt), takenLink)
  }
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
    where = {
      key: 'в составе маршрута {trip} ({detach})',
      params: { trip: tripLink(p.tripRoute!), detach },
    }
  } else if (inStation) {
    // вагон в рейсе — каком: маршрут рейса, в котором он едет
    where =
      p.station !== null
        ? station(p.station)
        : p.locationType === LocationType.TRIP && p.causeTripRoute
          ? { key: 'в рейсе по маршруту {trip}', params: { trip: tripLink(p.causeTripRoute) } }
          : t('в рейсе')
  } else {
    where = {
      key: p.locationType === LocationType.DEPOT ? 'в депо: {place}' : 'в парке отстоя: {place}',
      params: { place: { bold: placeText(p.locationType, p.place) } },
    }
  }
  // вагон забирают передачей, у которой «куда» ещё не выбрано: где он окажется, не известно
  const takenAway = p.causeType === WagonLocationCause.TRANSFER && p.place === null
  if (row.transfer) {
    const need = placeText(p.needLocationType, p.needPlace)
    return {
      key: takenAway
        ? 'нужен {target} для планируемой передачи {when}, а эта передача заберёт вагон раньше.'
        : 'перед планируемой передачей {when} вагон будет {where}, а должен быть {target}.',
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
  const tripRoute = row.tripRoute!
  const link = tripLink(tripRoute)
  const sameTime = date.getDateDiff(tripRoute.plannedDt, p.needDt, 'minutes') === 0
  const purpose: Phrase = {
    key: 'для маршрута {trip}',
    params: {
      // дата уже в самом маршруте рейса (без ссылок) или совпадает со временем, когда нужен вагон
      trip:
        sameTime || !links
          ? link
          : { key: '{number} от {when}', params: { number: link, when: dayTime(tripRoute.plannedDt) } },
    },
  }
  // вагон окажется не там из-за передачи: конфликт передачи с этим планом
  const afterTransfer = p.causeType === WagonLocationCause.TRANSFER
  if (takenAway) {
    return {
      key: 'нужен будет {when} {target}, {purpose}, а эта передача заберёт вагон раньше.',
      params: { when: dayTime(p.needDt), target: station(p.needStation), purpose },
    }
  }
  return {
    key: afterTransfer
      ? p.fact
        ? 'после передачи {transfer}, которая ожидает приёма, будет {where}, а должен быть {when} {target}, {purpose}.'
        : 'после запланированной передачи {transfer} будет {where}, а должен быть {when} {target}, {purpose}.'
      : 'будет {where}, а нужен будет {when} {target}, {purpose}.',
    params: {
      transfer: p.causeDt ? dayTime(p.causeDt) : '',
      where,
      target: busy ? { key: 'в составе маршрута {trip}', params: { trip: link } } : station(p.needStation),
      when: dayTime(p.needDt),
      purpose,
    },
  }
}

type TripRouteLike = { id: number; trip: number; routeNumber: string; name: string; plannedDt: string }

/** Ссылка на маршрут рейса во фразе: «655 • Астана-1 — Аркалык». */
function tripRouteLink(tripRoute: TripRouteLike): Phrase {
  return { trip: tripRoute.trip, tripRoute: tripRoute.id, text: tripRouteRefText(tripRoute) }
}

/** Встречная проблема фразой: план строки row забирает вагон у другого плана. */
function takenPhrase(
  row: PlanProblem,
  p: WagonProblem,
  when: Phrase,
  tripLink: (tripRoute: TripRouteLike) => Phrase,
): Phrase {
  const target: Phrase = p.tripRoute
    ? { key: 'маршруту {trip}', params: { trip: tripLink(p.tripRoute) } }
    : t('передаче')
  const cause = row.tripRoute ? t('этот маршрут') : t('этот план')
  return p.locationType === null
    ? { key: 'нужен {target} {when}, а {cause} занимает вагон.', params: { target, when, cause } }
    : {
        key: 'нужен {target} {when} {needed}, а {cause} увозит вагон: вагон окажется {where}.',
        params: { target, when, needed: takenNeedText(p), cause, where: takenWhereText(p) },
      }
}

/** Где вагон нужен другому плану. */
function takenNeedText(p: WagonProblem): string {
  if (p.needStation !== null) return t('на станции {place}', { place: dictManager.getValue('Station', p.needStation) })
  const place = placeText(p.needLocationType, p.needPlace)
  if (p.needLocationType === LocationType.DEPOT) return t('в депо {place}', { place })
  if (p.needLocationType === LocationType.YARD) return t('в парке отстоя {place}', { place })
  return t('на станции {place}', { place })
}

/** Куда план уводит вагон. */
function takenWhereText(p: WagonProblem): string {
  return p.locationType === LocationType.TRIP ? t('в рейсе') : wagonStandText(p)
}

/** Встречная проблема маршрута рейса двумя строками: кому ещё нужен вагон и куда этот маршрут уводит вагон. */
function takenLines(p: WagonProblem): string[] {
  const target = p.tripRoute ? t('маршруту {trip}', { trip: tripRouteRefDatedText(p.tripRoute) }) : t('передаче')
  const when = formatDateTime(p.needDt)
  return p.locationType === null
    ? [t('Вагон нужен и {target} с {when}', { target, when }), t('Этот маршрут занимает вагон')]
    : [
        t('Вагон нужен и {target} с {when} {needed}', { target, when, needed: takenNeedText(p) }),
        t('Этот маршрут увозит вагон: вагон окажется {where}', { where: takenWhereText(p) }),
      ]
}

/** Конкуренция со стороны плана, которому вагона не хватает: какой другой план уводит вагон и куда. */
function rivalLines(p: WagonProblem): string[] {
  const where = takenWhereText(p)
  const rival =
    p.causeType === WagonLocationCause.ARRIVAL
      ? t('Вагон нужен и маршруту {trip}: тот маршрут увозит вагон, вагон окажется {where}', {
          trip: tripRouteRefDatedText(p.causeTripRoute!),
          where,
        })
      : p.causeType === WagonLocationCause.DETACH
        ? t('Вагон участвует и в отцепке от маршрута {trip} {when}: вагон окажется {where}', {
            trip: p.causeTripRoute ? tripRouteRefDatedText(p.causeTripRoute) : '',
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
 * который стоит на месте, — одной строкой «Находится …, а нужен …». Занятость в другом маршруте рейса — одной строкой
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
  const trip = p.causeTripRoute ? tripRouteRefDatedText(p.causeTripRoute) : ''
  if (p.causeType === WagonLocationCause.ARRIVAL)
    return t('Окажется на станции {station}: {time} по плану туда прибывает маршрут {trip}', {
      station: station(p.station),
      time,
      trip,
    })
  if (p.causeType === WagonLocationCause.DETACH)
    return t('Окажется на станции {station}: на {time} запланирована отцепка от маршрута {trip}', {
      station: station(p.station),
      time,
      trip,
    })
  if (p.causeType === WagonLocationCause.TRANSFER)
    return p.fact
      ? t('Окажется {where}: передача {time} ожидает приёма', { where: wagonStandText(p), time })
      : t('Окажется {where}: на {time} запланирована передача', { where: wagonStandText(p), time })
  if (p.locationType === LocationType.TRIP)
    return p.causeDt
      ? t('Окажется в рейсе: сейчас едет по маршруту {trip}, по плану прибытие {time} на станцию {station}', {
          trip,
          time,
          station: station(p.causeStation),
        })
      : t('Окажется в рейсе: сейчас едет по маршруту {trip}', { trip })
  return ''
}

/**
 * Занятость вагона в другом маршруте рейса тремя частями: «На период рейса вагон будет занят в составе маршрута»,
 * маршрут рейса и «с 08.12 15:21 до 14.12 07:13». Маршрут рейса — отдельно, чтобы показать его ссылкой.
 */
export function wagonBusyParts(p: WagonProblem): {
  prefix: string
  head: string
  tripText: string | null
  tail: string
} {
  const prefix = t(
    p.fact ? 'На период рейса вагон занят в составе маршрута' : 'На период рейса вагон будет занят в составе маршрута',
  )
  const from = formatDateTime(p.dbeg)
  const tail = p.dend
    ? t('с {from} до {to}', { from, to: formatDateTime(p.dend) })
    : t('с {from}, отцепка не запланирована', { from })
  const tripText = p.tripRoute ? tripRouteRefDatedText(p.tripRoute) : null
  return { prefix, head: tripText ? `${prefix} ${tripText}` : prefix, tripText, tail }
}

/** Подробности неготовности без номера вагона — для ячейки в строке вагона. Справочники — как у wagonProblemText. */
export function wagonProblemDetail(p: WagonProblem): string {
  if (p.wagonProblemType === WagonProblemType.BUSY) {
    const { head, tail } = wagonBusyParts(p)
    return `${head} ${tail}`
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
