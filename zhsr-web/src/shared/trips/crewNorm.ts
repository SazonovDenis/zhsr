import type { CrewMember, TripCrew } from '@/api/trips'
import { t } from '@/boot/i18n'
import { CrewDuty } from '@/shared/constants/systemDicts'
import { userName } from '@/shared/user'

/**
 * Норма проводников рейса (Ф-РЕЙ-06): 2 проводника на пассажирский вагон или 3 на два соседних вагона; один проводник
 * обслуживает 1 вагон или 2 соседних; в хвостовые вагоны (первый и последний вагоны состава) — по 2 старших
 * проводника. Два вида правил независимы: комплектация вагона (нехватка проводников, старших в хвосте) считает всех
 * назначенных на вагон проводников, в том числе нарушивших правило проводника; правило проводника — 1 вагон или 2
 * соседних (нарушения: несоседние вагоны, больше двух вагонов). Расчёт для готовности — сервер, TripNorm.java.
 */

/**
 * Что в вагонах проводника нарушает правило «один вагон или два соседних»: positions — позиции его вагонов в составе.
 * apart — вагоны идут не подряд, many — вагонов больше двух.
 */
export function conductorWagonsProblems(positions: number[]): { apart: boolean; many: boolean } {
  return {
    apart: positions.length > 1 && Math.max(...positions) - Math.min(...positions) > positions.length - 1,
    many: positions.length > 2,
  }
}

/** Тексты нарушений одной строкой: два — через буллит. */
export function problemsText(texts: string[]): string {
  return texts.join(' • ')
}

/**
 * Текст нарушения у назначенного проводника; пусто — правило выполнено. numbers — номера вагонов в скобках после
 * каждого нарушения; null — без номеров.
 */
export function conductorWagonsError(
  positions: number[],
  numbers: { apart: string[]; many: string[] } | null = null,
): string {
  const { apart, many } = conductorWagonsProblems(positions)
  const noted = (text: string, list: string[] | undefined) => (list ? `${text} (${list.join(', ')})` : text)
  return problemsText([
    ...(apart ? [noted(t('назначен на несоседние вагоны'), numbers?.apart)] : []),
    ...(many ? [noted(t('назначен больше чем на два вагона'), numbers?.many)] : []),
  ])
}

export interface WagonNorm {
  number: string
  /** позиция в составе, с 1 */
  pos: number
  /** тип вагона — id справочника WagonType */
  type: number
  passenger: boolean
  /** хвостовой пассажирский вагон: первый или последний в составе */
  tail: boolean
  /** проводники вагона по порядку назначения */
  conductors: CrewMember[]
  /** норма вагона выполнена: issues пуст */
  ok: boolean
  /** в хвостовом вагоне не хватает старших проводников */
  needSeniors: boolean
  /** что не выполнено по норме у вагона — готовые тексты (переведены) */
  issues: string[]
  /** из issues — только проблемы самого вагона (нехватка проводников, старших в хвосте), без нарушений проводников */
  wagonIssues: string[]
}

export interface CrewNorm {
  wagons: WagonNorm[]
  /** назначено проводников в счёт нормы и сколько нужно */
  have: number
  need: number
  /** все пассажирские вагоны по норме */
  full: boolean
  /** хвостовые вагоны без двух старших проводников */
  tailBad: string[]
  /** вагоны с невыполненной нормой */
  notOk: string[]
  /** проводники рейса без вагона */
  pool: CrewMember[]
  /** проводники, у которых вагоны не по правилу «один вагон или два соседних» */
  badConductors: CrewMember[]
  /** назначены начальник поезда и ПЭМ */
  chiefAndPem: boolean
}

/** По чему считается норма: вагоны состава по порядку и бригада с вагонами каждого. */
export interface CrewNormSource {
  wagons: Pick<TripCrew['wagons'][number], 'number' | 'riding' | 'passenger' | 'wagonType'>[]
  crew: CrewMember[]
  /** должности с отметкой «не требуется» (TripCrew.notRequired) */
  notRequired?: number[]
}

export function crewNorm(crew: CrewNormSource): CrewNorm {
  // норма — по вагонам, которые едут в поезде
  const live = crew.wagons.filter((w) => w.riding)
  const order = live.map((w) => w.number)
  const conductors = crew.crew.filter((m) => m.crewDutyType === CrewDuty.CONDUCTOR)
  const last = order.length - 1
  const wagonsError = (m: CrewMember) => conductorWagonsError(m.wagons.map((n) => order.indexOf(n)))
  const adjacent = (m: CrewMember) => !wagonsError(m)
  const serving = (number: string) => conductors.filter((m) => m.wagons.includes(number))

  const ok = new Set<string>()
  // номер вагона с нехваткой проводников — что написать
  const lack = new Map<string, string>()
  const seen = new Set<string>()
  let have = 0
  let need = 0
  for (const w of live.filter((x) => x.passenger)) {
    if (seen.has(w.number)) continue
    // вагон и соседний, который обслуживает общий проводник, считаются вместе: 3 проводника на два вагона
    const shared = conductors.find((m) => m.wagons.length === 2 && m.wagons.includes(w.number) && adjacent(m))
    const group = shared ? [...shared.wagons] : [w.number]
    group.forEach((n) => seen.add(n))
    // комплектация — по всем назначенным на вагоны группы, в том числе нарушившим правило проводника
    const people = new Set(group.flatMap((n) => serving(n).map((m) => m.usr.id)))
    const n = group.length === 2 ? 3 : 2
    need += n
    have += Math.min(n, people.size)
    if (people.size >= n) group.forEach((x) => ok.add(x))
    else {
      const count = n - people.size
      const text =
        group.length === 2
          ? t(
              'Не хватает {n} проводников на вагоны {wagons}',
              { n: count, wagons: order.filter((x) => group.includes(x)).join(', ') },
              count,
            )
          : t('Не хватает {n} проводников', count)
      group.forEach((x) => lack.set(x, text))
    }
  }

  const wagons: WagonNorm[] = live.map((w, i) => {
    const list = serving(w.number)
    const tail = w.passenger && (i === 0 || i === last)
    const seniors = list.filter((m) => m.senior).length
    const needSeniors = tail && seniors < 2
    const issues: string[] = []
    if (w.passenger && !ok.has(w.number)) issues.push(lack.get(w.number)!)
    if (needSeniors) issues.push(t('Хвостовой вагон: не хватает {n} старших проводников', 2 - seniors))
    const wagonIssues = [...issues]
    for (const m of list.filter((x) => !adjacent(x))) {
      issues.push(`${userName(m.usr)}: ${wagonsError(m)} (${m.wagons.join(', ')})`)
    }
    return {
      number: w.number,
      pos: i + 1,
      type: w.wagonType,
      passenger: w.passenger,
      tail,
      conductors: list,
      ok: issues.length === 0,
      needSeniors,
      issues,
      wagonIssues,
    }
  })

  const passenger = wagons.filter((w) => w.passenger)
  return {
    wagons,
    have,
    need,
    full: passenger.every((w) => ok.has(w.number)),
    tailBad: wagons.filter((w) => w.needSeniors).map((w) => w.number),
    notOk: wagons.filter((w) => !w.ok).map((w) => w.number),
    pool: conductors.filter((m) => m.wagons.length === 0),
    badConductors: conductors.filter((m) => !adjacent(m)),
    chiefAndPem: [CrewDuty.LNP, CrewDuty.PEM].every(
      (duty) => crew.crew.some((m) => m.crewDutyType === duty) || (crew.notRequired ?? []).includes(duty),
    ),
  }
}
