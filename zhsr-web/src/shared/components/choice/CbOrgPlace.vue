<template>
  <!-- свойства и события CbList (v-model, placeholder, disabled, class, style) - от вызывающего; v-model - orgPlaceId -->
  <CbList single :values="choices" :source="source">
    <template #option="{ item }">
      <span
        class="cb-org-place__row"
        :class="{ 'cb-org-place__row--header': dataOf(item).header }"
        :style="{ paddingLeft: `${dataOf(item).level}rem` }"
        :title="rowText(item, listKind(item))"
      >
        {{ rowText(item, listKind(item)) }}
      </span>
    </template>
    <template #value="{ item }">
      <span class="cb-org-place__value">{{ rowText(item, true) }}</span>
    </template>
  </CbList>
</template>

<script setup lang="ts">
import { computed } from 'vue'

import { t } from '@/boot/i18n'
import CbList from './CbList.vue'
import type { ChoiceItem } from './choice'
import { displayOf } from './choice'
import type { OrgPlaceData, OrgPlaceKind } from './orgPlace'
import { ORG_PLACE_KIND_TEXT, ORG_PLACE_KINDS, orgPlaceChoices, orgPlaceSource } from './orgPlace'

/**
 * Выбор места в организационной структуре одним списком: филиалы; под каждым его участки; под участком жирные
 * заголовки «Станция», «Парк отстоя», «Депо» и под ними сами места. Что именно можно выбрать, задаёт вызывающий
 * (selectable, по умолчанию - все виды): остальное показано, но не выбирается, или скрыто, если под ним нечего выбрать. v-model -
 * строка «вид:id» (orgPlaceId, разбор - parseOrgPlace) или null. Справочники Branch, Section, Station, Yard и Depot
 * контрол загружает сам.
 *
 *   <CbOrgPlace v-model="place" :selectable="['station', 'depot']" placeholder="Нет" />
 */
const props = withDefaults(defineProps<{ selectable?: readonly OrgPlaceKind[] }>(), {
  selectable: () => ORG_PLACE_KINDS,
})

const source = orgPlaceSource()
const choices = computed(() => orgPlaceChoices(props.selectable))

function dataOf(item: ChoiceItem): OrgPlaceData {
  return (item.data as OrgPlaceData | undefined) ?? { level: 0 }
}

/** В списке вид после точки нужен филиалу и участку; станция, парк отстоя и депо стоят под заголовком своего вида. */
function listKind(item: ChoiceItem): boolean {
  const kind = dataOf(item).kind
  return kind === 'branch' || kind === 'section'
}

/** Название и, если withKind, после точки вид, например «Акмолинский • Участок»; у заголовков - только текст. */
function rowText(item: ChoiceItem, withKind: boolean): string {
  const kind = dataOf(item).kind
  return kind && withKind ? `${displayOf(item)} • ${t(ORG_PLACE_KIND_TEXT[kind])}` : displayOf(item)
}
</script>

<style scoped lang="scss">
.cb-org-place__row {
  display: block;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

// заголовок вида не выбирается, но не серый: CbList красит такие строки серым, здесь цвет обычного текста
.cb-org-place__row--header {
  color: $zs-text;
  font-weight: 700;
}
</style>
