<template>
  <!-- поиск — треть ширины, прижат влево, за ним категория; слот — у правого края того же ряда. Категория и слот
       не сжимаются: поле поиска задаёт ширину сам (width: 100%), поэтому ширину трети держит обёртка -->
  <div class="row no-wrap items-center q-gutter-x-sm">
    <div class="col-4">
      <TextInput v-model="model.query" placeholder="Поиск по ФИО и роли" />
    </div>
    <CbSegment
      class="col-auto"
      :model-value="model.category"
      single
      required
      :values="categories"
      @update:model-value="model.category = $event as PersonCategory"
    />
    <q-space />
    <div class="col-auto">
      <slot />
    </div>
  </div>
</template>

<script setup lang="ts">
import type { ChoiceItem } from '@/shared/components/choice/choice'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import TextInput from '@/shared/components/form/TextInput.vue'
import type { PersonCategory, PersonFilterValue } from './personFilter'

/**
 * Фильтр списка сотрудников над списком: поиск по ФИО и роли и категория «Все» / «Старшие» /
 * «Не старшие». Отбирает вызывающий в памяти функцией personMatches. v-model — значение фильтра. Слот по умолчанию —
 * у правого края того же ряда.
 */
const model = defineModel<PersonFilterValue>({ required: true })

const categories: ChoiceItem[] = [
  { id: 'all', text: 'Все' },
  { id: 'senior', text: 'Старшие' },
  { id: 'other', text: 'Не старшие' },
]
</script>
