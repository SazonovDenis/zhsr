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
import type { ChoiceId, ChoiceItem } from '@/shared/components/choice/choice'
import { displayOf } from '@/shared/components/choice/choice'
import CbList from '@/shared/components/choice/CbList.vue'
import UserOption from '@/shared/components/UserOption.vue'
import { useLoad } from '@/shared/loadable'
import { isMe, userName } from '@/shared/user'
import type { ResponsibleCandidate } from './responsible'
import { fetchResponsibles, responsibleDuty, responsiblePlace, responsibleWho } from './responsible'

/**
 * Выбор ответственных за вагон галочками: сотрудники депо станции station, бригада рейса trip и бригады рейсов поезда
 * вагонов wagons. У сотрудника подписано, кто он: должность и рейс поезда или «депо станции». v-model — id отмеченных;
 * никого — ответственных нет. Кандидаты грузятся при создании и при смене станции, рейса или вагонов; ошибка загрузки —
 * в самом списке. current — назначенные сейчас: их имена видны до загрузки. Строка списка — UserOption («Список ФИО»).
 */
const props = withDefaults(
  defineProps<{
    station: number | null
    trip?: number | null
    wagons?: number[]
    current?: UserRef[]
    disabled?: boolean
  }>(),
  { trip: null, wagons: () => [], current: () => [], disabled: false },
)

const model = defineModel<number[]>({ default: () => [] })

const candidates = shallowRef<ResponsibleCandidate[]>([])

/** От чего зависят кандидаты — одной строкой. */
const paramsKey = () => JSON.stringify([props.station, props.trip, props.wagons])
/** Для чего шла последняя загрузка. */
let requested = ''
const candidatesLoad = useLoad(async () => {
  const key = (requested = paramsKey())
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

const choices = computed<ChoiceItem[]>(() => {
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
