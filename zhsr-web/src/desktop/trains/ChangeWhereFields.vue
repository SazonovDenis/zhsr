<template>
  <!-- две строки, поля строк друг под другом не выравниваются: 1 — вид и рейс; 2 — станция, время, позиция, основания -->
  <div class="change-where" :class="{ 'change-where--column': column }">
    <div class="change-where__row">
      <FormField :label="trainWagonSeq ? 'Изменение' : w.attach ? 'Прицепка' : 'Отцепка'">
        <CbSegment v-model="w.state.mode" single required :values="modes" />
      </FormField>
      <!-- исправление факта: его рейс -->
      <FormField v-if="fact?.trip" label="В рейсе">
        <CbList
          :model-value="fact.trip.id"
          single
          disabled
          no-clear
          :values="[{ id: fact.trip.id, text: tripRefDatedText(fact.trip) }]"
          :style="widthOf('36rem')"
        />
      </FormField>
      <!-- рейсы поезда в статусе «план» — богатым видом, как фильтр «Рейс» списка вагонов; пусто — вне рейса -->
      <FormField v-if="w.state.mode === 'plan'" label="В рейсе">
        <TripCbList
          v-model="w.state.trip"
          placeholder="вне рейса"
          :values="w.tripChoices"
          :disabled="w.tripLocked"
          :style="widthOf('36rem')"
        />
      </FormField>
    </div>

    <div class="change-where__row">
      <!-- факт в рейсе — остановка маршрута в пути; план в рейсе — остановка рейса; время стоянки в списке справа -->
      <FormField v-if="fact" label="Станция">
        <CbList
          :model-value="fact.station"
          single
          disabled
          no-clear
          :values="dictChoices('Station')"
          :source="dictSource('Station')"
          :style="widthOf('14rem')"
        />
      </FormField>
      <FormField v-else-if="stopList" label="Станция">
        <CbList v-model="stopModel" single no-clear :values="stopList" :style="widthOf('18rem')">
          <template #option="{ item }"><StopOption :item="item" /></template>
        </CbList>
      </FormField>
      <!-- прицепка вне рейса без общей станции вагонов — станцию выбирают -->
      <FormField v-else-if="w.attach && (w.state.mode === 'plan' || w.fixedStation === null)" label="Станция">
        <CbList
          v-model="w.state.station"
          single
          placeholder="Станция"
          :values="dictChoices('Station')"
          :source="dictSource('Station')"
          :style="widthOf('14rem')"
        />
      </FormField>
      <!-- станция вагонов, которую не меняют, — неактивным полем -->
      <FormField v-else-if="w.fixedStation !== null" label="Станция">
        <CbList
          :model-value="w.fixedStation"
          single
          disabled
          no-clear
          :values="dictChoices('Station')"
          :source="dictSource('Station')"
          :style="widthOf('14rem')"
        />
      </FormField>
      <FormField v-if="w.state.mode === 'fact'" :label="factLabel">
        <DatePicker v-model="factTimeModel" with-time :disabled="!!fact" :date-text="factLabel" />
      </FormField>
      <FormField v-else :label="planLabel">
        <DatePicker v-model="w.state.planTime" with-time :date-text="planLabel" />
      </FormField>
      <!-- позиция — по составу на момент прицепки: текущему по факту или ожидаемому по плану -->
      <div v-if="w.attach" class="change-where__pair">
        <FormField v-if="!fact" label="Позиция в поезде">
          <CbList v-model="w.state.seq" single no-clear :values="w.seqChoices" :style="widthOf('14rem')" />
        </FormField>
        <!-- рядом с позицией — поле окна, например номер в поезде -->
        <slot name="after-position" />
      </div>
      <FormField label="Основания, примечания">
        <NoteInput v-model="w.state.comment" :rows="2" class="change-where__note" />
      </FormField>
    </div>
  </div>
</template>

<script setup lang="ts">
import { date } from 'quasar'
import { computed } from 'vue'

import type { TrainCard, TrainChange } from '@/api/trains'
import type { ChoiceItem, ChoiceModel } from '@/shared/components/choice/choice'
import CbList from '@/shared/components/choice/CbList.vue'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import FormField from '@/shared/components/form/FormField.vue'
import NoteInput from '@/shared/components/form/NoteInput.vue'
import DatePicker from '@/shared/components/period/DatePicker.vue'
import { dictChoices, dictSource } from '@/shared/dict/dictChoices'
import TripCbList from '@/shared/trips/TripCbList.vue'
import { tripRefDatedText } from '@/shared/trips/tripRefText'
import type { StopGroup } from './attach'
import type { ChangeInitial } from './changeWhere'
import { useChangeWhere } from './changeWhere'
import StopOption from '@/shared/components/StopOption.vue'

/**
 * Поля «как, где и куда» окон прицепки, отцепки, порядка и нумерации (trainWagonSeq: свои подписи, остальное — как у
 * отцепки) (useChangeWhere) — только наши контролы, двумя строками без
 * выравнивания между ними: в первой — вид (обязательный выбор «Планом» / «Фактом») и у плана рейс, во второй — станция,
 * время («Плановое время прицепки/отцепки» у плана), у прицепки позиция (рядом — поле окна, слот after-position) и
 * основания. У плана —
 * «В рейсе» (рейсы поезда в статусе «план» богатым видом, пусто — вне рейса), станция (в рейсе — из остановок рейса,
 * время стоянки в списке справа) и плановое время; у факта — станция (неизменяемая — неактивным полем) и время; у
 * прицепки следом — позиция в поезде; основания и примечания — полем той же ширины, что соседние. Под полями подписей нет:
 * проверки — в build(), окно показывает их ошибкой диалога. Окно читает выбор через ref: build() — выбор или текст
 * ошибки, targetStation и moment — станция и момент. initial — исправление плана: поля заполнены его значениями.
 * Справочник Station готовит окно. fact — исправление факта: поля показывают значения этой записи и недоступны, кроме
 * оснований.
 */
const props = withDefaults(
  defineProps<{
    card: TrainCard
    groups: StopGroup[]
    station: number | null
    factAllowed?: boolean
    attach?: boolean
    at: string
    trip?: number | null
    plan?: boolean
    initial?: ChangeInitial | null
    trainWagonSeq?: boolean
    fact?: TrainChange | null
    /** поля столбиком во всю ширину родителя */
    column?: boolean
  }>(),
  {
    factAllowed: true,
    attach: false,
    trip: null,
    plan: false,
    initial: null,
    trainWagonSeq: false,
    fact: null,
    column: false,
  },
)

/** Ширина поля выбора: в строке — своя, в столбике — во всю ширину. */
const widthOf = (width: string) => ({ width: props.column ? '100%' : width })

const w = useChangeWhere(props)
defineExpose(w)

const modes = computed<ChoiceItem[]>(() => (props.fact ? w.modes.map((m) => ({ ...m, disabled: true })) : w.modes))
// у факта время — из записи, а не из состояния выбора
const factTimeModel = computed<string | null>({
  get: () => (props.fact ? date.formatDate(props.fact.dt, 'YYYY-MM-DDTHH:mm') : w.state.factTime),
  set: (v) => (w.state.factTime = v as string),
})
const factLabel = computed(() =>
  props.trainWagonSeq ? 'Время изменения' : w.attach ? 'Время прицепки' : 'Время отцепки',
)
const planLabel = computed(() =>
  props.trainWagonSeq ? 'Плановое время изменения' : w.attach ? 'Плановое время прицепки' : 'Плановое время отцепки',
)

/** Список станций рейса: факт в рейсе — остановки в пути, план в рейсе — остановки рейса; иначе null. */
const stopList = computed<ChoiceItem[] | null>(() => {
  if (w.state.mode === 'fact') return w.live ? w.factStopChoices : null
  return w.state.trip !== null ? w.stopChoices : null
})
/** Выбранная станция рейса — в своём поле состояния по виду. */
const stopModel = computed<ChoiceModel>({
  get: () => (w.state.mode === 'fact' ? w.state.factStop : w.state.stop),
  set: (v) => {
    if (w.state.mode === 'fact') w.state.factStop = v as number | null
    else w.state.stop = v as number | null
  },
})
</script>

<style scoped lang="scss">
.change-where {
  display: flex;
  flex-direction: column;
  gap: 1rem;
}

// поля строки — подряд слева направо, с переносом; со второй строкой не выравниваются
.change-where__row {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  gap: 1rem 1.5rem;
}

// позиция и поле рядом с ней не разрываются переносом строки
.change-where__pair {
  display: flex;
  align-items: flex-start;
  gap: 1.5rem;
}

// в столбике поля пары стоят как остальные
.change-where--column .change-where__pair {
  display: contents;
}

.change-where__note {
  width: 24rem;
}

.change-where--column .change-where__row {
  flex-direction: column;
  flex-wrap: nowrap;
  align-items: stretch;
}

// в столбике у полей нет минимального размера: они сжимаются до ширины колонки
.change-where--column,
.change-where--column :deep(*) {
  min-width: 0;
}

.change-where--column .change-where__note {
  width: 100%;
}
</style>
