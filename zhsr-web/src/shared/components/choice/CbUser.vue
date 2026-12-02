<template>
  <CbList
    ref="list"
    :model-value="modelValue"
    single
    :placeholder="placeholder"
    :values="choices"
    :hidden-values="hidden"
    :source="source"
    :disabled="disabled"
    @update:model-value="onPick"
    @search="query = $event"
  >
    <!-- строка — «Список ФИО»: слева ФИО, справа где сотрудник -->
    <template #option="{ item }">
      <UserOption v-if="item.data?.user" v-bind="rowOf(item)" :no-duty="!rowOf(item).duty" place-lines />
      <UserOption v-else :name="item.text ?? ''" plain />
    </template>
  </CbList>
</template>

<script setup lang="ts">
import { computed, nextTick, ref, useTemplateRef } from 'vue'

import type { Loadable } from '@/shared/loadable'
import type { UserPlacePart } from '@/shared/components/UserOption.vue'
import UserOption from '@/shared/components/UserOption.vue'
import type { ChoiceId, ChoiceItem, ChoiceModel } from './choice'
import CbList from './CbList.vue'

/** Сотрудник в CbUser. */
export interface CbUserItem {
  id: number
  /** фамилия и инициалы: показывается в списке и в поле */
  name: string
  /** полное ФИО: по нему тоже ищут */
  fullName?: string | null
  /** текущий пользователь: плашка «вы» */
  me?: boolean
  /** должность или роли, под ФИО слева; пусто — строки нет */
  duty?: string
  /** где сотрудник, справа в строке */
  place?: string | UserPlacePart[]
  /** группа второго уровня: заголовок над сотрудниками; сотрудники группы идут в users подряд */
  group?: string
  /** дополнительный текст для поиска, не показывается */
  search?: string
}

/**
 * CbUser — поле выбора одного сотрудника: выпадающий список с поиском (CbList, single) со строками «Списка ФИО»
 * (UserOption). Сотрудники идут в порядке users; с group — двухуровневый список: заголовок группы (например, локация),
 * под ним сотрудники. Поиск — по ФИО (name и fullName) и по search, но не по плашке «вы».
 *
 *   <CbUser v-model="usr" :users="rows" :disabled="!station" />
 *
 * v-model — id выбранного сотрудника; null — не выбран. disabled и source — как у CbList.
 *
 * shortlist — id сотрудников, которых список показывает, пока ничего не набрано (рекомендованные); выбранный другой
 * в список не подмешивается: в поле он виден (hiddenValues), а в списке только рекомендованные. Набрали текст —
 * поиск идёт по всем users. Рекомендованных нет — вместо них строка emptyText. Поле можно очистить: v-model — null.
 */
const props = withDefaults(
  defineProps<{
    modelValue: number | null
    users: CbUserItem[]
    placeholder?: string
    disabled?: boolean
    source?: Loadable | null
    shortlist?: number[] | null
    /** что написать вместо рекомендованных, если shortlist пуст; на русском */
    emptyText?: string
  }>(),
  { placeholder: 'Выберите…', disabled: false, source: null, shortlist: null, emptyText: '' },
)
const emit = defineEmits<{ 'update:modelValue': [usr: number | null] }>()

const list = useTemplateRef<InstanceType<typeof CbList>>('list')

// набранный в поле текст поиска
const query = ref('')

function choiceOf(u: CbUserItem): ChoiceItem {
  const item: ChoiceItem = {
    id: u.id,
    text: u.name,
    search: [u.fullName, u.search].filter(Boolean).join(' '),
    data: { user: u },
  }
  if (u.group) item.group = u.group
  return item
}

/** Сотрудники списка: набран текст — все; иначе только рекомендованные. */
const visible = computed(() => {
  if (props.shortlist === null || query.value) return props.users
  const keep = new Set(props.shortlist)
  return props.users.filter((u) => keep.has(u.id))
})

// выбранный сотрудник, которого нет в списке: в поле он виден, в список не подмешивается
const hidden = computed<ChoiceItem[]>(() => {
  const picked = props.users.find((u) => u.id === props.modelValue)
  return picked && !visible.value.some((u) => u.id === picked.id) ? [choiceOf(picked)] : []
})

const choices = computed<ChoiceItem[]>(() => {
  const items = visible.value.map(choiceOf)
  if (props.shortlist !== null && !query.value && props.shortlist.length === 0 && props.emptyText) {
    items.push({ id: 'empty', text: props.emptyText, disabled: true })
  }
  return items
})

function rowOf(item: ChoiceItem) {
  const u = item.data?.user as CbUserItem
  return { name: u.name, me: u.me ?? false, duty: u.duty ?? '', place: u.place ?? '' }
}

function onPick(value: ChoiceModel) {
  const id: ChoiceId | null = Array.isArray(value) ? (value[0] ?? null) : value
  emit('update:modelValue', typeof id === 'number' ? id : null)
  // очистка поля: крестик забирает фокус и исчезает, поэтому фокус возвращается в поле
  if (typeof id !== 'number') void nextTick(() => list.value?.focus())
}
</script>
