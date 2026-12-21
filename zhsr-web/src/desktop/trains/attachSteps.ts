import type { AttachDetach, AttachStep } from '@/api/composition'
import type { TimelineCandidate } from '@/api/timeline'
import { TimelineCause } from '@/api/timeline'
import type { WagonRow } from '@/api/wagons'
import { LocationType } from '@/shared/constants/systemDicts'
import { dictManager } from '@/shared/dict/DictManager'
import { t } from '@/boot/i18n'
import { formatDateTime } from '@/shared/format'
import { stationSection } from '@/shared/section'
import type { Phrase } from '@/shared/trains/phrase'
import { tripRouteRefDatedText } from '@/shared/trips/tripRefText'

/**
 * Операции пакетной прицепки одного вагона: окно «Прицепить вагоны» составляет их само, по данным списка, и отправляет
 * на сервер вместе с прицепкой (POST /trip-routes/{id}/attach), сервер выполняет всё одной транзакцией.
 *
 * Формирующие операции перед прицепкой:
 * - вагон в составе другого маршрута рейса, который проходит станцию прицепки, — отцепка от него
 *   (данные — GET /trip-routes/{id}/attach-detaches); планом и фактом; на другой станции участка планом — ещё передача
 *   со станции отцепки;
 * - вагон в депо или парке отстоя участка станции прицепки — план передачи на станцию тем же временем, что и прицепка.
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
  /** есть формирующая операция без времени: её нельзя сделать во время прицепки — время задаёт пользователь */
  unset: boolean
}

/** Формирующая операция вагона, время которой задаёт пользователь. */
export interface StepTime {
  /** ключ операции у вагона: 'detach' или 'transfer' */
  key: StepKey
  /** что за операция словами, без времени */
  label: Phrase
  /** время, ISO: заданное пользователем или время прицепки; null — не задано и временем прицепки быть не может */
  time: string | null
}

export type StepKey = 'detach' | 'transfer'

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
 * undefined); times — время формирующих операций, заданное пользователем (нет — undefined).
 *
 * Время формирующей операции окно не придумывает: она делается во время прицепки, если это возможно (отцепка планом —
 * если время прицепки в стоянке того маршрута рейса на станции по расписанию; передача; отцепка фактом), иначе
 * пользователь задаёт его сам, а пока не задал — блокер «Нужны предварительные шаги». Отметка выполнения записанного
 * плана отцепки — время плана, не меняется.
 */
export function attachPlanOf(
  row: WagonRow,
  ctx: AttachContext,
  detach: AttachDetach | undefined,
  times?: ReadonlyMap<StepKey, string>,
  onEdit?: () => void,
): AttachPlan {
  const steps: AttachStep[] = []
  const lines: Phrase[] = []
  const needs: string[] = []
  const candidates: TimelineCandidate[] = []
  const editable: StepTime[] = []
  let unset = false
  const station: Phrase = { bold: dictManager.getValue('Station', ctx.station) }
  const loc = row.locationAt ?? null

  if (detach) {
    const where: Phrase = { bold: dictManager.getValue('Station', detach.station) }
    // факт с ожидающим планом отцепки — отметка его выполнения: время и станция плана, не меняются
    const mark = ctx.fact && detach.plan !== null
    // отцепка во время прицепки: фактом — всегда; планом — если прицепка в стоянке того маршрута рейса на станции
    // по расписанию или тот поезд по расписанию на станции позже прицепки не больше чем на 10 минут
    const lateMin = !ctx.fact && detach.late ? (Date.parse(detach.dt) - Date.parse(ctx.moment)) / 60_000 : 0
    const atAttach =
      ctx.fact ||
      (detach.late && lateMin <= LATE_TOLERANCE_MIN) ||
      (detach.stopFrom !== null &&
        detach.stopTo !== null &&
        Date.parse(detach.stopFrom) <= Date.parse(ctx.moment) &&
        Date.parse(ctx.moment) <= Date.parse(detach.stopTo))
    const own = mark ? undefined : times?.get('detach')
    const dt = mark ? detach.dt : (own ?? (atAttach ? ctx.moment : null))
    const label: Phrase = {
      key: 'отцепка от {trip} на станции {station}',
      params: { trip: tripLink(detach.tripRoute), station: where },
    }
    needs.push(mark ? 'Нужна отметка отцепки' : 'Нужна отцепка')
    if (!mark) editable.push({ key: 'detach', label, time: dt })
    // шаг уходит на сервер и без времени: сервер ответит, что время не задано
    steps.push({
      cause: TimelineCause.DETACH,
      dt: ctx.fact && !mark && own === undefined ? null : dt,
      tripRoute: detach.tripRoute.id,
      routeStation: detach.routeStation,
      fromDepot: null,
      fromYard: null,
      fromStation: null,
    })
    if (dt === null) {
      // отцепку нельзя сделать во время прицепки, а время пользователь ещё не задал
      unset = true
      // шаг — в панели шагов без времени; у отмеченного вагона — ссылка «Указать время»
      lines.push(
        onEdit
          ? {
              key: '{step}. {link}',
              params: { step: label, link: { action: onEdit, text: t('Указать время') } },
            }
          : label,
      )
    } else {
      // отцепка на другой станции участка — с причиной: тот маршрут не проходит станцию прицепки
      const elsewhere = ctx.station !== null && detach.station !== ctx.station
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
          time: !mark && onEdit ? { action: onEdit, text: formatDateTime(dt) } : { bold: formatDateTime(dt) },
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
      // отцепка на другой станции участка — со станции отцепки на станцию прицепки нужна передача: планом — шаг во
      // время прицепки; фактом её оформляют отдельно (сервер — блокер)
      if (ctx.station !== null && detach.station !== ctx.station) {
        needs.push('Нужна передача')
        if (ctx.fact)
          lines.push({ key: 'передача со станции {from} на станцию {station}', params: { from: where, station } })
        else {
          steps.push({
            cause: TimelineCause.TRANSFER,
            dt: ctx.moment,
            tripRoute: null,
            routeStation: null,
            fromDepot: null,
            fromYard: null,
            fromStation: detach.station,
          })
          lines.push({
            key: 'передача со станции {from} на станцию {station} в {time}: вагон отцеплен на другой станции участка',
            params: { from: where, station, time: { bold: formatDateTime(ctx.moment) } },
          })
          candidates.push({
            cause: TimelineCause.TRANSFER,
            dt: ctx.moment,
            fromStation: detach.station,
            toStation: ctx.station,
          })
        }
      }
    }
  } else if (loc && (loc.locationType === LocationType.DEPOT || loc.locationType === LocationType.YARD)) {
    const dict = loc.locationType === LocationType.DEPOT ? 'Depot' : 'Yard'
    const section = placeSection(dict, loc.place)
    const place: Phrase = { bold: dictManager.getValue(dict, loc.place) }
    if (ctx.station !== null && section !== null && section === stationSection(ctx.station)) {
      needs.push('Нужна передача')
      if (ctx.fact)
        // передача из депо или парка отстоя — предварительный шаг; фактом её оформляют отдельно (сервер — блокер)
        lines.push({ key: 'передача из {place} на станцию {station}', params: { place, station } })
      else {
        const fromDepot = dict === 'Depot' ? loc.place : null
        const fromYard = dict === 'Yard' ? loc.place : null
        // передача — во время прицепки или во время, заданное пользователем
        const dt = times?.get('transfer') ?? ctx.moment
        steps.push({
          cause: TimelineCause.TRANSFER,
          dt,
          tripRoute: null,
          routeStation: null,
          fromDepot,
          fromYard,
          fromStation: null,
        })
        editable.push({
          key: 'transfer',
          label: { key: 'передача из {place} на станцию {station}', params: { place, station } },
          time: dt,
        })
        lines.push({
          key: 'передача из {place} на станцию {station} в {time}',
          params: {
            place,
            station,
            time: onEdit ? { action: onEdit, text: formatDateTime(dt) } : { bold: formatDateTime(dt) },
          },
        })
        candidates.push({ cause: TimelineCause.TRANSFER, dt, fromDepot, fromYard, toStation: ctx.station })
      }
    }
  }

  if (ctx.station !== null)
    candidates.push({ cause: TimelineCause.ATTACH, dt: ctx.moment, tripRoute: ctx.tripRoute, station: ctx.station })
  return { steps, lines, needs, candidates, editable, unset }
}
