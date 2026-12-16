<template>
  <CbList
    :model-value="model"
    placeholder="Выберите ответственных…"
    :values="choices"
    :source="candidatesLoad"
    :disabled="disabled"
    @update:model-value="onPick($event as ChoiceId[])"
  >
    <!-- в списке — «Список ФИО»: ФИО слева, справа должность, под ней — где сотрудник -->
    <template #option="{ item }">
      <UserOption v-bind="rowOf(item)" />
    </template>
  </CbList>
</template>

<script setup lang="ts">
import { computed, shallowRef, watch } from 'vue'

import type { UserRef } from '@/api/requests'
import type { TransferUser } from '@/api/transfers'
import { fetchTransferStaff } from '@/api/transfers'
import { t } from '@/boot/i18n'
import type { ChoiceId, ChoiceItem } from '@/shared/components/choice/choice'
import { displayOf } from '@/shared/components/choice/choice'
import CbList from '@/shared/components/choice/CbList.vue'
import UserOption from '@/shared/components/UserOption.vue'
import { compareText } from '@/shared/format'
import { useLoad } from '@/shared/loadable'
import { userBelonging, userNow, userRoles } from '@/shared/transferUser'
import { isMe, userName } from '@/shared/user'
import type { ResponsibleCandidate } from './responsible'
import { fetchResponsibles, responsibleDuty, responsiblePlace, responsibleWho } from './responsible'

/**
 * Выбор ответственных за вагон галочками: сотрудники депо станции station, бригада рейса trip и бригады рейсов поезда
 * вагонов wagons. У сотрудника подписано, кто он: должность и рейс поезда или «депо станции». v-model — id отмеченных;
 * никого — ответственных нет. Кандидаты грузятся при создании и при смене станции, рейса или вагонов; ошибка загрузки —
 * в самом списке. current — назначенные сейчас: их имена видны до загрузки. Строка списка — UserOption («Список ФИО»).
 *
 * section — режим участка (передача вагонов): кандидаты — сотрудники участка по принадлежности и расположению, а
 * station, trip и wagons не используются. Список деревом: заголовок — узел принадлежности (станция, депо, парк отстоя,
 * затем участок целиком, затем остальные), под ним его сотрудники; в строке — роли и, если сотрудник сейчас в другом
 * месте, оно же. Справочники Station, Depot, Yard, Section, Branch, Organization и Role готовит вызывающий.
 */
const props = withDefaults(
  defineProps<{
    station?: number | null
    /** участок: режим участка с деревом; undefined — обычный режим */
    section?: number | null | undefined
    trip?: number | null
    wagons?: number[]
    current?: UserRef[]
    disabled?: boolean
  }>(),
  { station: null, section: undefined, trip: null, wagons: () => [], current: () => [], disabled: false },
)

const model = defineModel<number[]>({ default: () => [] })

const candidates = shallowRef<ResponsibleCandidate[]>([])
const staff = shallowRef<TransferUser[]>([])

/** От чего зависят кандидаты — одной строкой. */
const paramsKey = () => JSON.stringify([props.station, props.section, props.trip, props.wagons])
/** Для чего шла последняя загрузка. */
let requested = ''
const candidatesLoad = useLoad(async () => {
  const key = (requested = paramsKey())
  if (props.section !== undefined) {
    const list = props.section ? await fetchTransferStaff(props.section) : []
    // пока шла загрузка, выбор изменился: ответ устарел
    if (key !== paramsKey()) return
    staff.value = list
    // отмеченные не из этого участка снимаются
    const rest = model.value.filter((id) => list.some((u) => u.id === id))
    if (rest.length !== model.value.length) model.value = rest
    return
  }
  const list = await fetchResponsibles(props.station, props.trip, props.wagons)
  // пока шла загрузка, выбор изменился: ответ устарел
  if (key === paramsKey()) candidates.value = list
})

/**
 * Загрузить кандидатов. Во время идущей загрузки candidatesLoad.run новую не начинает: изменившееся за это время
 * грузится после неё.
 */
async function reload() {
  await candidatesLoad.run()
  if (requested !== paramsKey()) await reload()
}

watch(paramsKey, () => void reload(), { immediate: true })

/** Отмеченные сотрудники; никого — ответственных нет. */
function onPick(ids: ChoiceId[]) {
  model.value = ids.filter((id): id is number => typeof id === 'number')
}

/** Место в дереве: узлы по виду принадлежности, внутри — по названию узла. */
function nodeRank(u: TransferUser): number {
  if (u.branch !== null) return 4
  if (u.depot !== null) return 1
  if (u.yard !== null) return 2
  if (u.station !== null) return 0
  return u.section !== null ? 3 : 5
}

/** Сотрудники участка деревом: узел принадлежности — заголовок группы, его сотрудники подряд. */
const treeChoices = computed<ChoiceItem[]>(() => {
  const rows = staff.value.map((u) => ({ u, rank: nodeRank(u), group: userBelonging(u) }))
  rows.sort((a, b) => a.rank - b.rank || compareText(a.group, b.group) || compareText(a.u.name, b.u.name))
  return rows.map(({ u, group }) => {
    const now = userNow(u)
    return {
      id: u.id,
      text: userName(u),
      search: u.fullName ?? '',
      group,
      data: {
        name: u.name,
        me: isMe(u),
        duty: userRoles(u),
        place: now ? t('сейчас: {where}', { where: now }) : '',
      },
    }
  })
})

const choices = computed<ChoiceItem[]>(() => {
  if (props.section !== undefined) return treeChoices.value
  const items: ChoiceItem[] = candidates.value.map((c) => {
    const role = responsibleWho(c)
    return {
      id: c.id,
      text: role ? `${userName(c)} • ${role}` : userName(c),
      data: { name: c.name, me: isMe(c), duty: responsibleDuty(c), place: responsiblePlace(c) },
    }
  })
  for (const u of [...props.current].reverse()) {
    if (!candidates.value.some((c) => c.id === u.id)) {
      items.unshift({ id: u.id, text: userName(u), data: { name: u.name, me: isMe(u) } })
    }
  }
  return items
})

/** Строка «Списка ФИО» по варианту. */
function rowOf(item: ChoiceItem): { name: string; me: boolean; duty: string; place: string } {
  return {
    name: (item.data?.name as string | undefined) ?? displayOf(item),
    me: (item.data?.me as boolean | undefined) ?? false,
    duty: (item.data?.duty as string | undefined) ?? '',
    place: (item.data?.place as string | undefined) ?? '',
  }
}
</script>
