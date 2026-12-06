<template>
  <FormDialog
    v-model:show="show"
    min-height="xl"
    :title="isLnp ? 'Смена начальника поезда' : 'Смена ПЭМ'"
    ok-text="Сохранить"
    width="40rem"
    :running="running"
    :error="error"
    @ok="save"
  >
    <!-- план — до отправления, факт — после: какой из них, определяет статус рейса; время плана подставлено и не правится -->
    <div class="row items-center q-gutter-md">
      <CbSegment :model-value="kind" single required :values="kinds" />
      <div class="row no-wrap items-center">
        <FieldLabel class="q-mr-sm">{{ t('Назначить с') }}</FieldLabel>
        <fieldset :disabled="kind === 'plan'" class="duties-dialog__time q-pa-none q-ma-none">
          <DatePicker
            :model-value="shownTime"
            with-time
            date-text="Назначить с"
            @update:model-value="factTime = $event"
          />
        </fieldset>
      </div>
    </div>
    <div v-if="planText" class="zs-sub">{{ planText }}</div>
    <div v-if="data?.readonlyReason" class="zs-sub">{{ data.readonlyReason }}</div>

    <template v-if="data">
      <!-- кто на должности сейчас; кого назначить — ниже -->
      <GroupTitle>{{ currentNote.label }}</GroupTitle>
      <div class="duties-dialog__current">
        {{ currentNote.text }}
        <!-- ошибочное назначение отменяют и записывают верное -->
        <q-btn
          v-if="currentNote.undoable"
          unelevated
          outline
          no-caps
          color="primary"
          class="zs-soft-border q-ml-sm"
          :label="t('Отменить назначение')"
          :disable="running || !!data.readonlyReason"
          :title="data.readonlyReason || undefined"
          @click="undo"
        />
      </div>
      <GroupTitle>{{ t(isLnp ? 'Новый начальник поезда' : 'Новый ПЭМ') }}</GroupTitle>
      <CrewDutyList
        :candidates="data.candidates"
        :stations="data.stations"
        :stop-times="data.stopTimes"
        :duty="duty"
        :selected="selected"
        class="duties-dialog__list"
        @pick="selected = $event"
      />
    </template>
  </FormDialog>
</template>

<script setup lang="ts">
import { date } from 'quasar'
import { computed, ref, shallowRef } from 'vue'

import type { TripCrewDuties } from '@/api/trips'
import { cancelTripCrewDutiesChange, fetchTripCrewDuties, saveTripCrewDuties } from '@/api/trips'
import { t } from '@/boot/i18n'
import { provideBusy } from '@/shared/busy'
import type { ChoiceItem } from '@/shared/components/choice/choice'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import FormDialog from '@/shared/components/dialog/FormDialog.vue'
import FieldLabel from '@/shared/components/form/FieldLabel.vue'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import DatePicker from '@/shared/components/period/DatePicker.vue'
import { CrewDuty } from '@/shared/constants/systemDicts'
import { dictManager } from '@/shared/dict/DictManager'
import type { ShownError } from '@/shared/errors'
import { formError, shownError } from '@/shared/errors'
import { formatDateTime, isoDateTime } from '@/shared/format'
import CrewDutyList from '@/shared/trips/CrewDutyList.vue'
import { dutyCurrent } from '@/shared/trips/crewDuties'
import { factTimeError } from '@/shared/trips/tripResponsibles'
import { userName } from '@/shared/user'

/**
 * Диалог смены начальника поезда или ПЭМ рейса — одной должности duty (CrewDuty.LNP или CrewDuty.PEM); открывается
 * ссылкой «Изменить» напротив ФИО в панели рейса. Сверху — «План» или «Факт» (по статусу рейса: до отправления план,
 * после — факт) и время «Назначить с»: у плана — плановое отправление, не правится; у факта — введённое (по умолчанию —
 * сейчас), проверка при сохранении. Ниже — «Текущий …: ФИО» и выбор нового (CrewDutyList: «Бригада», «Сотрудники
 * станции», «Поиск»; «Не назначен» — снять без замены). Вторая должность остаётся как есть. Меняют начальник поезда
 * этого рейса, планировщик вагонов и администратор; нет права — только просмотр, причина над списком. У факта —
 * «Отменить последнюю смену»: прежние снова на должностях. Открывается через openDialog, результат — true.
 */
const props = defineProps<{ tripId: number; duty: number }>()

const show = defineModel<boolean>('show', { default: false })
const emit = defineEmits<{ done: [saved: boolean] }>()
// ожидание диалога: спиннер в подвале (FormDialog) — на всю цепочку загрузок
const busy = provideBusy()

const data = shallowRef<TripCrewDuties | null>(null)
// выбранный на должность: id сотрудника, null — не назначен
const selected = ref<number | null>(null)
// значение DatePicker — время браузера без пояса, на сервер уходит с поясом
const factTime = ref<string | null>(date.formatDate(new Date(), 'YYYY-MM-DDTHH:mm'))
const running = ref(false)
const error = ref<ShownError | null>(null)

const isLnp = computed(() => props.duty === CrewDuty.LNP)
const kind = computed(() => (data.value?.plan === false ? 'fact' : 'plan'))
const kinds = computed<ChoiceItem[]>(() => [
  { id: 'plan', text: 'План', disabled: kind.value !== 'plan' },
  { id: 'fact', text: 'Факт', disabled: kind.value !== 'fact' },
])

/** Время в поле: у плана — плановое отправление, у факта — введённое. */
const shownTime = computed(() =>
  kind.value === 'fact' || !data.value
    ? factTime.value
    : date.formatDate(new Date(data.value.plannedDt), 'YYYY-MM-DDTHH:mm'),
)
const planText = computed(() =>
  kind.value === 'plan' && data.value
    ? t('План — с планового отправления {at}', { at: formatDateTime(data.value.plannedDt) })
    : '',
)

/** Должность сейчас: кто на ней. */
const current = computed(() => data.value?.duties.find((d) => d.crewDutyType === props.duty) ?? null)
const currentName = computed(() => (current.value?.usr ? userName(current.value.usr) : t('не назначен')))
const currentNote = computed(() => dutyCurrent(data.value!, props.duty, currentName.value))
const currentId = (duty: number) => data.value?.duties.find((d) => d.crewDutyType === duty)?.usr?.id ?? null

// справочник должностей — до первой отрисовки названий
void busy.run(async () => {
  try {
    const [d] = await Promise.all([
      fetchTripCrewDuties(props.tripId),
      dictManager.prepareDicts('CrewDuty', 'Station', 'Role'),
    ])
    data.value = d
    selected.value = current.value?.usr?.id ?? null
  } catch (e) {
    error.value = shownError(e)
  }
})

/** Отменить последнюю смену: прежние снова на должностях; диалог закрывается. */
async function undo() {
  running.value = true
  error.value = null
  try {
    await cancelTripCrewDutiesChange(props.tripId)
    emit('done', true)
  } catch (e) {
    error.value = shownError(e)
  } finally {
    running.value = false
  }
}

async function save() {
  const d = data.value
  if (!d) return
  if (d.readonlyReason) {
    error.value = formError(d.readonlyReason)
    return
  }
  if (selected.value === currentId(props.duty)) {
    error.value = formError(t(isLnp.value ? 'Начальник поезда не изменён' : 'ПЭМ не изменён'))
    return
  }
  const timeError = d.plan ? '' : factTimeError(factTime.value)
  if (timeError) {
    error.value = formError(timeError)
    return
  }
  running.value = true
  error.value = null
  try {
    const at = d.plan || !factTime.value ? null : isoDateTime(new Date(factTime.value))
    const lnp = isLnp.value ? selected.value : currentId(CrewDuty.LNP)
    const pem = isLnp.value ? currentId(CrewDuty.PEM) : selected.value
    await saveTripCrewDuties(props.tripId, at, lnp, pem)
    emit('done', true)
  } catch (e) {
    error.value = shownError(e)
  } finally {
    running.value = false
  }
}
</script>

<style scoped lang="scss">
// своя рамка и поля fieldset убраны
.duties-dialog__time {
  min-width: 0;
  border: 0;

  &:disabled {
    opacity: 0.6;
  }
}

// список занимает остаток высоты диалога; прокручивается только он, вкладки и поиск стоят на месте
.duties-dialog__list {
  flex: 1 1 0;
  min-height: 0;
}
</style>
