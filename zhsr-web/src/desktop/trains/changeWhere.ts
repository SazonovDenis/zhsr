import { date } from 'quasar'
import { computed, reactive, watch } from 'vue'

import type { TripComposition } from '@/api/composition'
import { t } from '@/boot/i18n'
import type { ChoiceItem } from '@/shared/components/choice/choice'
import { dictManager } from '@/shared/dict/DictManager'
import { formatDateTime, isoDateTime } from '@/shared/format'
import { currentComposition, expectedAt, lastFactDt } from '@/shared/trains/trainJournal'
import { tripRouteRefDatedText } from '@/shared/trips/tripRefText'
import type { AttachStop, ChangeChoice, StopGroup } from './attach'

const INPUT_FORMAT = 'YYYY-MM-DDTHH:mm'

/** Исходные значения полей при исправлении плана: время ISO, маршрут рейса, остановка, позиция, основания, вагон. */
export interface ChangeInitial {
  time: string
  tripRoute: number
  routeStation: number | null
  seq: number | null
  comment: string
  wagon: number
}

/** Плановое время по умолчанию: at — план вносится в любое время, и задним числом. */
function defaultPlanTime(at: string): Date {
  return new Date(at)
}

/**
 * Как и где прицепить или отцепить вагоны маршрута рейса — общее для окон «Прицепить вагоны», «Отцепить вагоны»,
 * порядка и нумерации. Место — всегда остановка маршрута рейса:
 * - факт, маршрут рейса в статусе «выполняется» — остановка в пути (после станции отправления);
 * - факт, маршрут рейса в статусе «план» — станция отправления;
 * - план — любая остановка маршрута рейса, кроме станции прибытия, и плановое время в периоде маршрута рейса; выбор
 *   остановки ставит время стоянки по расписанию.
 * Проверки времени (факт — не в будущем и не раньше последнего факта маршрута рейса; план — в периоде, и задним числом) —
 * в build(): окно показывает их ошибкой диалога.
 * Прицепка ставит вагоны на позицию: по составу на момент прицепки — текущему по факту или ожидаемому по плану.
 *
 * @param card        состав рейса: состав для выбора позиции, время последнего факта
 * @param groups      маршруты рейса с остановками (stopGroups)
 * @param tripRoute   маршрут рейса операции
 * @param factAllowed факт возможен
 * @param attach      прицепка: позиция
 * @param at          плановое время по умолчанию, ISO
 * @param plan        открыть сразу планом
 * @param initial     исправление плана: его время, маршрут рейса, остановка, позиция и основания; wagon — вагон плана:
 *                    в позициях прицепки его нет (он и есть прицепляемый)
 */
export function useChangeWhere(o: {
  card: TripComposition
  groups: StopGroup[]
  tripRoute: number | null
  factAllowed: boolean
  attach: boolean
  at: string
  plan?: boolean
  initial?: ChangeInitial | null
}) {
  const init = o.initial ?? null
  const group = o.groups.find((g) => g.tripRoute.id === (init?.tripRoute ?? o.tripRoute)) ?? null
  const live = group?.inProgress ? group : null
  // факт: в пути — на остановке после станции отправления, до отправления — на станции отправления
  const factStops: AttachStop[] = !group ? [] : group.inProgress ? group.stops.slice(1) : group.stops.slice(0, 1)
  const planStops: AttachStop[] = group?.stops ?? []
  const stopText = (s: AttachStop) => `${dictManager.getValue('Station', s.station)} • ${formatDateTime(s.time)}`
  const firstStop = planStops.find((s) => s.routeStation === init?.routeStation) ?? planStops[0] ?? null

  const state = reactive<{
    mode: string
    factStop: number | null
    /** остановка маршрута рейса плана (route_station.id) */
    stop: number | null
    factTime: string
    planTime: string | null
    /** позиция прицепки; больше числа вагонов — в конец */
    seq: number
    /** основания, примечания: приказ, причина */
    comment: string
  }>({
    mode: o.factAllowed && !o.plan ? 'fact' : 'plan',
    factStop: factStops.length > 0 ? 0 : null,
    stop: firstStop?.routeStation ?? null,
    factTime: date.formatDate(new Date(), INPUT_FORMAT),
    planTime: date.formatDate(init ? new Date(init.time) : defaultPlanTime(firstStop?.time ?? o.at), INPUT_FORMAT),
    seq: init?.seq ?? Number.MAX_SAFE_INTEGER,
    comment: init?.comment ?? '',
  })

  const modes = computed<ChoiceItem[]>(() => [
    { id: 'plan', text: 'Планом' },
    { id: 'fact', text: 'Фактом', disabled: !o.factAllowed },
  ])
  const choiceOf = (s: AttachStop) => ({
    text: stopText(s),
    data: { station: dictManager.getValue('Station', s.station), time: formatDateTime(s.time) },
  })
  const factStopChoices: ChoiceItem[] = factStops.map((s, i) => ({ id: i, ...choiceOf(s) }))
  // в списке станция слева, время стоянки справа (data)
  const stopChoices: ChoiceItem[] = planStops.map((s) => ({ id: s.routeStation, ...choiceOf(s) }))
  /** Маршрут рейса операции словами. */
  const tripRouteText = group ? tripRouteRefDatedText(group.tripRoute) : ''

  // смена остановки плана — время стоянки по расписанию
  watch(
    () => state.stop,
    (id) => {
      const s = planStops.find((x) => x.routeStation === id)
      if (s) state.planTime = date.formatDate(s.time, INPUT_FORMAT)
    },
  )

  /** Остановка выбранного места; null — не выбрана. */
  const stop = computed<AttachStop | null>(() => {
    if (state.mode === 'fact') return state.factStop === null ? null : (factStops[state.factStop] ?? null)
    return planStops.find((s) => s.routeStation === state.stop) ?? null
  })
  /** Станция прицепки или отцепки. */
  const targetStation = computed<number | null>(() => stop.value?.station ?? null)
  /**
   * Когда маршрут рейса на станции операции по расписанию, ISO: и на станции отправления; null — станция не выбрана.
   */
  const arrival = computed<string | null>(() => stop.value?.time ?? null)
  /** Момент прицепки или отцепки, ISO: от него считается занятость вагонов и состав. */
  const moment = computed<string>(() => {
    if (state.mode === 'fact') return isoDateTime(new Date(state.factTime))
    return state.planTime ? isoDateTime(new Date(state.planTime)) : o.at
  })
  /** Остановка маршрута рейса (route_station.id) выбранного места; null — не выбрана. */
  const routeStation = computed<number | null>(() => stop.value?.routeStation ?? null)
  /** Плановое время вне периода маршрута рейса. */
  const planOutside = computed(() => {
    const g = group
    if (state.mode !== 'plan' || !g || !state.planTime) return false
    const at = new Date(state.planTime).getTime()
    return at > new Date(g.to).getTime()
  })

  /** Состав маршрута рейса на момент: факт — текущий, план — ожидаемый. */
  const composition = computed(() => {
    if (!group) return []
    const id = group.tripRoute.id
    return (state.mode === 'fact' ? currentComposition(o.card, id) : expectedAt(o.card, id, moment.value)).filter(
      (m) => m.wagon.wagon !== init?.wagon,
    )
  })
  /** Позиции прицепки: «перед №3 — 12345» … «в конец»; №3 — номер в составе. */
  const seqChoices = computed<ChoiceItem[]>(() => [
    ...composition.value.map((w, i) => ({
      id: i + 1,
      text: t('перед №{num} — {number}', { num: w.state.num, number: w.wagon.number }),
    })),
    { id: Number.MAX_SAFE_INTEGER, text: t('в конец') },
  ])
  // позиция, которой нет в составе (сменили вид или время; у плана записана позиция за последним вагоном), — в конец
  watch(
    composition,
    (list) => {
      if (state.seq > list.length) state.seq = Number.MAX_SAFE_INTEGER
    },
    { immediate: true },
  )

  /** Выбор окна; не всё заполнено — текст ошибки. */
  function build(): ChangeChoice | string {
    const where = buildWhere()
    return typeof where === 'string' ? where : { ...where, comment: state.comment.trim() }
  }

  /** Место и время выбора без оснований; не всё заполнено — текст ошибки. */
  function buildWhere(): Omit<ChangeChoice, 'comment'> | string {
    if (!group) return t('Маршрут рейса выполнен или отменён: состав не меняется')
    const fact = state.mode === 'fact'
    const seq = o.attach && state.seq <= composition.value.length ? state.seq : null
    if (!stop.value) return t('Выберите станцию маршрута рейса')
    if (fact) {
      const at = new Date(state.factTime).getTime()
      if (at > Date.now()) return t('Время не может быть в будущем')
      const last = lastFactDt(o.card, group.tripRoute.id)
      if (last && at < new Date(last).getTime()) return t('Время не раньше {time}', { time: formatDateTime(last) })
      return { fact, time: moment.value, routeStation: stop.value.routeStation, seq }
    }
    if (!state.planTime) return t('Укажите плановое время')
    if (planOutside.value) {
      const to = formatDateTime(group.to)
      return o.attach
        ? t('Плановое время прицепки должно быть не позже прибытия маршрута рейса: {to}', { to })
        : t('Плановое время отцепки должно быть не позже прибытия маршрута рейса: {to}', { to })
    }
    return { fact, time: moment.value, routeStation: stop.value.routeStation, seq }
  }

  return reactive({
    state,
    live,
    attach: o.attach,
    modes,
    factStopChoices,
    stopChoices,
    tripRouteText,
    seqChoices,
    targetStation,
    routeStation,
    arrival,
    moment,
    build,
  })
}

export type ChangeWhere = ReturnType<typeof useChangeWhere>
