<template>
  <div class="duty-list column no-wrap">
    <div class="duty-list__head row no-wrap items-center q-gutter-x-sm q-mb-sm">
      <!-- все четыре вкладки — кнопками, без «...» -->
      <CbSegment v-model="mode" single required :values="modes" :max-button-count="modes.length" />
    </div>
    <!-- смена идёт в рейсе: сотрудников станции показывают по выбранной станции из остановок маршрута -->
    <FormField v-if="mode === 'station'" label="Станция" class="duty-list__station q-mb-sm">
      <CbList v-model="station" single no-clear :values="stationItems">
        <template #option="{ item }"><StopOption :item="item" /></template>
      </CbList>
    </FormField>
    <TextInput
      v-if="mode === 'search'"
      ref="search"
      v-model="query"
      placeholder="ФИО сотрудника"
      class="duty-list__search q-mb-sm"
    />
    <div class="duty-list__items column no-wrap">
      <button
        v-for="c in shown"
        :key="c.id"
        type="button"
        class="duty-list__item q-py-xs q-px-sm"
        :class="{ 'duty-list__item--on': selected === c.id, 'duty-list__item--off': !!reasonOf(c) }"
        :disabled="!!reasonOf(c)"
        :title="reasonOf(c) || undefined"
        @click="emit('pick', c.id)"
      >
        <UserOption :name="userName(c)" :me="isMe(c)" :duty="rolesText(c)" :place="reasonOf(c) || tripText(c)" />
      </button>
      <div v-if="emptyText" class="duty-list__muted q-px-sm">{{ emptyText }}</div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, ref, useTemplateRef, watch } from 'vue'

import type { CrewDutyCandidate } from '@/api/trips'
import { t } from '@/boot/i18n'
import type { ChoiceItem, ChoiceModel } from '@/shared/components/choice/choice'
import CbList from '@/shared/components/choice/CbList.vue'
import FormField from '@/shared/components/form/FormField.vue'
import StopOption from '@/shared/components/StopOption.vue'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import TextInput from '@/shared/components/form/TextInput.vue'
import UserOption from '@/shared/components/UserOption.vue'
import { dictManager } from '@/shared/dict/DictManager'
import { compareText, formatDateTime } from '@/shared/format'
import { tripRefText } from '@/shared/trips/tripRefText'
import { isMe, userName } from '@/shared/user'

/**
 * Выбор сотрудника на должность начальника поезда или ПЭМ рейса: переключатель «Не назначен» / «Бригада» /
 * «Сотрудники на станции» (станцию выбирают из остановок рейса: смена идёт в рейсе; по умолчанию — первая; кто на
 * станции, определяет сервер по фактическому расположению сотрудника) / «Поиск» и строки «Списка ФИО»; в «Поиске» ищут
 * по ФИО среди всех сотрудников. Вкладка «Не назначен» — снять с должности без замены (строк в ней нет; выбор — при
 * переходе на вкладку). Роль на должность не проверяется. Человек может иметь в рейсе несколько должностей: проводник
 * остаётся проводником; под ФИО — его роли, справа — «в рейсе: …» или «не в рейсе». Строка занятого в пересекающемся
 * рейсе видна, но недоступна, причина — справа и в подсказке. duty — CrewDuty.LNP или CrewDuty.PEM; selected —
 * выбранный сейчас, null — не назначен; выбор — событие pick (id или null). Справочник CrewDuty
 * подготавливает вызывающий.
 */
const props = defineProps<{
  candidates: CrewDutyCandidate[]
  /** станции рейса — остановки маршрута по порядку */
  stations: number[]
  /** время стоянки на станциях рейса, ISO, по порядку stations */
  stopTimes: string[]
  duty: number
  selected: number | null
}>()
const emit = defineEmits<{ pick: [id: number | null] }>()

type Mode = 'none' | 'crew' | 'station' | 'search'
// не назначен сейчас — открыта вкладка «Не назначен»
const mode = ref<Mode>(props.selected === null ? 'none' : 'crew')
const modes: ChoiceItem[] = [
  { id: 'none', text: 'Не назначен' },
  { id: 'crew', text: 'Бригада' },
  { id: 'station', text: 'Сотрудники на станции' },
  { id: 'search', text: 'Поиск' },
]
const query = ref('')
// станция вкладки «Сотрудники станции»: по умолчанию первая остановка рейса
const station = ref<ChoiceModel>(props.stations[0] ?? null)
// как остановки рейса в окне прицепки и отцепки: станция слева, время стоянки справа
const stationItems = computed<ChoiceItem[]>(() =>
  props.stations.map((id, i) => {
    const name = dictManager.getValue('Station', id)
    const time = props.stopTimes[i] ? formatDateTime(props.stopTimes[i]) : ''
    return { id, text: time ? `${name} • ${time}` : name, data: { station: name, time } }
  }),
)
// переключение вкладки очищает поиск; «Не назначен» — выбор «никого» (снять с должности без замены); на вкладке «Поиск»
// фокус — в строке поиска
const search = useTemplateRef<InstanceType<typeof TextInput>>('search')
watch(mode, async (m) => {
  query.value = ''
  if (m === 'none') emit('pick', null)
  if (m === 'search') {
    await nextTick()
    search.value?.focus()
  }
})
// другая должность — поиск начинается заново
watch(
  () => props.duty,
  () => (query.value = ''),
)

const shown = computed(() => {
  if (mode.value === 'none') return []
  if (mode.value === 'crew') return props.candidates.filter((c) => c.crewDutyTypes.length > 0)
  if (mode.value === 'station') {
    const s = station.value
    return props.candidates.filter(
      (c) => c.crewDutyTypes.length === 0 && typeof s === 'number' && c.depotStations.includes(s),
    )
  }
  const q = query.value.trim().toLowerCase()
  return q ? props.candidates.filter((c) => c.name.toLowerCase().includes(q)) : []
})

const emptyText = computed(() => {
  if (shown.value.length > 0) return ''
  if (mode.value === 'none') return t('Должность останется не назначенной')
  if (mode.value === 'crew') return t('Бригада рейса не назначена')
  if (mode.value === 'station') return t('Нет сотрудников на станции')
  return query.value.trim() ? t('Никого не найдено') : t('Введите ФИО сотрудника')
})

/** Роли сотрудника — под ФИО. */
const rolesText = (c: CrewDutyCandidate) =>
  c.roles
    .map((r) => dictManager.getValue('Role', r))
    .sort(compareText)
    .join(', ')

/** Справа: должности сотрудника в бригаде этого рейса; не в бригаде — «не в рейсе». */
const tripText = (c: CrewDutyCandidate) =>
  c.crewDutyTypes.length > 0
    ? t('в рейсе: {duty}', { duty: c.crewDutyTypes.map((d) => dictManager.getValue('CrewDuty', d)).join(', ') })
    : t('не в рейсе')

/** Почему сотрудника нельзя назначить на должность; можно (или он уже на ней) — пусто. */
function reasonOf(c: CrewDutyCandidate): string {
  if (c.id === props.selected) return ''
  if (c.busyUntil) {
    return t('занят на рейсе {trip} до {until}', {
      trip: c.busyTrip ? tripRefText(c.busyTrip) : '',
      until: formatDateTime(c.busyUntil),
    })
  }
  return ''
}
</script>

<style scoped lang="scss">
// вкладки и поиск стоят на месте, прокручивается только список
.duty-list {
  flex: 1 1 auto;
  min-height: 0;
}

.duty-list__head {
  flex: none;
}

.duty-list__search {
  flex: none;
}

.duty-list__items {
  flex: 1 1 auto;
  gap: 0.25rem;
  min-height: 0;
  overflow-y: auto;
}

.duty-list__item {
  display: flex;
  border: 0.0625rem solid $zs-border;
  border-radius: 0.4rem;
  background: #fff;
  color: $zs-text;
  font: inherit;
  text-align: left;
  cursor: pointer;

  &--on {
    border-color: $primary;
    background: $zs-selected-bg;
    color: $zs-selected-fg;
  }

  // нельзя назначить: видна, но бледная
  &--off {
    opacity: 0.6;
    cursor: default;
  }
}

.duty-list__muted {
  color: $zs-text-muted;
  font-size: 0.8rem;
}
</style>
