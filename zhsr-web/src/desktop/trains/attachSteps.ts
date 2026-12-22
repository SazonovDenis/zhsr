import type { AttachDetach, AttachStep } from '@/api/composition'
import type { TimelineCandidate } from '@/api/timeline'
import { TimelineCause } from '@/api/timeline'
import type { TransferPlace } from '@/api/transfers'
import type { WagonRow } from '@/api/wagons'
import { LocationType } from '@/shared/constants/systemDicts'
import { dictManager } from '@/shared/dict/DictManager'
import { t } from '@/boot/i18n'
import { formatDateTime, isoDateTime } from '@/shared/format'
import { stationSection } from '@/shared/section'
import type { Phrase } from '@/shared/trains/phrase'
import { tripRouteRefDatedText } from '@/shared/trips/tripRefText'
import type { TransferStepValue } from '../acts/transferStep'

/**
 * Операции пакетной прицепки одного вагона: окно «Прицепить вагоны» составляет их само, по данным списка, и отправляет
 * на сервер вместе с прицепкой (POST /trip-routes/{id}/attach), сервер выполняет всё одной транзакцией.
 *
 * Формирующие операции перед прицепкой:
 * - вагон в составе другого маршрута рейса, который проходит станцию прицепки, — отцепка от него
 *   (данные — GET /trip-routes/{id}/attach-detaches); планом и фактом; на другой станции участка — ещё передача со
 *   станции отцепки;
 * - вагон в депо или парке отстоя участка станции прицепки — передача на станцию: планом — во время, которое задаёт
 *   пользователь; фактом — с данными акта, которые пользователь вводит в окне передачи (TransferStepDialog).
 *
 * Проверок здесь нет: блокеры и предупреждения считает сервер по тем же операциям (POST /trip-routes/{id}/attach-problems,
 * AttachBatchService.check) — теми же правилами он отклоняет сохранение. Здесь только состав операций и их описание.
 */

/** Расхождение времени по расписанию с временем прицепки, мин, которое не считается опозданием. */
const LATE_TOLERANCE_MIN = 10

/** Условия прицепки окна: вид, станция, момент, маршрут рейса. */
export interface AttachContext {
  fact: boolean
  /** станция прицепки; null — остановка не выбрана */
  station: number | null
  /** время прицепки, ISO */
  moment: string
  /** маршрут рейса прицепки */
  tripRoute: number
}

/** Операции вагона: формирующие и прицепка. */
export interface AttachPlan {
  /** формирующие операции по порядку — в тело прицепки */
  steps: AttachStep[]
  /** предварительные шаги словами по порядку, без самой прицепки: в панели проблем вагона */
  lines: Phrase[]
  /** предварительные шаги коротко, по порядку («Нужна отцепка», «Нужна передача»): в колонке «Номер в поезде» */
  needs: string[]
  /** операции на таймлайне: формирующие и прицепка */
  candidates: TimelineCandidate[]
  /** формирующие операции, время которых пользователь задаёт сам («Указать время»); нет — пусто */
  editable: StepTime[]
  /** передача фактом, которую оформляет пользователь: откуда, куда и время по умолчанию; не нужна — null */
  transfer: { from: TransferPlace; to: TransferPlace; dt: string } | null
}

/** Формирующая операция вагона, время которой задаёт пользователь. */
export interface StepTime {
  /** ключ операции у вагона: 'detach' или 'transfer' */
  key: StepKey
  /** что за операция словами, без времени */
  label: Phrase
  /** время, ISO: заданное пользователем или время прицепки; null — не задано и временем прицепки быть не может */
  time: string | null
  /** не раньше этого времени, ISO: отцепка, после которой идёт передача; null — ограничения нет */
  min: string | null
  /** не позже этого времени, ISO: передача, которую готовит отцепка; null — не позже прицепки */
  max: string | null
}

export type StepKey = 'detach' | 'transfer'

/** Время на минуту раньше, ISO: формирующая операция — перед операцией, которую готовит. */
export function minuteBefore(time: string): string {
  return isoDateTime(new Date(Date.parse(time) - 60_000))
}

/** Пустое расположение: заполняется одно поле. */
const NOWHERE: TransferPlace = { station: null, depot: null, yard: null }

/** Маршрут рейса во фразе — выделен, без ссылки; с плановым отправлением — другой рейс того же маршрута отличим. */
function tripLink(tripRoute: AttachDetach['tripRoute']): Phrase {
  return { bold: tripRouteRefDatedText(tripRoute) }
}

/** Участок депо или парка отстоя (Depot.section, Yard.section); нет — null. */
function placeSection(dict: 'Depot' | 'Yard', id: number): number | null {
  return (dictManager.getRec(dict, id)?.section as number | null | undefined) ?? null
}

/**
 * Операции вагона row по условиям ctx; detach — где вагон пришлось бы отцепить от другого маршрута рейса (нет —
 * undefined); times — время формирующих операций, заданное пользователем (нет — undefined); act — передача фактом,
 * оформленная пользователем; onEdit — исправить операцию (нельзя — нет: шаги без ссылок).
 *
 * planned — записанный план этой прицепки, который отметит прицепка фактом; нет — null.
 *
 * Время формирующей операции — на минуту раньше операции, которую она готовит (minuteBefore), по цепочке: отцепка,
 * передача, прицепка. Окно ставит его само, если операция возможна ко времени прицепки (отцепка планом —
 * если время прицепки в стоянке того маршрута рейса на станции по расписанию; отцепка фактом), иначе
 * пользователь задаёт его сам (в том числе время любой передачи планом), а пока не задал — блокер «Нужны предварительные шаги». Отметка выполнения записанного
 * плана отцепки — время плана, не меняется.
 */
export function attachPlanOf(
  row: WagonRow,
  ctx: AttachContext,
  detach: AttachDetach | undefined,
  planned: number | null,
  times?: ReadonlyMap<StepKey, string>,
  act?: TransferStepValue,
  onEdit?: (key: StepKey) => void,
): AttachPlan {
  const steps: AttachStep[] = []
  const lines: Phrase[] = []
  const needs: string[] = []
  const candidates: TimelineCandidate[] = []
  const editable: StepTime[] = []
  let transfer: AttachPlan['transfer'] = null
  const station: Phrase = { bold: dictManager.getValue('Station', ctx.station) }
  const loc = row.locationAt ?? null
  // депо или парк отстоя участка станции прицепки, где стоит вагон; иначе — null
  const placeDict =
    loc?.locationType === LocationType.DEPOT ? 'Depot' : loc?.locationType === LocationType.YARD ? 'Yard' : null
  const section = loc && placeDict ? placeSection(placeDict, loc.place) : null
  const inSection = ctx.station !== null && section !== null && section === stationSection(ctx.station)

  // передача — на минуту раньше прицепки, но не раньше отмечаемого плана отцепки: его время не меняется
  const beforeAttach = minuteBefore(ctx.moment)
  const transferDt =
    ctx.fact && detach && detach.plan !== null && Date.parse(detach.dt) > Date.parse(beforeAttach)
      ? detach.dt
      : beforeAttach

  /** Передача фактом из from: данные акта вводит пользователь; label — без времени, from и station — подстановки. */
  function factTransfer(from: TransferPlace, label: Phrase) {
    needs.push('Нужна передача')
    transfer = { from, to: { ...NOWHERE, station: ctx.station }, dt: transferDt }
    // шаг уходит на сервер и неоформленным: сервер ответит, что данных не хватает или что вагон принять нельзя
    steps.push({
      cause: TimelineCause.TRANSFER,
      dt: act?.dt ?? null,
      tripRoute: null,
      routeStation: null,
      fromDepot: from.depot,
      fromYard: from.yard,
      fromStation: from.station,
      transfer: act
        ? {
            withProperty: act.withProperty,
            transferredByUsr: act.transferredByUsr,
            receivedByUsr: act.receivedByUsr,
            comment: act.comment,
            responsibleUsrs: act.responsibleUsrs,
          }
        : null,
    })
    if (!act) {
      lines.push(
        onEdit
          ? {
              key: '{step}. {link}',
              params: { step: label, link: { action: () => onEdit('transfer'), text: t('Оформить передачу') } },
            }
          : label,
      )
      return
    }
    // на таймлайне — только оформленная пользователем передача
    candidates.push({
      cause: TimelineCause.TRANSFER,
      dt: act.dt,
      fromStation: from.station,
      fromDepot: from.depot,
      fromYard: from.yard,
      toStation: ctx.station,
    })
    const time = formatDateTime(act.dt)
    lines.push({
      key: act.withProperty
        ? '{step} в {time}, с имуществом; сдал: {giver}, принял: {receiver}'
        : '{step} в {time}, без имущества; сдал: {giver}, принял: {receiver}',
      params: {
        step: label,
        time: onEdit ? { action: () => onEdit('transfer'), text: time } : { bold: time },
        giver: { bold: act.giver },
        receiver: { bold: act.receiver },
      },
    })
  }
  /** Передача фактом из депо или парка отстоя, где стоит вагон. */
  function factTransferFromPlace() {
    factTransfer(
      { ...NOWHERE, ...(placeDict === 'Depot' ? { depot: loc!.place } : { yard: loc!.place }) },
      {
        key: 'передача из {place} на станцию {station}',
        params: { place: { bold: dictManager.getValue(placeDict!, loc!.place) }, station },
      },
    )
  }

  /**
   * Передача планом из from на станцию прицепки: время задаёт пользователь; пока не задал — шаг уходит на сервер без
   * времени, и сервер отвечает, что время не задано. label — без времени, timed — со временем.
   */
  function planTransfer(from: TransferPlace, label: Phrase, timed: (time: Phrase) => Phrase) {
    const dt = times?.get('transfer') ?? null
    needs.push('Нужна передача')
    // не раньше отцепки, время которой задал пользователь: заданная Системой сама встаёт перед передачей
    editable.push({ key: 'transfer', label, time: dt, min: (detach && times?.get('detach')) ?? null, max: null })
    steps.push({
      cause: TimelineCause.TRANSFER,
      dt,
      tripRoute: null,
      routeStation: null,
      fromDepot: from.depot,
      fromYard: from.yard,
      fromStation: from.station,
    })
    if (dt === null) {
      // у отмеченного вагона — ссылка «Указать время»
      lines.push(
        onEdit
          ? {
              key: '{step}. {link}',
              params: { step: label, link: { action: () => onEdit('transfer'), text: t('Указать время') } },
            }
          : label,
      )
      return
    }
    lines.push(
      timed(onEdit ? { action: () => onEdit('transfer'), text: formatDateTime(dt) } : { bold: formatDateTime(dt) }),
    )
    candidates.push({
      cause: TimelineCause.TRANSFER,
      dt,
      fromStation: from.station,
      fromDepot: from.depot,
      fromYard: from.yard,
      toStation: ctx.station,
    })
  }

  if (detach) {
    const where: Phrase = { bold: dictManager.getValue('Station', detach.station) }
    // факт с ожидающим планом отцепки — отметка его выполнения: время и станция плана, не меняются
    const mark = ctx.fact && detach.plan !== null
    // отцепка на другой станции участка: нужна ещё передача, и отцепка готовит её, а не прицепку
    const elsewhere = ctx.station !== null && detach.station !== ctx.station
    const ownTransfer = !ctx.fact && elsewhere ? (times?.get('transfer') ?? null) : null
    const before = ownTransfer ?? ctx.moment
    // отцепка возможна ко времени прицепки (заданной пользователем передачи): фактом — всегда; планом — если это время в
    // стоянке того маршрута рейса на станции по расписанию или тот поезд по расписанию на станции позже него не больше
    // чем на 10 минут
    const lateMin = !ctx.fact && detach.late ? (Date.parse(detach.dt) - Date.parse(before)) / 60_000 : 0
    const atAttach =
      ctx.fact ||
      (detach.late && lateMin <= LATE_TOLERANCE_MIN) ||
      (detach.stopFrom !== null &&
        detach.stopTo !== null &&
        Date.parse(detach.stopFrom) <= Date.parse(before) &&
        Date.parse(before) <= Date.parse(detach.stopTo))
    // отцепка — на минуту раньше следующей операции: передачи, если она нужна, иначе прицепки
    const next = elsewhere || (ctx.fact && inSection) ? ((ctx.fact ? act?.dt : ownTransfer) ?? transferDt) : ctx.moment
    const own = mark ? undefined : times?.get('detach')
    const dt = mark ? detach.dt : (own ?? (atAttach ? minuteBefore(next) : null))
    const label: Phrase = {
      key: 'отцепка от {trip} на станции {station}',
      params: { trip: tripLink(detach.tripRoute), station: where },
    }
    needs.push(mark ? 'Нужна отметка отцепки' : 'Нужна отцепка')
    if (!mark) editable.push({ key: 'detach', label, time: dt, min: null, max: ownTransfer })
    // шаг уходит на сервер и без времени: сервер ответит, что время не задано
    steps.push({
      cause: TimelineCause.DETACH,
      dt,
      tripRoute: detach.tripRoute.id,
      routeStation: detach.routeStation,
      fromDepot: null,
      fromYard: null,
      fromStation: null,
    })
    if (dt === null) {
      // отцепку нельзя сделать во время прицепки, а время пользователь ещё не задал
      // шаг — в панели шагов без времени; у отмеченного вагона — ссылка «Указать время»
      lines.push(
        onEdit
          ? {
              key: '{step}. {link}',
              params: { step: label, link: { action: () => onEdit('detach'), text: t('Указать время') } },
            }
          : label,
      )
    } else {
      // отцепка на другой станции участка — с причиной: тот маршрут не проходит станцию прицепки
      lines.push({
        key: mark
          ? 'отметка о выполнении отцепки от {trip} на станции {station} в {time}'
          : elsewhere
            ? 'отцепка от {trip} на станции {station} в {time} — маршрут не проходит станцию {attach} (обе станции на одном участке)'
            : 'отцепка от {trip} на станции {station} в {time}',
        // время шага, которое задаёт пользователь, — ссылкой: открывает выбор времени
        params: {
          trip: tripLink(detach.tripRoute),
          station: where,
          time:
            !mark && onEdit
              ? { action: () => onEdit('detach'), text: formatDateTime(dt) }
              : { bold: formatDateTime(dt) },
          attach: station,
        },
      })
      // отметка выполняет уже показанный план отцепки — своей операции на таймлайне у неё нет: помечается сам план
      candidates.push({
        cause: TimelineCause.DETACH,
        dt,
        tripRoute: detach.tripRoute.id,
        station: detach.station,
        markPlan: mark ? detach.plan : null,
      })
    }
    // отцепка до отправления вагон не перемещает: он остаётся в депо или парке отстоя, где стоял. Отцепка на другой
    // станции участка — нужна передача со станции отцепки: планом — во время, которое задаёт пользователь, фактом —
    // оформляет пользователь. Шаг нужен и пока время отцепки не задано
    if (ctx.fact && inSection) factTransferFromPlace()
    else if (elsewhere) {
      const from: TransferPlace = { ...NOWHERE, station: detach.station }
      const label: Phrase = {
        key: 'передача со станции {from} на станцию {station}',
        params: { from: where, station },
      }
      if (ctx.fact) factTransfer(from, label)
      else
        planTransfer(from, label, (time) => ({
          key: 'передача со станции {from} на станцию {station} в {time}: вагон отцеплен на другой станции участка',
          params: { from: where, station, time },
        }))
    }
  } else if (loc && placeDict && inSection) {
    const dict = placeDict
    const place: Phrase = { bold: dictManager.getValue(dict, loc.place) }
    if (ctx.fact) factTransferFromPlace()
    else {
      const label: Phrase = { key: 'передача из {place} на станцию {station}', params: { place, station } }
      planTransfer(
        { ...NOWHERE, ...(dict === 'Depot' ? { depot: loc.place } : { yard: loc.place }) },
        label,
        (time) => ({
          key: 'передача из {place} на станцию {station} в {time}',
          params: { place, station, time },
        }),
      )
    }
  }

  if (ctx.station !== null)
    candidates.push({
      cause: TimelineCause.ATTACH,
      dt: ctx.moment,
      tripRoute: ctx.tripRoute,
      station: ctx.station,
      // прицепка фактом отметит записанный план: на таймлайне — этот план, а не новая операция
      markPlan: planned,
    })
  return { steps, lines, needs, candidates, editable, transfer }
}
