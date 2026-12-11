import { date } from 'quasar'
import { computed, ref, shallowRef } from 'vue'

import type { WagonProblemQuery } from '@/api/trains'
import type { CouplingWagon, TripCrew } from '@/api/trips'
import { coupleWagons, fetchCouplingWagons, fetchTripCrew } from '@/api/trips'
import { t } from '@/boot/i18n'
import type { Busy } from '@/shared/busy'
import type { ChoiceItem } from '@/shared/components/choice/choice'
import { LocationType } from '@/shared/constants/systemDicts'
import { TrainWagonChangeType } from '@/shared/constants/TrainWagonChange'
import { dictManager } from '@/shared/dict/DictManager'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import { isoDateTime } from '@/shared/format'
import { useWagonProblems } from '@/shared/trains/useWagonProblems'
import { attachNums, repeatedNum } from '@/shared/trains/wagonNums'
import { phraseText } from '@/shared/trains/phrase'
import { planProblemPhrase } from '@/shared/trains/wagonProblemText'
import { tripRefDatedText } from '@/shared/trips/tripRefText'
import { currentUser, loadCurrentUser } from '@/shared/user'
import { stationSection } from '@/shared/section'
import { placeText } from '@/shared/wagonPlace'

/** Позиция «в конец» в выборе позиции прицепки. */
export const SEQ_END = Number.MAX_SAFE_INTEGER

/**
 * Прицепка или отцепка в рейсе сразу, без плана (Ф-АКТ-01) — для экрана телефона: рейс,
 * промежуточные остановки, позиция прицепки, основания и примечания (приказ, причина), ответственные за вагоны,
 * список вагонов и оформление. Остановка по умолчанию — станция пользователя, если она среди промежуточных остановок.
 * Прицепка ставит вагоны подряд с выбранной позиции, вагоны с неё сдвигаются назад; отцепка сдвигает вагоны за
 * отцепленным вперёд. Ответственные — у каждого вагона свои (submitEach). Проверки — на сервере: вагоны
 * списка отмечаются любые. До сохранения — предупреждения, что будет мешать планам вагонов (problemRows, notesOf, warnText).
 */
export function useCoupling(tripId: number, attach: boolean, busy: Busy) {
  const type = attach ? TrainWagonChangeType.ATTACH : TrainWagonChangeType.DETACH
  const crew = shallowRef<TripCrew | null>(null)
  const wagons = shallowRef<CouplingWagon[]>([])
  // остановка маршрута — route_station.id: станция может встречаться в маршруте дважды
  const stop = ref<number | null>(null)
  const comment = ref('')
  // значение DatePicker и поля времени телефона; на сервер уходит с поясом
  const time = ref<string | null>(date.formatDate(new Date(), 'YYYY-MM-DDTHH:mm'))
  const selected = ref<string[]>([])
  // позиция первого прицепляемого вагона; SEQ_END — в конец
  const seq = ref<number>(SEQ_END)
  const error = ref<ShownError | null>(null)
  const running = ref(false)

  /** Промежуточные остановки маршрута: id — route_station.id, текст — станция. */
  const stops = computed(() => {
    const trip = crew.value?.trip
    if (!trip) return []
    return trip.routeStations
      .map((id, i) => ({ id, station: trip.stops[i]!, text: dictManager.getValue('Station', trip.stops[i]) }))
      .slice(1, -1)
  })

  /** Станция выбранной остановки — id справочника Station; не выбрана — null. */
  const station = computed(() => stops.value.find((s) => s.id === stop.value)?.station ?? null)

  /** Вагоны, которые едут в поезде рейса, по позиции: из них позиции прицепки. */
  const riding = computed(() => (crew.value?.wagons ?? []).filter((w) => w.riding).sort((a, b) => a.seq - b.seq))

  /** Позиции прицепки: «перед №3 — 12345» … «в конец»; №3 — номер в поезде. */
  const seqChoices = computed<ChoiceItem[]>(() => [
    ...riding.value.map((w, i) => ({
      id: i + 1,
      text: t('перед №{num} — {number}', { num: w.num, number: w.number }),
    })),
    { id: SEQ_END, text: t('в конец') },
  ])

  /** Номера, заданные пользователем, по id вагона. */
  const chosenNums = ref(new Map<number, number>())
  /** Номера прицепляемых вагонов по id: заданные и по порядку — по порядку списка, с выбранной позиции. */
  const nums = computed(() => {
    const ids = wagons.value.filter((w) => selected.value.includes(w.number)).map((w) => w.wagon)
    const chosen = new Map([...chosenNums.value].filter(([id]) => ids.includes(id)))
    const pos = Math.min(seq.value, riding.value.length + 1)
    return attachNums(
      riding.value.map((w) => w.num),
      ids,
      chosen,
      pos,
    )
  })
  /** Задать номер прицепляемого вагона; null — номер по порядку. */
  function setNum(wagon: number, num: number | null) {
    const next = new Map(chosenNums.value)
    if (num === null) next.delete(wagon)
    else next.set(wagon, num)
    chosenNums.value = next
  }
  /** Номер, занятый в поезде или заданный двум вагонам; таких нет — null. */
  const busyNum = () => repeatedNum([...riding.value.map((w) => w.num), ...nums.value.values()])

  const whereText = (w: CouplingWagon) =>
    w.locationType === LocationType.TRIP
      ? t('в поезде')
      : w.busy
        ? `${placeText(w.locationType, w.place)} • ${t('в поезде {train}', { train: w.busy.train.name })}${
            w.busy.trip ? `, ${t('рейс {trip}', { trip: tripRefDatedText(w.busy.trip) })}` : ''
          }`
        : w.available
          ? placeText(w.locationType, w.place)
          : `${placeText(w.locationType, w.place)} • ${t('сначала передача на станцию')}`

  /** Запрос предупреждений о прицепке или отцепке вагонов (id); остановка не выбрана — запрашивать нечего. */
  function problemQuery(ids: number[]): WagonProblemQuery | null {
    const train = crew.value?.trip.train
    if (!train || !stop.value || !station.value) return null
    const at = new Date(time.value ?? '')
    return {
      train: train.id,
      wagons: ids,
      changeType: type,
      fact: true,
      time: Number.isNaN(at.getTime()) ? null : isoDateTime(at),
      station: station.value,
      routeStation: stop.value,
      plan: null,
    }
  }

  // что будет мешать планам, если сохранить: отмеченные вагоны, а у прицепки — ещё каждый вагон списка
  const picked = useWagonProblems(() =>
    problemQuery(wagons.value.filter((w) => selected.value.includes(w.number)).map((w) => w.wagon)),
  )
  const listed = useWagonProblems(() => (attach ? problemQuery(wagons.value.map((w) => w.wagon)) : null))

  /** Предупреждения вагона списка прицепки фразами без номера. */
  const notesOf = (w: CouplingWagon) =>
    listed.rows.value.flatMap((row) =>
      row.problems.filter((p) => p.wagon.id === w.wagon).map((p) => planProblemPhrase(row, p)),
    )

  /** То же одной строкой простого текста, каждая фраза — с заглавной буквы; нет — пусто. */
  const warnText = (w: CouplingWagon) =>
    notesOf(w)
      .map((note) => phraseText(note))
      .map((text) => text.charAt(0).toUpperCase() + text.slice(1))
      .join(' ')

  async function loadWagons() {
    selected.value = []
    wagons.value = attach && !station.value ? [] : await fetchCouplingWagons(tripId, type, station.value)
  }

  /** Загрузить рейс и вагоны; ошибка — в error. */
  async function load() {
    error.value = null
    try {
      await busy.run(async () => {
        const [data, user] = await Promise.all([
          fetchTripCrew(tripId),
          loadCurrentUser(),
          dictManager.prepareDicts('Station', 'Depot', 'Yard', 'WagonType'),
        ])
        crew.value = data
        const own = currentUser.value?.section ?? user.section ?? null
        stop.value = stops.value.find((s) => own !== null && stationSection(s.station) === own)?.id ?? null
        await loadWagons()
      })
    } catch (e) {
      error.value = shownError(e)
    }
  }

  /** Сменить остановку (route_station.id): для прицепки список вагонов — станции остановки. */
  async function setStop(id: number | null) {
    stop.value = id
    if (!attach) return
    error.value = null
    try {
      await busy.run(loadWagons())
    } catch (e) {
      error.value = shownError(e)
    }
  }

  const chosen = computed(() => wagons.value.filter((w) => selected.value.includes(w.number)))
  /** Вагон стоит в депо или парке отстоя: прицепить нельзя, можно вернуть на станцию актом приёма-передачи. */
  const returnable = (w: CouplingWagon) =>
    attach && !w.busy && (w.locationType === LocationType.DEPOT || w.locationType === LocationType.YARD)

  /** Все отмеченные вагоны стоят в одном депо или парке отстоя: откуда вернуть их на станцию; иначе null. */
  const returnFrom = computed(() => {
    const first = chosen.value[0]
    if (!first || !station.value || !chosen.value.every(returnable)) return null
    if (chosen.value.some((w) => w.locationType !== first.locationType || w.place !== first.place)) return null
    return first.locationType === LocationType.DEPOT ? { depot: first.place } : { yard: first.place }
  })

  /**
   * Прицепить или отцепить с ответственными у каждого вагона своими: вагоны с одинаковыми ответственными — одним
   * запросом, группы — по порядку списка; при прицепке следующая группа встаёт за предыдущей. Пусто — ответственный не
   * назначен. Ошибка группы останавливает отправку: уже оформленные группы остаются оформленными.
   *
   * @param usrsOf ответственные вагона по номеру
   * @return true — оформлено всё
   */
  async function submitEach(usrsOf: (number: string) => number[]): Promise<boolean> {
    if (!stop.value) return false
    const list = wagons.value.filter((w) => selected.value.includes(w.number))
    const groups = new Map<string, { usrs: number[]; wagons: number[] }>()
    for (const w of list) {
      const usrs = [...usrsOf(w.number)].sort((a, b) => a - b)
      const key = usrs.join(',')
      if (!groups.has(key)) groups.set(key, { usrs, wagons: [] })
      groups.get(key)!.wagons.push(w.wagon)
    }
    error.value = null
    running.value = true
    // номера — до отправки: после первой группы выбор тот же, а состав на экране не перечитывается
    const numOf = nums.value
    try {
      let at = attach && seq.value <= riding.value.length ? seq.value : null
      for (const g of groups.values()) {
        await coupleWagons(tripId, {
          changeType: type,
          routeStation: stop.value,
          comment: comment.value,
          wagons: g.wagons,
          time: isoDateTime(new Date(time.value!)),
          seq: at,
          ...(attach ? { nums: g.wagons.map((id) => numOf.get(id)!) } : {}),
          responsibleUsrs: g.usrs,
        })
        if (at !== null) at += g.wagons.length
      }
      return true
    } catch (e) {
      error.value = shownError(e)
      return false
    } finally {
      running.value = false
    }
  }

  return {
    crew,
    wagons,
    stop,
    station,
    comment,
    time,
    selected,
    seq,
    seqChoices,
    nums,
    setNum,
    busyNum,
    error,
    running,
    problemRows: picked.rows,
    problemsError: computed(() => picked.error.value ?? listed.error.value),
    notesOf,
    warnText,
    stops,
    whereText,
    load,
    setStop,
    submitEach,
    returnable,
    returnFrom,
  }
}
