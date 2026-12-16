import type { CheckListShortage } from '@/api/checks'
import type { TrainWagon, WagonProblem } from '@/api/trains'
import { t } from '@/boot/i18n'
import { textOf } from '@/shared/checks/texts'
import { ReadinessLevel } from '@/shared/constants/ReadinessLevel'
import { WagonProblemType } from '@/shared/constants/WagonProblemType'
import { formatDateTime } from '@/shared/format'
import { openRequestsText } from '@/shared/requests/openRequests'
import { chipType, wagonBusyParts, wagonProblemLines } from '@/shared/trains/wagonProblemText'
import { PROBLEM_ICONS, ReadinessIcon, ReadinessSvg } from '@/shared/trips/readinessIcons'
import type { WagonNorm } from '@/shared/trips/crewNorm'
import { problemsText } from '@/shared/trips/crewNorm'
import type { ReadinessEntry, ReadinessLink, ReadyItem, WagonReadiness } from './tripMoment'

const PROBLEM_TITLES: Record<number, string> = {
  [WagonProblemType.SECTION]: 'В другом участке',
  [WagonProblemType.STATION]: 'На другой станции',
  [WagonProblemType.YARD]: 'Нужна передача на станцию',
  [WagonProblemType.BUSY]: 'В другом поезде',
  [WagonProblemType.TAKEN]: 'Вагон занят',
}

/** Вагон состава для расчёта готовности: состояние на момент состава не нужно. */
export type ReadinessWagon = Omit<TrainWagon, 'wagonStatusType' | 'dbegStatus'>

/** Откуда берутся пункты готовности вагона состава — даёт TrainMomentView. */
export interface ReadinessSource {
  /** невыполненные к отправке планы вагона на отправлении отправленного рейса */
  departure: (wagon: number) => ReadinessEntry[]
  transfer: {
    /** вагон на месте к отправлению: проверка расположения проведена и неготовностей нет */
    inPlace: (w: ReadinessWagon) => boolean
    problems: (w: ReadinessWagon) => WagonProblem[]
    /** почему передачу не оформить; пусто — можно */
    reason: (w: ReadinessWagon) => string
    open: (w: ReadinessWagon) => void
  }
  conductors: {
    /** уровень невыполненной нормы: без единого проводника в бригаде — рейс отправиться не может (ReadinessLevel) */
    level: () => number
    /** норма проводников вагона; undefined — вагона нет в составе или рейс ещё грузится */
    norm: (w: ReadinessWagon) => WagonNorm | undefined
    /** почему ответственных не назначить; пусто — можно */
    reason: () => string
    assign: (w: ReadinessWagon) => void
    /** посмотреть ответственных за вагон и остальную бригаду — когда назначить нельзя */
    view: (w: ReadinessWagon) => void
  }
  busy: {
    /** почему прицепить вагон к этому поезду нельзя; пусто — можно */
    reason: () => string
    /** открыть прицепку вагонов этого поезда с введённым номером вагона */
    attach: (w: ReadinessWagon) => void
    /** открыть поезд, в котором занят вагон (с его рейсом, если есть), с выделенным вагоном */
    openTrip: (train: number, trip: number | null, wagon: number) => void
  }
  equip: {
    /** последние описи вагона по шаблонам; пустой список — опись не проводилась; null — ещё не загружены */
    lists: (wagon: number) => CheckListShortage[] | null
    open: (list: CheckListShortage, number: string) => void
    /** почему опись не провести; пусто — можно */
    createReason: () => string
    create: (w: ReadinessWagon) => void
  }
  requests: {
    /** незакрытые заявки вагона; null — ещё не загружены */
    counts: (wagon: number) => { open: number; critical: number } | null
    /** открыть список заявок вагона: незакрытые или только критические */
    open: (w: ReadinessWagon, critical: boolean) => void
  }
}

/** Строки занятости в другом поезде: с рейсом — до ссылки на рейс (остальное выводят ссылки), без рейса — целиком. */
function busyLines(p: WagonProblem): string[] {
  const { prefix, head, tripText } = wagonBusyParts(p)
  // с рейсом — до ссылки на рейс; без рейса — до ссылки на поезд
  return [tripText ? t('{head}, рейс', { head }) : prefix]
}

/**
 * Пункты готовности вагона состава: неготовности с пояснениями и действиями и выполненные пункты; без неготовностей —
 * один пункт «Вагон готов». У вагона вне состава
 * (ghost) есть только невыполненные к отправке планы.
 */
export function wagonReadiness(row: ReadinessWagon & { ghost: boolean }, source: ReadinessSource): WagonReadiness {
  const { transfer, conductors, equip, requests, busy } = source
  const entries: ReadinessEntry[] = [...source.departure(row.wagon)]
  const ready: ReadyItem[] = []
  const links: ReadinessLink[] = []
  if (row.ghost) return { entries, ready, links, nav: [] }

  for (const p of transfer.problems(row)) {
    const reason = transfer.reason(row)
    entries.push({
      level: p.readinessLevel,
      title: t(PROBLEM_TITLES[chipType(p)]!),
      icon: PROBLEM_ICONS[chipType(p)],
      lines: p.wagonProblemType === WagonProblemType.BUSY ? busyLines(p) : wagonProblemLines(p),
      links:
        p.wagonProblemType === WagonProblemType.YARD || p.wagonProblemType === WagonProblemType.STATION
          ? [{ text: 'Оформить передачу', disabled: !!reason, title: reason, run: () => transfer.open(row) }]
          : p.wagonProblemType === WagonProblemType.BUSY
            ? [
                // рейс другого поезда: ссылка — только номер рейса, за ней остальное название и срок занятости; рейса
                // нет — ссылка на поезд с выделенным вагоном: из него вагон можно отцепить
                ...(p.trip
                  ? [
                      {
                        text: p.trip.trainNumber,
                        suffix: `${wagonBusyParts(p).tripText!.slice(p.trip.trainNumber.length)} ${wagonBusyParts(p).tail}`,
                        run: () => busy.openTrip(p.train!.id, p.trip!.id, row.wagon),
                      },
                    ]
                  : [
                      {
                        text: p.train!.name,
                        suffix: wagonBusyParts(p).tail,
                        run: () => busy.openTrip(p.train!.id, null, row.wagon),
                      },
                    ]),
                { text: 'Прицепить', disabled: !!busy.reason(), title: busy.reason(), run: () => busy.attach(row) },
              ]
            : [],
    })
  }
  if (transfer.inPlace(row)) ready.push({ text: t('Вагон на станции'), svg: ReadinessSvg.WAGONS })

  const norm = conductors.norm(row)
  if (norm?.issues.length) {
    const reason = conductors.reason()
    // плашка называет нехватку у вагона: сколько проводников и старших не хватает; нарушения проводников — строками
    entries.push({
      level: conductors.level(),
      title: norm.wagonIssues.length ? problemsText(norm.wagonIssues) : t('Проводники не по норме'),
      svg: ReadinessSvg.CONDUCTORS,
      lines: norm.issues.filter((x) => !norm.wagonIssues.includes(x)),
      links: [
        reason
          ? { text: 'Просмотреть', title: reason, run: () => conductors.view(row) }
          : { text: 'Назначить', run: () => conductors.assign(row) },
      ],
    })
  }
  // у нарушенной нормы ссылка — в самой неготовности; иначе ответственных меняют отдельной ссылкой у любого вагона
  if (!norm?.issues.length) {
    const reason = conductors.reason()
    // у вагона есть проводники и неготовности нет — зелёная плашка перед ссылкой
    const chip = norm?.conductors.length ? { chip: t('Ответственные назначены') } : {}
    links.push(
      reason
        ? { text: 'Просмотреть', title: reason, run: () => conductors.view(row), ...chip }
        : { text: 'Переназначить', run: () => conductors.assign(row), ...chip },
    )
  }
  // норма требуется только пассажирскому вагону
  if (norm?.passenger && norm.ok) ready.push({ text: t('Проводники по норме'), svg: ReadinessSvg.CONDUCTORS })

  // незакрытые заявки: плашка с числами, в панели — ссылки в список заявок; заявки ещё не загружены — пункта нет
  const open = requests.counts(row.wagon)
  if (open?.open) {
    entries.push({
      level: ReadinessLevel.PROBLEM,
      title: openRequestsText(open.open, open.critical),
      svg: ReadinessSvg.REQUESTS,
      panelTitle: t('Не закрыто:'),
      linkJoin: t('из них'),
      lines: [],
      links: [
        { text: t('{n} заявок', open.open), run: () => requests.open(row, false) },
        ...(open.critical ? [{ text: t('{n} критических', open.critical), run: () => requests.open(row, true) }] : []),
      ],
    })
  } else if (open) ready.push({ text: openRequestsText(0, 0), svg: ReadinessSvg.REQUESTS })
  // описи ещё не загружены — пунктов экипировки нет
  const lists = equip.lists(row.wagon)
  if (lists?.length === 0) {
    const reason = equip.createReason()
    entries.push({
      level: ReadinessLevel.PROBLEM,
      title: t('Опись не проводилась'),
      equip: true,
      svg: ReadinessSvg.EQUIP,
      lines: [],
      links: [{ text: 'Провести', disabled: !!reason, title: reason, run: () => equip.create(row) }],
    })
  }
  const shortages = lists?.filter((l) => l.shortageCount > 0) ?? []
  for (const l of shortages) {
    entries.push({
      level: ReadinessLevel.PROBLEM,
      title: t('Недостача по {n} позициям', l.shortageCount),
      equip: true,
      svg: ReadinessSvg.EQUIP,
      lines: [],
      links: [],
    })
  }
  if (lists?.length && !shortages.length) ready.push({ text: t('Вагон экипирован'), svg: ReadinessSvg.EQUIP })
  // описи, на основании которых сделано заключение, — переходы показываются всегда
  const nav: ReadinessLink[] = (lists ?? []).map((l) => ({
    text: textOf(l.checkListTemplate),
    suffix: t('от {date}', { date: formatDateTime(l.createdDt) }),
    run: () => equip.open(l, row.number),
  }))
  // проблем нет — одна плашка вместо выполненных пунктов; пока описи и заявки не загружены, готовым вагон не называется
  return {
    entries,
    ready: lists && open && !entries.length ? [{ text: t('Вагон готов'), icon: ReadinessIcon.READY }] : ready,
    links,
    nav,
  }
}
