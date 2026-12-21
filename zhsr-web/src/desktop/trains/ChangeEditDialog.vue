<template>
  <FormDialog
    v-model:show="show"
    min-height="lg"
    :title="title"
    ok-text="Сохранить"
    :width="withResponsible ? '75rem' : '60rem'"
    :running="running"
    :error="error"
    @ok="save"
  >
    <!-- план прицепки или отцепки: что будет мешать планам вагона, если сохранить -->
    <template v-if="!plan || problemRows.length > 0" #warnings>
      <WagonProblemList v-if="plan" :rows="problemRows" strip />
      <template v-else>{{ t('У факта исправляются только основания и примечания.') }}</template>
    </template>
    <div class="change-edit row no-wrap q-gutter-x-md">
      <!-- слева — поля записи -->
      <div class="change-edit__left col column no-wrap">
        <FormField v-if="!seqChange" label="Вагон">
          <WagonOption
            :number="change.wagon!.number"
            :type="dictManager.getValue('WagonType', change.wagon!.wagonType)"
          />
        </FormField>
        <!-- план и факт — те же поля, что при прицепке и отцепке, заполненные значениями записи. План правится целиком, вид —
             только «Планом»; у факта правятся только основания: время и место факта меняют журналы вагона -->
        <ChangeWhereFields
          ref="whereEl"
          :card="card"
          :groups="groups"
          :trip-route="change.tripRoute?.id ?? null"
          :fact-allowed="!plan"
          :attach="attach"
          :at="change.dt"
          :plan="plan"
          :initial="initial"
          :fact="plan ? null : change"
          :train-wagon-seq="seqChange"
        >
          <!-- номер прицепки: у плана правится, у факта — только виден -->
          <template #after-position>
            <FormField label="Номер в составе">
              <TextInput v-if="plan" v-model="num" mono inputmode="numeric" width="14rem" placeholder="по порядку" />
              <div v-else class="change-fact__value">{{ change.num }}</div>
            </FormField>
          </template>
        </ChangeWhereFields>
        <FormField v-if="seqChange" label="Порядок и нумерация вагонов">
          <div class="change-fact__value">{{ seqNumText(change) }}</div>
        </FormField>
        <ErrorBox v-if="problemsError" :error="problemsError" />
      </div>
      <!-- план: выбранные заранее ответственные — столбцом справа во всю высоту окна, той же таблицей, что на экранах
           прицепки и отцепки -->
      <CouplingResponsibles
        v-if="withResponsible"
        v-model="responsible.choice.value"
        :reason="responsible.reason.value"
        :station="whereEl?.targetStation ?? null"
        :trip="responsible.trip.value"
        :crew-only="responsible.crewOnly.value"
      />
    </div>
  </FormDialog>
</template>

<script setup lang="ts">
import { computed, ref, useTemplateRef } from 'vue'

import type { TripComposition, CompositionChange } from '@/api/composition'
import { editChange } from '@/api/composition'
import { t } from '@/boot/i18n'
import { provideBusy } from '@/shared/busy'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import FormDialog from '@/shared/components/dialog/FormDialog.vue'
import FormField from '@/shared/components/form/FormField.vue'
import TextInput from '@/shared/components/form/TextInput.vue'
import WagonOption from '@/shared/components/WagonOption.vue'
import { dictManager } from '@/shared/dict/DictManager'
import type { ShownError } from '@/shared/errors'
import { formError, shownError } from '@/shared/errors'
import { useWagonProblems } from '@/shared/trains/useWagonProblems'
import WagonProblemList from '@/shared/trains/WagonProblemList.vue'
import { isAttach, isSeq, isWaiting, seqNumText } from '@/shared/trains/trainJournal'
import { parseNum } from '@/shared/trains/wagonNums'
import type { StopGroup } from './attach'
import type { ChangeInitial } from './changeWhere'
import ChangeWhereFields from './ChangeWhereFields.vue'
import CouplingResponsibles from './CouplingResponsibles.vue'
import { useCouplingResponsible } from './couplingResponsible'

/**
 * Исправление записи журнала состава рейса (Ф-ПОЕ-02). Ожидающий план — целиком: остановка маршрута рейса, плановое
 * время, у прицепки позиция и номер в составе, основания — теми же полями, что при прицепке и отцепке (ChangeWhereFields), заполненными
 * значениями плана; план порядка и нумерации исправляет TrainWagonSeqDialog. Факт — те же поля ChangeWhereFields, доступны только основания и примечания; у порядка и нумерации ниже — порядок и номера вагонов. Проверки — на сервере. Открывается через openDialog,
 * результат — состав рейса после изменения.
 */
const props = defineProps<{ card: TripComposition; change: CompositionChange; groups: StopGroup[] }>()

const show = defineModel<boolean>('show', { default: false })
// ожидание диалога: спиннер в подвале (FormDialog)
provideBusy()
const emit = defineEmits<{ done: [card: TripComposition] }>()

const plan = computed(() => isWaiting(props.change))
const attach = computed(() => isAttach(props.change))
const seqChange = computed(() => isSeq(props.change))
// ответственных выбирают в плане прицепки или отцепки
const withResponsible = computed(() => plan.value && !seqChange.value)
const title = computed(() => {
  if (isSeq(props.change)) return t('Основания порядка и нумерации вагонов')
  return t(
    plan.value
      ? attach.value
        ? 'Исправить план прицепки вагона {n}'
        : 'Исправить план отцепки вагона {n}'
      : attach.value
        ? 'Основания прицепки вагона {n}'
        : 'Основания отцепки вагона {n}',
    { n: props.change.wagon!.number },
  )
})

const initial: ChangeInitial = {
  time: props.change.dt,
  tripRoute: props.change.tripRoute?.id ?? 0,
  routeStation: props.change.routeStation,
  seq: props.change.seq,
  comment: props.change.comment ?? '',
  wagon: props.change.wagon?.id ?? 0,
}

const whereEl = useTemplateRef<InstanceType<typeof ChangeWhereFields>>('whereEl')
const { rows: problemRows, error: problemsError } = useWagonProblems(() => {
  const where = whereEl.value
  if (!plan.value || isSeq(props.change) || !where || !props.change.tripRoute) return null
  return {
    tripRoute: props.change.tripRoute.id,
    wagons: [props.change.wagon!.id],
    changeType: props.change.changeType,
    fact: false,
    time: where.moment,
    routeStation: where.routeStation,
    plan: props.change.id,
  }
})
const responsible = useCouplingResponsible(
  () => whereEl.value,
  isAttach(props.change),
  () => props.change.tripRoute?.trip ?? null,
)
// выбранные в плане отмечены
responsible.choice.value = props.change.responsibleUsrs.map((u) => u.id)
const num = ref(String(props.change.num ?? ''))
const running = ref(false)
// ошибка формы: проверки (formError) или запроса (shownError, запрос второй строкой); null — ошибки нет
const error = ref<ShownError | null>(null)

async function save() {
  let body
  if (plan.value) {
    const choice = whereEl.value?.build()
    if (!choice) return
    if (typeof choice === 'string') {
      error.value = formError(choice)
      return
    }
    const chosenNum = attach.value ? parseNum(num.value) : null
    if (chosenNum === undefined) {
      error.value = formError(t('Номер в составе — число от 1'))
      return
    }
    body = {
      ...choice,
      wagons: [],
      ...(attach.value ? { nums: [chosenNum] } : {}),
      fact: false,
      responsibleUsrs: responsible.usrs(),
    }
  } else {
    body = {
      wagons: [],
      fact: true,
      time: null,
      routeStation: null,
      seq: null,
      comment: whereEl.value!.state.comment.trim(),
      responsibleUsrs: [],
    }
  }
  error.value = null
  running.value = true
  try {
    emit('done', await editChange(props.change, body))
  } catch (e) {
    error.value = shownError(e)
  } finally {
    running.value = false
  }
}
</script>

<style scoped lang="scss">
// колонки — во всю высоту тела окна
.change-edit {
  flex: 1 0 auto;
}

.change-edit__left {
  gap: 1rem;
  min-width: 0;
}

.change-fact__value {
  color: $zs-text;
  font-weight: 400;
}
</style>
