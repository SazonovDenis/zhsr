<template>
  <!-- две строки, поля строк друг под другом не выравниваются: 1 — вид и маршрут рейса; 2 — станция, время, позиция,
       основания -->
  <div class="change-where" :class="{ 'change-where--column': column }">
    <div class="change-where__row">
      <FormField :label="trainWagonSeq ? 'Изменение' : w.attach ? 'Прицепка' : 'Отцепка'">
        <CbSegment v-model="w.state.mode" single required :values="modes" />
      </FormField>
      <!-- маршрут рейса операции: не меняется; окна прицепки и отцепки показывают его в заголовке -->
      <FormField v-if="!hideTripRoute" label="Маршрут рейса">
        <CbList
          :model-value="1"
          single
          disabled
          no-clear
          :values="[{ id: 1, text: fact?.tripRoute ? tripRouteRefDatedText(fact.tripRoute) : w.tripRouteText }]"
          :style="widthOf('36rem')"
        />
      </FormField>
    </div>

    <div class="change-where__row">
      <!-- факт в пути — остановка в пути; факт до отправления — станция отправления; план — остановка маршрута рейса;
           время стоянки в списке справа -->
      <FormField v-if="fact" label="Станция">
        <CbList
          :model-value="changeStation(fact)"
          single
          disabled
          no-clear
          :values="dictChoices('Station')"
          :source="dictSource('Station')"
          :style="widthOf('14rem')"
        />
      </FormField>
      <FormField v-else label="Станция">
        <CbList v-model="stopModel" single no-clear :values="stopList" :style="widthOf('18rem')">
          <template #option="{ item }"><StopOption :item="item" /></template>
        </CbList>
      </FormField>
      <FormField v-if="w.state.mode === 'fact'" :label="factLabel">
        <DatePicker v-model="factTimeModel" with-time :disabled="!!fact" :date-text="factLabel" />
      </FormField>
      <FormField v-else :label="planLabel">
        <DatePicker v-model="w.state.planTime" with-time :date-text="planLabel" />
        <PastTimeNote :time="w.state.planTime" />
      </FormField>
      <!-- позиция — по составу на момент прицепки: текущему по факту или ожидаемому по плану -->
      <div v-if="w.attach" class="change-where__pair">
        <FormField v-if="!fact" label="Позиция в составе">
          <CbList v-model="w.state.seq" single no-clear :values="w.seqChoices" :style="widthOf('14rem')" />
        </FormField>
        <!-- рядом с позицией — поле окна, например номер в составе -->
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

import type { TripComposition, CompositionChange } from '@/api/composition'
import { changeStation } from '@/api/composition'
import type { ChoiceItem, ChoiceModel } from '@/shared/components/choice/choice'
import CbList from '@/shared/components/choice/CbList.vue'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import FormField from '@/shared/components/form/FormField.vue'
import NoteInput from '@/shared/components/form/NoteInput.vue'
import DatePicker from '@/shared/components/period/DatePicker.vue'
import PastTimeNote from '@/shared/components/form/PastTimeNote.vue'
import { dictChoices, dictSource } from '@/shared/dict/dictChoices'
import { tripRouteRefDatedText } from '@/shared/trips/tripRefText'
import type { StopGroup } from './attach'
import type { ChangeInitial } from './changeWhere'
import { useChangeWhere } from './changeWhere'
import StopOption from '@/shared/components/StopOption.vue'

/**
 * Поля «как и где» окон прицепки, отцепки, порядка и нумерации (trainWagonSeq: свои подписи, остальное — как у
 * отцепки) (useChangeWhere) — только наши контролы, двумя строками без выравнивания между ними: в первой — вид
 * (обязательный выбор «Планом» / «Фактом») и маршрут рейса операции (неактивным полем), во второй — станция (остановка
 * маршрута рейса, время стоянки в списке справа), время («Плановое время прицепки/отцепки» у плана), у прицепки позиция
 * в составе (рядом — поле окна, слот after-position) и основания и примечания — полем той же ширины, что соседние. Под полями подписей нет:
 * проверки — в build(), окно показывает их ошибкой диалога. Окно читает выбор через ref: build() — выбор или текст
 * ошибки, targetStation и moment — станция и момент. initial — исправление плана: поля заполнены его значениями.
 * Справочник Station готовит окно. fact — исправление факта: поля показывают значения этой записи и недоступны, кроме
 * оснований.
 */
const props = withDefaults(
  defineProps<{
    card: TripComposition
    groups: StopGroup[]
    tripRoute: number | null
    factAllowed?: boolean
    attach?: boolean
    at: string
    plan?: boolean
    initial?: ChangeInitial | null
    trainWagonSeq?: boolean
    fact?: CompositionChange | null
    /** поля столбиком во всю ширину родителя */
    column?: boolean
    /** не показывать поле «Маршрут рейса»: маршрут рейса уже в заголовке окна */
    hideTripRoute?: boolean
  }>(),
  {
    factAllowed: true,
    attach: false,
    plan: false,
    initial: null,
    trainWagonSeq: false,
    fact: null,
    column: false,
    hideTripRoute: false,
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

/** Список станций: факт — остановки факта, план — остановки маршрута рейса. */
const stopList = computed<ChoiceItem[]>(() => (w.state.mode === 'fact' ? w.factStopChoices : w.stopChoices))
/** Выбранная станция — в своём поле состояния по виду. */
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
