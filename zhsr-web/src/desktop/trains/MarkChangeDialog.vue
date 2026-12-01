<template>
  <FormDialog
    v-model:show="show"
    :title="title"
    ok-text="Отметить"
    :width="seq ? '35rem' : '60rem'"
    :running="running"
    :error="error"
    @ok="save"
  >
    <template v-if="problemRows.length > 0" #warnings>
      <WagonProblemList :rows="problemRows" strip />
    </template>
    <div class="mark-change row no-wrap q-gutter-x-md">
      <!-- слева — поля отметки -->
      <div class="col">
        <!-- порядок и нумерация заданы планом -->
        <div v-if="seq" class="zs-sub q-mb-md">{{ t('Порядок и номера: {list}', { list: seqNumText(change) }) }}</div>
        <div v-for="note in numNotes(change)" :key="note" class="zs-sub q-mb-md">{{ note }}</div>
        <FormSection columns="max-content max-content">
          <!-- план — неактивными полями над фактом; станция по плану — только когда для факта выбрана другая -->
          <FormField label="Плановое время">
            <DatePicker :model-value="planTime" with-time disabled date-text="Плановое время" />
          </FormField>
          <FormField v-if="!change.trip && station !== change.station" label="Станция по плану">
            <CbList
              :model-value="change.station"
              single
              disabled
              no-clear
              :values="dictChoices('Station')"
              :source="dictSource('Station')"
              style="width: 14rem"
            />
          </FormField>
          <!-- пустая ячейка сетки: поля факта начинаются с новой строки -->
          <div v-else />
          <FormField label="Фактическое время">
            <DatePicker v-model="time" with-time date-text="Фактическое время" />
          </FormField>
          <!-- вне рейса станцию можно исправить; в рейсе — станция остановки плана, неактивным полем -->
          <FormField label="Станция">
            <CbList
              v-if="!change.trip"
              v-model="station"
              single
              no-clear
              :values="dictChoices('Station')"
              :source="dictSource('Station')"
              style="width: 14rem"
            />
            <CbList
              v-else
              :model-value="change.station"
              single
              disabled
              no-clear
              :values="dictChoices('Station')"
              :source="dictSource('Station')"
              style="width: 14rem"
            />
          </FormField>
          <!-- позиция — по текущему составу; по умолчанию — позиция плана -->
          <FormField v-if="attach" label="Позиция в поезде">
            <CbList v-model="position" single no-clear :values="seqChoices" style="width: 14rem" />
          </FormField>
          <!-- по умолчанию — номер плана; занят — номер по порядку -->
          <FormField v-if="attach" label="Номер в поезде">
            <TextInput v-model="num" mono inputmode="numeric" width="14rem" placeholder="по порядку" />
          </FormField>
        </FormSection>
        <!-- по умолчанию — основания плана -->
        <FormField label="Основания, примечания" class="q-mt-md">
          <NoteInput v-model="comment" :rows="2" />
        </FormField>
        <!-- что будет мешать планам вагона, если отметить -->
        <ErrorBox v-if="problemsError" :error="problemsError" />
      </div>
      <!-- ответственные — столбцом справа во всю высоту окна, тем же компонентом, что на экранах прицепки и отцепки: в
           рейсе прицепка и отцепка меняют журналы вагона, и ответственных выбирают явно; не выбирают — в столбце пояснение -->
      <CouplingResponsibles
        v-if="!seq"
        v-model="responsible"
        :reason="noResponsibleReason"
        :station="change.station"
        :trip="change.trip?.id ?? null"
        :crew-only="false"
      />
    </div>
  </FormDialog>
</template>

<script setup lang="ts">
import { date } from 'quasar'
import { computed, ref, shallowRef } from 'vue'

import type { TrainCard, TrainChange } from '@/api/trains'
import { fetchTrain, markChange } from '@/api/trains'
import { t } from '@/boot/i18n'
import CbList from '@/shared/components/choice/CbList.vue'
import type { ChoiceItem } from '@/shared/components/choice/choice'
import FormDialog from '@/shared/components/dialog/FormDialog.vue'
import FormField from '@/shared/components/form/FormField.vue'
import FormSection from '@/shared/components/form/FormSection.vue'
import NoteInput from '@/shared/components/form/NoteInput.vue'
import TextInput from '@/shared/components/form/TextInput.vue'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import DatePicker from '@/shared/components/period/DatePicker.vue'
import { dictChoices, dictSource } from '@/shared/dict/dictChoices'
import type { ShownError } from '@/shared/errors'
import { formError, shownError } from '@/shared/errors'
import { formatDateTime, isoDateTime } from '@/shared/format'
import { useWagonProblems } from '@/shared/trains/useWagonProblems'
import WagonProblemList from '@/shared/trains/WagonProblemList.vue'
import { currentComposition, isAttach, isSeq, numNotes, seqNumText } from '@/shared/trains/trainJournal'
import { freeNum, parseNum } from '@/shared/trains/wagonNums'
import CouplingResponsibles from './CouplingResponsibles.vue'

/**
 * Отметка исполнения плана прицепки, отцепки или порядка и нумерации вагонов (Ф-ПОЕ-02, Ф-АКТ-01): Система вносит факт
 * по плану (у порядка и нумерации — порядок и номера плана, без позиции и ответственных), план —
 * «отработан». Время, станцию плана вне рейса, позицию и номер прицепки и основания можно исправить: план сохраняет свои, отклонение
 * видно в журнале. У прицепки и отцепки справа — ответственные за вагон: выбор в рейсе в статусе «выполняется» и у
 * отцепки на станции отправления до отправления, в остальных случаях — пояснение, почему выбора нет. Позиции — по текущему составу поезда:
 * окно загружает поезд само. Открывается через openDialog, результат — поезд после отметки.
 */
const props = defineProps<{ change: TrainChange; inProgress: boolean }>()

const show = defineModel<boolean>('show', { default: false })
const emit = defineEmits<{ done: [train: TrainCard] }>()

const attach = isAttach(props.change)
const seq = isSeq(props.change)
// отцепка на станции отправления до отправления (другой план рейса до отправления не отмечают): ответственные по
// желанию — выбранные станут ответственными за вагон
const optionalResponsible = !props.inProgress && !!props.change.trip && !attach && !seq
// прицепка и отцепка в рейсе в пути меняют журналы вагона; порядок и нумерация — нет
const withResponsible = (props.inProgress && !seq) || optionalResponsible
// почему при отметке прицепки или отцепки ответственных не выбирают — на русском; пусто — выбирают
const noResponsibleReason = withResponsible
  ? ''
  : props.change.trip
    ? 'Ответственные назначаются при отметке отправления рейса'
    : 'Прицепка и отцепка вне рейса не меняют ответственных за вагоны'
const title = computed(() => {
  if (seq) return t('Отметить порядок и нумерацию вагонов')
  return t(attach ? 'Отметить прицепку вагона {n}' : 'Отметить отцепку вагона {n}', { n: props.change.wagon!.number })
})
const time = ref(date.formatDate(new Date(), 'YYYY-MM-DDTHH:mm'))
const planTime = date.formatDate(new Date(props.change.dt), 'YYYY-MM-DDTHH:mm')
const station = ref<number | null>(props.change.station)
const position = ref<number>(props.change.seq ?? Number.MAX_SAFE_INTEGER)
const comment = ref(props.change.comment ?? '')
const num = ref(String(props.change.num ?? ''))
// выбранные в плане подставляются
const responsible = ref<number[]>(props.change.responsibleUsrs.map((u) => u.id))
const running = ref(false)
const error = ref<ShownError | null>(null)
const card = shallowRef<TrainCard | null>(null)

const { rows: problemRows, error: problemsError } = useWagonProblems(() => {
  if (seq) return null
  const at = new Date(time.value)
  return {
    train: props.change.train.id,
    wagons: [props.change.wagon!.id],
    changeType: props.change.changeType,
    fact: true,
    time: Number.isNaN(at.getTime()) ? null : isoDateTime(at),
    station: props.change.trip ? props.change.station : station.value,
    routeStation: props.change.routeStation,
    plan: props.change.id,
  }
})

/** Позиции прицепки по текущему составу: «перед №3 — 12345» … «в конец»; №3 — номер в поезде. */
const seqChoices = computed<ChoiceItem[]>(() => {
  const list = card.value ? currentComposition(card.value) : []
  return [
    ...list.map((w, i) => ({
      id: i + 1,
      text: t('перед №{num} — {number}', { num: w.state.num, number: w.wagon.number }),
    })),
    { id: Number.MAX_SAFE_INTEGER, text: t('в конец') },
  ]
})

async function load() {
  try {
    card.value = await fetchTrain(props.change.train.id)
    const size = currentComposition(card.value).length
    if (position.value > size) position.value = Number.MAX_SAFE_INTEGER
    const used = new Set(currentComposition(card.value).map((m) => m.state.num))
    if (attach && used.has(props.change.num!)) {
      num.value = String(freeNum(used, Math.min(position.value, size + 1)))
    }
  } catch (e) {
    error.value = shownError(e)
  }
}
void load()

async function save() {
  // время — ошибкой диалога, под датой подписей нет
  const at = new Date(time.value).getTime()
  if (at > Date.now()) {
    error.value = formError(t('Время не может быть в будущем'))
    return
  }
  const last = card.value?.lastFactDt
  if (last && at < new Date(last).getTime()) {
    error.value = formError(t('Время не раньше {time}', { time: formatDateTime(last) }))
    return
  }
  const composition = card.value ? currentComposition(card.value) : []
  const size = composition.length
  const chosenNum = attach ? parseNum(num.value) : null
  if (chosenNum === undefined) {
    error.value = formError(t('Номер в поезде — число от 1'))
    return
  }
  if (chosenNum !== null && composition.some((m) => m.state.num === chosenNum)) {
    error.value = formError(t('Номер {num} в поезде уже занят', { num: chosenNum }))
    return
  }
  error.value = null
  running.value = true
  try {
    emit(
      'done',
      await markChange(props.change, {
        time: isoDateTime(new Date(time.value)),
        station: props.change.trip ? null : station.value,
        num: chosenNum,
        seq: attach ? (position.value <= size ? position.value : size + 1) : null,
        comment: comment.value.trim(),
        // по желанию и ничего не выбирали ни в плане, ни сейчас — null: ответственные не меняются; снятые все — пусто
        responsibleUsrs:
          !withResponsible || (optionalResponsible && !responsible.value.length && !props.change.responsibleChosen)
            ? null
            : responsible.value,
      }),
    )
  } catch (e) {
    error.value = shownError(e)
  } finally {
    running.value = false
  }
}
</script>

<style scoped lang="scss">
// колонки — во всю высоту тела окна
.mark-change {
  flex: 1 0 auto;
}
</style>
