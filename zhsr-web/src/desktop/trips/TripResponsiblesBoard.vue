<template>
  <div class="trip-board column no-wrap">
    <!-- над левой таблицей — переключатель вида (что слева); над правой — подпись, что отмечают у выбранной слева строки.
         Переключатель, каких сотрудников показывать, — над таблицей сотрудников, прижат вправо -->
    <div class="trip-board__heads row no-wrap items-center q-col-gutter-x-md q-mb-sm">
      <div :class="leftCol">
        <div class="row no-wrap items-center q-gutter-x-sm">
          <CbSegment v-model="view" single required :values="views" />
          <q-space />
          <CbSegment
            v-if="view === 'persons' && data.station !== null"
            v-model="mode"
            single
            required
            :values="modes"
          />
        </div>
      </div>
      <div :class="rightCol">
        <div class="row no-wrap items-center q-gutter-x-sm">
          <GroupTitle v-if="rightTitle">{{ rightTitle }}</GroupTitle>
          <q-space />
          <CbSegment v-if="view === 'wagons' && data.station !== null" v-model="mode" single required :values="modes" />
        </div>
      </div>
    </div>
    <div class="trip-board__tables row no-wrap q-col-gutter-x-md">
      <div class="trip-board__side column no-wrap" :class="leftCol">
        <DataTable
          v-if="view === 'wagons'"
          v-model:selected="wagonId"
          :columns="wagonColumns"
          :rows="wagonRows"
          row-key="id"
          empty="В поезде рейса нет вагонов"
          class="trip-board__table"
        />
        <DataTable
          v-else-if="personRows.length"
          v-model:selected="personId"
          :columns="personColumns"
          :rows="personRows"
          row-key="id"
          class="trip-board__table"
        />
        <!-- в группе никого — пустой таблицы нет, только подпись -->
        <div v-else class="trip-board__muted">{{ t(staffEmpty) }}</div>
      </div>
      <div class="trip-board__side column no-wrap" :class="rightCol">
        <template v-if="view === 'wagons'">
          <template v-if="wagonLine">
            <CheckList
              v-if="userItems.length"
              :columns="userColumns"
              :items="userItems"
              :selected="usrsOf(wagonLine.id)"
              :disabled="readonly"
              class="trip-board__list"
              @toggle="toggleUser"
            />
            <div v-else class="trip-board__muted">{{ t(staffEmpty) }}</div>
          </template>
        </template>
        <template v-else-if="personLine">
          <CheckList
            :columns="wagonPickColumns"
            :items="wagonRows"
            :selected="personWagons"
            :disabled="readonly"
            class="trip-board__list"
            @toggle="toggleWagon"
          />
        </template>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'

import type { TripResponsibles } from '@/api/trips'
import { t } from '@/boot/i18n'
import CheckList from '@/shared/components/CheckList.vue'
import type { ChoiceItem } from '@/shared/components/choice/choice'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import DataTable from '@/shared/components/table/DataTable.vue'
import type { RowKey } from '@/shared/components/table/types'
import { defineColumns } from '@/shared/components/table/types'
import CellPersonName from '@/shared/components/table/CellPersonName.vue'
import type { PersonItem } from '@/shared/components/table/CellPersonName.vue'
import { dictManager } from '@/shared/dict/DictManager'
import { formatDateTime } from '@/shared/format'
import type { ResponsiblesDraft } from '@/shared/trips/tripResponsibles'
import { candidateWagonWarning, draftConductorError } from '@/shared/trips/tripResponsibles'
import { isMe, userName } from '@/shared/user'
import { candidateDuty } from '@/shared/wagons/responsible'
import CellRespWagons from './CellRespWagons.vue'

/**
 * Ответственные за вагоны рейса (Ф-РЕЙ-08) — в диалоге «Ответственные за вагоны» и в окнах отправления и прибытия.
 * Переключатель «По вагонам» / «По сотрудникам»: слева таблица, справа таблица с галочками (CheckList) у выбранной слева
 * строки — у вагона сотрудники, у сотрудника вагоны поезда. Когда ответственными могут быть сотрудники станции
 * (data.station), есть переключатель «Поездная бригада» / «Сотрудники станции»: каких сотрудников показывать. У
 * проводника, которому вагон нарушит правило «один вагон или два соседних», — предупреждение в строке списка, а у
 * нарушившего — в таблице. Отметки меняют черновик (v-model, вагон — сотрудники); записывает
 * вызывающий. readonly — только просмотр. wagon — вагон (wagon.id), выбранный при открытии; без него — первый.
 */
const props = withDefaults(defineProps<{ data: TripResponsibles; readonly?: boolean; wagon?: number | null }>(), {
  readonly: false,
  wagon: null,
})

const draft = defineModel<ResponsiblesDraft>({ required: true })

type View = 'wagons' | 'persons'
const view = ref<View>('wagons')
const views: ChoiceItem[] = [
  { id: 'wagons', text: 'По вагонам' },
  { id: 'persons', text: 'По сотрудникам' },
]

// таблица сотрудников справа («По вагонам») — шире, чем таблица вагонов у сотрудника
const leftCol = computed(() => (view.value === 'wagons' ? 'col-6' : 'col-7'))
const rightCol = computed(() => (view.value === 'wagons' ? 'col-6' : 'col-5'))

type Mode = 'conductors' | 'station'
const mode = ref<Mode>('conductors')
const modes: ChoiceItem[] = [
  { id: 'conductors', text: 'Поездная бригада' },
  { id: 'station', text: 'Сотрудники станции' },
]
const staffEmpty = computed(() =>
  mode.value === 'conductors' ? 'Бригада рейса не назначена' : 'Нет сотрудников станции',
)

// другой слой без сотрудников станции — снова бригада
watch(
  () => props.data.station,
  (station) => {
    if (station === null) mode.value = 'conductors'
  },
)

const usrsOf = (wagon: number) => draft.value[wagon] ?? []
const currentOf = (wagon: number) => props.data.wagons.find((w) => w.wagon.id === wagon)?.usrs.map((u) => u.id) ?? []
const sameSet = (a: number[], b: number[]) => a.length === b.length && a.every((x) => b.includes(x))

/** Все известные сотрудники: кого можно назначить и уже назначенные. */
const people = computed(() => {
  const res = new Map<number, { id: number; name: string }>()
  for (const c of props.data.candidates) res.set(c.id, { id: c.id, name: c.name })
  for (const w of props.data.wagons) for (const u of w.usrs) if (!res.has(u.id)) res.set(u.id, u)
  return res
})
const nameOf = (id: number) => {
  const p = people.value.get(id)
  return p ? userName(p) : String(id)
}

export interface WagonLine {
  id: number
  num: number
  number: string
  /** тип вагона — название из справочника WagonType */
  type: string
  responsibles: string
  dbeg: string | null
  /** состав изменён и ещё не записан */
  changed: boolean
}

const wagonRows = computed<WagonLine[]>(() =>
  props.data.wagons.map((w) => {
    const usrs = usrsOf(w.wagon.id)
    const changed = !sameSet(usrs, currentOf(w.wagon.id))
    return {
      id: w.wagon.id,
      num: w.num,
      number: w.wagon.number,
      type: dictManager.getValue('WagonType', w.wagon.wagonType),
      responsibles: usrs.length > 0 ? usrs.map(nameOf).join(', ') : t('не назначен'),
      dbeg: changed ? null : w.dbeg,
      changed,
    }
  }),
)

const wagonColumns = defineColumns<WagonLine>([
  { field: 'num', title: '№', width: '2.2rem', dense: true },
  { field: 'number', title: 'Вагон', width: '6rem', cellClass: 'zs-mono' },
  { field: 'type', title: 'Тип', width: 'minmax(0, 0.7fr)' },
  { field: 'responsibles', title: 'Ответственные' },
  {
    field: 'dbeg',
    title: 'С какого времени',
    width: '10rem',
    format: (v, row) => (row.changed ? t('изменено') : v ? formatDateTime(v as string) : '—'),
  },
])

export interface PersonLine {
  id: number
  name: string
  /** текущий пользователь — плашка «вы» */
  me: boolean
  /** должность в бригаде; не в бригаде — служба («депо станции») */
  duty: string
  wagons: string
  /** нарушение правила «один вагон или два соседних» у проводника; пусто — нет */
  wagonsError: string
}

/** Сотрудник показывается в выбранной группе: член бригады — в «Поездная бригада», даже если он и сотрудник станции. */
const inGroup = (c: TripResponsibles['candidates'][number]) =>
  mode.value === 'station' ? c.depotStaff && c.crewDutyType === null : c.crewDutyType !== null

const personRows = computed<PersonLine[]>(() =>
  props.data.candidates.filter(inGroup).map((c) => ({
    id: c.id,
    name: userName(c),
    me: isMe(c),
    duty: candidateDuty(c),
    wagons:
      props.data.wagons
        .filter((w) => usrsOf(w.wagon.id).includes(c.id))
        .map((w) => w.wagon.number)
        .join(', ') || '—',
    wagonsError: draftConductorError(props.data, draft.value, c.id),
  })),
)

const personColumns = defineColumns<PersonLine>([
  { field: 'name', title: 'Сотрудник', cell: CellPersonName },
  { field: 'duty', title: 'Должность' },
  { field: 'wagons', title: 'Вагоны', cell: CellRespWagons },
])

// выбранные слева строки: нет выбранной в показанном списке — первая
const wagonId = ref<RowKey | null>(props.wagon)
const personId = ref<RowKey | null>(null)
watch(
  wagonRows,
  (list) => {
    if (!list.some((r) => r.id === wagonId.value)) wagonId.value = list[0]?.id ?? null
  },
  { immediate: true },
)
watch(
  personRows,
  (list) => {
    if (!list.some((r) => r.id === personId.value)) personId.value = list[0]?.id ?? null
  },
  { immediate: true },
)
const wagonLine = computed(() => wagonRows.value.find((r) => r.id === wagonId.value) ?? null)
const personLine = computed(() => personRows.value.find((r) => r.id === personId.value) ?? null)

/** Подпись над правой таблицей; слева ничего не выбрано — пусто. */
const rightTitle = computed(() => {
  if (view.value === 'wagons') {
    return wagonLine.value ? t('Ответственные за вагон {n}', { n: wagonLine.value.number }) : ''
  }
  return personLine.value ? t('Вагоны для {name}', { name: personLine.value.name }) : ''
})

/** Кого отметить у выбранного вагона: сотрудники группы и уже назначенные, которых среди кандидатов нет. */
const userItems = computed<PersonItem[]>(() => {
  const line = wagonLine.value
  if (!line) return []
  const candidates = props.data.candidates.filter(inGroup).map((c) => ({
    id: c.id,
    name: c.name,
    me: isMe(c),
    duty: candidateDuty(c),
    warning: candidateWagonWarning(props.data, draft.value, c.id, line.id),
    warningFuture: !usrsOf(line.id).includes(c.id),
  }))
  const others = usrsOf(line.id)
    .filter((id) => !props.data.candidates.some((c) => c.id === id))
    .map((id) => ({ id, name: people.value.get(id)?.name ?? String(id), me: isMe({ id }), duty: '' }))
  return [...others, ...candidates]
})

const userColumns = defineColumns<PersonItem>([
  { field: 'name', title: 'Сотрудник', width: 'minmax(0, 1.4fr)', cell: CellPersonName },
  { field: 'duty', title: 'Должность', width: 'minmax(0, 1fr)' },
])

const wagonPickColumns = defineColumns<WagonLine>([
  { field: 'number', title: 'Вагон', width: 'minmax(0, 1fr)', cellClass: 'zs-mono' },
  { field: 'type', title: 'Тип', width: 'minmax(0, 1.4fr)' },
])

const toggled = (list: number[], id: number) => (list.includes(id) ? list.filter((x) => x !== id) : [...list, id])

/** Отметить или снять сотрудника у выбранного вагона. */
function toggleUser(usr: number) {
  const wagon = wagonLine.value!.id
  draft.value = { ...draft.value, [wagon]: toggled(usrsOf(wagon), usr) }
}

const personWagons = computed(() => {
  const usr = personLine.value?.id
  return usr === undefined
    ? []
    : props.data.wagons.filter((w) => usrsOf(w.wagon.id).includes(usr)).map((w) => w.wagon.id)
})

/** Отметить или снять вагон у выбранного сотрудника. */
function toggleWagon(wagon: number) {
  draft.value = { ...draft.value, [wagon]: toggled(usrsOf(wagon), personLine.value!.id) }
}
</script>

<style scoped lang="scss">
.trip-board {
  min-height: 0;
  flex: 1;
}

.trip-board__tables {
  min-height: 0;
  flex: 1;
}

.trip-board__side {
  min-height: 0;
}

// переключатели над таблицей — пониже обычного поля
.trip-board__heads {
  --zs-control-height: 2.1rem;
}

.trip-board__muted {
  color: $zs-text-muted;
  font-size: 0.8rem;
}

// обе таблицы — до низа; селектор с родителем — сильнее flex самой таблицы
.trip-board__side > .trip-board__table,
.trip-board__side > .trip-board__list {
  min-height: 0;
  flex: 1;
}
</style>
