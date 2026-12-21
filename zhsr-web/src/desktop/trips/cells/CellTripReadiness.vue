<template>
  <!-- у каждого неотправленного маршрута рейса (и маршрута в пути) — своя строка плашек; маршрутов несколько — с номером -->
  <div class="cell-trip-readiness">
    <div v-for="line in lines" :key="line.id" class="cell-trip-readiness__line">
      <span v-if="lines.length > 1" class="cell-trip-readiness__number">{{ line.number }}</span>
      <ReadinessChip
        v-for="item in line.items"
        :key="item.key"
        :level="item.level"
        :title="item.title"
        :icon="ICONS[item.key]?.icon"
        :svg="ICONS[item.key]?.svg"
      >
        {{ item.text }}
      </ReadinessChip>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'

import { CheckTemplateCode } from '@/api/checks'
import type { TripReadiness, TripRow } from '@/api/trips'
import { t } from '@/boot/i18n'
import ReadinessChip from '@/shared/components/ReadinessChip.vue'
import type { IconName } from '@/shared/icons/icons'
import type { CellProps } from '@/shared/components/table/types'
import { ReadinessLevel } from '@/shared/constants/ReadinessLevel'
import { TripStatus } from '@/shared/constants/systemDicts'
import { WagonProblemType } from '@/shared/constants/WagonProblemType'
import { formatWagons } from '@/shared/format'
import { openRequestsText } from '@/shared/requests/openRequests'
import { chipType, wagonProblemText } from '@/shared/trains/wagonProblemText'
import { crewCheckCodes } from '@/shared/trips/crewCheckCodes'
import { normText } from '@/shared/trips/wagonNorm'
import { PROBLEM_ICONS, ReadinessIcon, ReadinessSvg } from '@/shared/trips/readinessIcons'
import { currentUser } from '@/shared/user'

/**
 * Готовность маршрутов рейса к отправлению (Ф-РЕЙ-00): у каждого неотправленного маршрута рейса — строка пунктов
 * цветными чипами трёх уровней (ReadinessLevel) — выполнен (зелёный), проблема (жёлтый: маршрут рейса отправиться
 * может) или проблема, мешающая отправлению (красный: в составе нет вагонов, неготовность вагона — в другом участке, на
 * другой станции, в другом рейсе, нужна передача, — нет ЛНП, ПЭМ или ни одного проводника); у маршрута рейса, который
 * отправляется не следующим, красные плашки — жёлтые. Невыполненный пункт — с причиной и числом вагонов; разное
 * состояние — разными плашками (например, «Нет ПЭМ» и «Назначен ЛНП»), одинаковое — одной. Норма вагонов маршрута —
 * «Не по норме» жёлтой или «Вагоны по норме» зелёной; у маршрута без нормы пункта нет.
 * Данные пунктов присылает сервер (TripReadiness) у маршрутов рейса в статусе «План» и «Выполняется», тексты строит
 * ячейка: у выполняющегося пункта о том, где вагоны, нет, из неготовностей вагонов — только занятость в другом рейсе. У
 * рейсов в других статусах ячейка пустая. Справочники Station, Depot, Yard и LocationKind готовит владелец таблицы.
 * Медику и инструктору (без других ролей) — только пункты бригады: ПЭМ и ЛНП, проводники и своя проверка бригады
 * (медику — медосмотр, инструктору — инструктаж).
 */
const props = defineProps<CellProps<TripRow>>()

const PROBLEM_CHIPS = [
  [WagonProblemType.SECTION, 'В другом участке: {wagons}'],
  [WagonProblemType.STATION, 'На другой станции: {wagons}'],
  [WagonProblemType.YARD, 'Нужна передача на станцию: {wagons}'],
  [WagonProblemType.BUSY, 'В другом рейсе: {wagons}'],
  [WagonProblemType.TAKEN, 'Вагон занят: {wagons}'],
] as const

/** Проверки бригады по пометкам шаблонов: чек-листы проводят по члену бригады на рейс; у каждой пометки свой пункт. */
const CREW_CHECKS = [
  {
    code: CheckTemplateCode.MEDICAL,
    notDone: 'Медосмотр не пройден: {n}',
    done: 'Медосмотр пройден',
    tripNotDone: 'Медосмотр не проведён',
    tripDone: 'Медосмотр проведён',
  },
  {
    code: CheckTemplateCode.BRIEFING,
    notDone: 'Инструктаж не пройден: {n}',
    done: 'Инструктаж пройден',
    tripNotDone: 'Инструктаж не проведён',
    tripDone: 'Инструктаж проведён',
  },
] as const

/** Пункты бригады — их видят медик и инструктор (с проверками бригады своей роли). */
const CREW_KEYS = ['chief', 'pem', 'lnp', 'norm']

/** Значок плашки слева по ключу пункта: material-иконка (icon) или иконка приложения (svg). */
const ICONS: Record<string, { icon?: string; svg?: IconName }> = {
  wagonNorm: { svg: ReadinessSvg.WAGONS },
  pending: { icon: ReadinessIcon.PLAN_PENDING },
  done: { svg: ReadinessSvg.WAGONS },
  wagons: { svg: ReadinessSvg.WAGONS },
  ...Object.fromEntries(Object.entries(PROBLEM_ICONS).map(([type, icon]) => [`problem${type}`, { icon }])),
  chief: { svg: ReadinessSvg.CHIEF },
  pem: { svg: ReadinessSvg.CHIEF },
  lnp: { svg: ReadinessSvg.CHIEF },
  norm: { svg: ReadinessSvg.CONDUCTORS },
  [CheckTemplateCode.MEDICAL]: { svg: ReadinessSvg.MEDICAL },
  [CheckTemplateCode.BRIEFING]: { svg: ReadinessSvg.BRIEFING },
  equipNoList: { svg: ReadinessSvg.EQUIP },
  equip: { svg: ReadinessSvg.EQUIP },
  requests: { svg: ReadinessSvg.REQUESTS },
}

interface Item {
  key: string
  /** константы ReadinessLevel */
  level: number
  text: string
  /** подсказка плашки: неготовности вагонов построчно */
  title?: string | undefined
}

/** Строки плашек: маршруты рейса в пути и неотправленные, по порядку; у следующего уровни как есть. */
const lines = computed(() => {
  const active = props.row.tripRoutes
    .filter(
      (r) => r.readiness && (r.tripStatusType === TripStatus.PLANNED || r.tripStatusType === TripStatus.IN_PROGRESS),
    )
    .sort((a, b) => a.seq - b.seq)
  const next = active.find((r) => r.tripStatusType === TripStatus.PLANNED)?.id
  return active.map((r) => ({
    id: r.id,
    number: r.routeNumber,
    items: itemsOf(
      r.readiness!,
      r.tripStatusType === TripStatus.IN_PROGRESS,
      r.id === next || r.tripStatusType === TripStatus.IN_PROGRESS,
    ),
  }))
})

/** Пункты готовности маршрута рейса; first — маршрут рейса отправляется следующим (иначе красные — жёлтые). */
function itemsOf(r: TripReadiness, inTrip: boolean, first: boolean): Item[] {
  const res: Item[] = []
  const { OK, PROBLEM, CRITICAL } = ReadinessLevel
  const add = (key: string, level: number, text: string, title?: string) =>
    res.push({ key, level: !first && level === CRITICAL ? PROBLEM : level, text, title })

  // планы до отправления: не выполненные и выполненные планы — своими плашками
  if (r.pending.length)
    add('pending', PROBLEM, t('Не выполнены планы: {wagons}', { wagons: formatWagons(r.pending.length) }))
  if (r.done.length) add('done', OK, t('Выполнены планы: {wagons}', { wagons: formatWagons(r.done.length) }))

  if (!inTrip && r.riding === 0) add('wagons', CRITICAL, t('Нет вагонов'))
  // неготовность вагонов тремя видами: плашка с числом вагонов, подробности — в подсказке
  for (const [type, label] of PROBLEM_CHIPS) {
    const list = r.problems.filter((p) => chipType(p) === type)
    if (!list.length) continue
    const count = new Set(list.map((p) => p.wagon.id)).size
    // уровень неготовности одного вида одинаков — задаёт сервер
    add(
      `problem${type}`,
      list[0]!.readinessLevel,
      t(label, { wagons: formatWagons(count) }),
      list.map(wagonProblemText).join('\n'),
    )
  }
  // расположение проверяется только до отправления
  // вагон занят не значит, что вагон не на станции
  if (!inTrip && r.riding > 0 && r.problems.every((p) => p.wagonProblemType === WagonProblemType.TAKEN))
    add('wagons', OK, t('Вагоны на станции'))

  // норма вагонов маршрута: у маршрута без нормы пункта нет
  if (r.wagonNorm) {
    const short = r.wagonNormShort
    if (short.length) {
      const missing = short.reduce((sum, n) => sum + n.quantity - n.actual, 0)
      add(
        'wagonNorm',
        PROBLEM,
        t('Не по норме: {wagons}', { wagons: formatWagons(missing) }),
        short.map(normText).join('\n'),
      )
    } else add('wagonNorm', OK, t('Вагоны по норме'))
  }

  // ПЭМ и ЛНП: одинаковое состояние — одной плашкой, разное — двумя плашками своего цвета
  if (r.pem && r.lnp) add('chief', OK, t('Назначены ПЭМ и ЛНП'))
  else if (!r.pem && !r.lnp) add('chief', CRITICAL, t('Нет ПЭМ и ЛНП'))
  else {
    add('pem', r.pem ? OK : CRITICAL, r.pem ? t('Назначен ПЭМ') : t('Нет ПЭМ'))
    add('lnp', r.lnp ? OK : CRITICAL, r.lnp ? t('Назначен ЛНП') : t('Нет ЛНП'))
  }

  // нет ни одного проводника — рейс отправиться не может; без вагонов их не за кем закрепить: норма не выполнена
  if (!r.conductors) add('norm', CRITICAL, t('Проводники не назначены'))
  else if (r.riding === 0) add('norm', PROBLEM, t('Проводники не назначены'))
  else if (r.normNotOk.length)
    add('norm', PROBLEM, t('Проводники не по норме: {wagons}', { wagons: formatWagons(r.normNotOk.length) }))
  else add('norm', OK, t('Проводники по норме'))

  // проверки бригады по пометкам шаблонов: пройдены у всех членов бригады — зелёная плашка; иначе жёлтая с числом
  // членов бригады без проверки, ФИО — в подсказке; проверка рейса целиком — одна плашка без числа; без бригады пункта нет
  for (const c of CREW_CHECKS) {
    const names = r.crewNotChecked[c.code]
    if (!names) continue
    // проверка рейса целиком: одна на рейс, ФИО не показываются
    if (r.crewTripChecks.includes(c.code))
      add(c.code, names.length ? PROBLEM : OK, t(names.length ? c.tripNotDone : c.tripDone))
    else if (names.length) add(c.code, PROBLEM, t(c.notDone, { n: names.length }), names.join('\n'))
    else add(c.code, OK, t(c.done))
  }

  // экипировка: вагоны без описей и недостача по последним описям едущих вагонов; без вагонов пункта нет
  if (r.riding > 0) {
    if (r.equipNoList.length)
      add('equipNoList', PROBLEM, t('Опись не проводилась: {wagons}', { wagons: formatWagons(r.equipNoList.length) }))
    if (r.equipShortage) add('equip', PROBLEM, t('Недостача по {n} позициям', r.equipShortage))
    else if (!r.equipNoList.length) add('equip', OK, t('Вагон экипирован'))
    // незакрытые заявки едущих вагонов
    add('requests', r.requestOpen ? PROBLEM : OK, openRequestsText(r.requestOpen, r.requestCritical))
  }
  const { codes, restricted } = crewCheckCodes(currentUser.value)
  return restricted ? res.filter((x) => CREW_KEYS.includes(x.key) || codes.includes(x.key)) : res
}
</script>

<style scoped lang="scss">
.cell-trip-readiness {
  display: flex;
  flex-direction: column;
  gap: 0.4rem;
}

.cell-trip-readiness__line {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 0.4rem;
}

.cell-trip-readiness__number {
  font-size: 0.8rem;
  font-weight: 600;
}
</style>
