<template>
  <PwaPage :back="goBack" :title="t(isLnp ? 'Смена начальника поезда' : 'Смена ПЭМ')" :subtitle="subtitle" fill>
    <!-- прогресс шагов — у нижнего края шапки -->
    <template #bottom>
      <div class="duties__bars q-px-sm">
        <span v-for="i in 2" :key="i" class="duties__bar" :class="{ 'duties__bar--on': i - 1 <= step }" />
      </div>
    </template>
    <ErrorBox v-if="error" :error="error" :retry="data ? null : load" />
    <LoadSpinner v-if="busy.active.value" />

    <!-- шаг 1: должности и кто на них; касание — выбор в листе снизу -->
    <template v-if="data && step === 0">
      <div v-if="!isOnline" class="duties__muted">{{ t('Для действия нужна связь') }}</div>
      <div v-if="data.readonlyReason" class="duties__muted">{{ data.readonlyReason }}</div>
      <!-- кто на должности сейчас; кого назначить — в строке ниже -->
      <GroupTitle>{{ currentNote.label }}</GroupTitle>
      <div class="duties__current">
        {{ currentNote.text }}
        <!-- ошибочное назначение отменяют и записывают верное -->
        <q-btn
          v-if="currentNote.undoable"
          unelevated
          outline
          no-caps
          color="ink"
          class="zs-pwa-btn zs-soft-border q-mt-sm"
          :label="t('Отменить назначение')"
          :disable="running || !isOnline || !!data.readonlyReason"
          @click="undo"
        />
      </div>
      <div class="duties__list">
        <button
          v-for="r in rows"
          :key="r.duty"
          type="button"
          class="duties__row q-py-sm q-px-md"
          :disabled="!!data.readonlyReason"
          @click="openPick"
        >
          <span class="duties__title">{{ r.title }}</span>
          <UserOption
            :name="r.name || t('Не назначен')"
            :me="r.me"
            :plain="!r.name"
            :place="r.changed ? t('изменено') : ''"
            no-duty
          />
        </button>
      </div>
    </template>

    <!-- шаг 2: с какого времени и итог — кого назначили и кого сняли -->
    <template v-if="data && step === 1">
      <div v-if="!isOnline" class="duties__muted">{{ t('Для действия нужна связь') }}</div>
      <div class="duties__field">
        <FieldLabel>{{ t('Назначить с') }}</FieldLabel>
        <!-- у плана время — плановое отправление, не правится -->
        <fieldset :disabled="data.plan" class="duties__time q-pa-none q-ma-none">
          <DatePicker :model-value="shownTime" with-time date-text="Назначить с" @update:model-value="time = $event" />
        </fieldset>
      </div>
      <div class="duties__list duties__list--main q-pa-md">
        <div v-for="g in summary" :key="g.title" class="duties__group">
          <GroupTitle>{{ t(g.title) }}</GroupTitle>
          <div class="duties__pairs">
            <template v-for="l in g.lines" :key="l.key">
              <span>{{ l.name }}</span>
              <span>{{ l.duty }}</span>
            </template>
          </div>
        </div>
      </div>
    </template>

    <template #bar>
      <BottomBar :actions="navActions" @action="(key) => (key === 'back' ? back() : next())" />
    </template>

    <!-- выбор сотрудника на должность: «Бригада» / «Сотрудники станции» / «Поиск» -->
    <BottomSheet v-model:show="pickOpen" :title="pickTitle">
      <CrewDutyList
        v-if="data"
        :candidates="data.candidates"
        :stations="data.stations"
        :stop-times="data.stopTimes"
        :duty="props.duty"
        :selected="draft[props.duty] ?? null"
        @pick="applyPick"
      />
      <template #buttons>
        <q-btn
          unelevated
          outline
          no-caps
          color="ink"
          class="duties__sheet-btn zs-pwa-btn zs-soft-border"
          :label="t('Отмена')"
          @click="pickOpen = false"
        />
      </template>
    </BottomSheet>
  </PwaPage>
</template>

<script setup lang="ts">
import { date, Notify } from 'quasar'
import { computed, ref, shallowRef } from 'vue'
import { useRouter } from 'vue-router'

import type { TripCrewDuties } from '@/api/trips'
import { cancelTripCrewDutiesChange, fetchTripCrewDuties, saveTripCrewDuties } from '@/api/trips'
import { t } from '@/boot/i18n'
import { provideBusy } from '@/shared/busy'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import LoadSpinner from '@/shared/components/LoadSpinner.vue'
import FieldLabel from '@/shared/components/form/FieldLabel.vue'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import DatePicker from '@/shared/components/period/DatePicker.vue'
import UserOption from '@/shared/components/UserOption.vue'
import { CrewDuty } from '@/shared/constants/systemDicts'
import { dictManager } from '@/shared/dict/DictManager'
import type { ShownError } from '@/shared/errors'
import { formError, shownError } from '@/shared/errors'
import { isoDateTime } from '@/shared/format'
import { isOnline } from '@/shared/network'
import CrewDutyList from '@/shared/trips/CrewDutyList.vue'
import { crewDutiesDraft, crewDutyChanges, dutyCurrent } from '@/shared/trips/crewDuties'
import { factTimeError } from '@/shared/trips/tripResponsibles'
import { isMe, userName } from '@/shared/user'
import type { BottomBarAction } from '../components/BottomBar.vue'
import BottomBar from '../components/BottomBar.vue'
import BottomSheet from '../components/BottomSheet.vue'
import PwaPage from '../components/PwaPage.vue'

/**
 * Смена начальника поезда или ПЭМ рейса (одной должности duty) на телефоне — в 2 шага; открывается ссылкой «Изменить»
 * напротив ФИО в карточке бригады. Шаг 1: «Текущий …: ФИО» и строка должности; касание — выбор в листе снизу
 * (CrewDutyList: «Бригада», «Сотрудники станции», «Поиск» по ФИО среди всех; «Не назначен» — снять без замены); «Далее» —
 * когда есть изменения. Шаг 2: «Назначить с» — время смены (по умолчанию — сейчас; у плана, пока рейс не отправился, —
 * плановое отправление, не правится) и итог «Назначены» и «Сняты»; «Назад» и «Назначить». После отправления под списком —
 * «Отменить последнюю смену». Нужна связь.
 */
const props = defineProps<{ id: string; duty: number }>()

const router = useRouter()
// общее ожидание страницы: спиннер на месте содержимого — на всю цепочку загрузок
const busy = provideBusy()
const data = shallowRef<TripCrewDuties | null>(null)
const draft = ref<Record<number, number | null>>({})
const subtitle = ref('')
const error = ref<ShownError | null>(null)
const running = ref(false)
// значение DatePicker — время браузера без пояса, на сервер уходит с поясом
const time = ref<string | null>(date.formatDate(new Date(), 'YYYY-MM-DDTHH:mm'))
const step = ref(0)
const pickOpen = ref(false)
const isLnp = computed(() => props.duty === CrewDuty.LNP)

const changes = computed(() => (data.value ? crewDutyChanges(data.value, draft.value) : []))
const titleOf = (d: number) => dictManager.getValue('CrewDuty', d)
const pickTitle = computed(() => titleOf(props.duty))
const currentOf = (d: number) => data.value?.duties.find((x) => x.crewDutyType === d)?.usr ?? null
const currentName = computed(() => {
  const u = currentOf(props.duty)
  return u ? userName(u) : t('не назначен')
})
const currentNote = computed(() => dutyCurrent(data.value!, props.duty, currentName.value))

/** Фамилия и инициалы сотрудника id: из кандидатов или текущих на должностях. */
function nameOf(id: number | null): string {
  if (id === null || !data.value) return ''
  const c = data.value.candidates.find((x) => x.id === id) ?? data.value.duties.find((d) => d.usr?.id === id)?.usr
  return c ? userName(c) : String(id)
}

const rows = computed(() =>
  (data.value?.duties ?? [])
    .filter((d) => d.crewDutyType === props.duty)
    .map((d) => {
      const id = draft.value[d.crewDutyType] ?? null
      return {
        duty: d.crewDutyType,
        title: titleOf(d.crewDutyType),
        name: nameOf(id),
        me: id !== null && isMe({ id }),
        changed: id !== (d.usr?.id ?? null),
      }
    }),
)

function openPick() {
  pickOpen.value = true
}

function applyPick(id: number | null) {
  draft.value = { ...draft.value, [props.duty]: id }
  pickOpen.value = false
}

/** Время в поле «Назначить с»: у плана — плановое отправление, у факта — введённое. */
const shownTime = computed(() =>
  !data.value?.plan ? time.value : date.formatDate(new Date(data.value.plannedDt), 'YYYY-MM-DDTHH:mm'),
)

/** Итог второго шага: кого назначили и кого сняли — по должностям. */
const summary = computed(() => {
  const added: { key: string; name: string; duty: string }[] = []
  const removed: { key: string; name: string; duty: string }[] = []
  for (const d of data.value?.duties ?? []) {
    const now = draft.value[d.crewDutyType] ?? null
    const was = d.usr?.id ?? null
    if (now === was) continue
    if (now !== null) added.push({ key: `a${d.crewDutyType}`, name: nameOf(now), duty: titleOf(d.crewDutyType) })
    if (was !== null) removed.push({ key: `r${d.crewDutyType}`, name: nameOf(was), duty: titleOf(d.crewDutyType) })
  }
  return [
    { title: 'Назначены:', lines: added },
    { title: 'Сняты:', lines: removed },
  ].filter((g) => g.lines.length > 0)
})

const navActions = computed<BottomBarAction[]>(() =>
  step.value === 0
    ? [
        { key: 'back', title: 'Отмена', align: 'left' },
        {
          key: 'next',
          title: 'Далее',
          kind: 'primary',
          disabled: !data.value || !!data.value.readonlyReason || changes.value.length === 0,
        },
      ]
    : [
        { key: 'back', title: 'Назад', align: 'left' },
        {
          key: 'next',
          title: 'Назначить',
          kind: 'primary',
          loading: running.value,
          disabled: !isOnline.value || (!data.value?.plan && !time.value),
        },
      ],
)

function back() {
  if (step.value === 0) goBack()
  else step.value = 0
}

function next() {
  if (step.value === 0) step.value = 1
  else void save()
}

function goBack() {
  if (window.history.state?.back) router.back()
  else void router.push({ name: 'pwa-home' })
}

async function load() {
  error.value = null
  try {
    const [d] = await busy.run(
      Promise.all([fetchTripCrewDuties(Number(props.id)), dictManager.prepareDicts('CrewDuty', 'Station', 'Role')]),
    )
    data.value = d
    draft.value = crewDutiesDraft(d)
  } catch (e) {
    error.value = shownError(e)
  }
}

/** Отменить последнюю смену: прежние снова на должностях; страница перечитывается. */
async function undo() {
  running.value = true
  error.value = null
  try {
    const d = await cancelTripCrewDutiesChange(Number(props.id))
    data.value = d
    draft.value = crewDutiesDraft(d)
    Notify.create({ message: t('Последняя смена отменена'), position: 'bottom' })
  } catch (e) {
    error.value = shownError(e)
  } finally {
    running.value = false
  }
}

async function save() {
  const d = data.value
  if (!d || (!d.plan && !time.value)) return
  const timeError = d.plan ? '' : factTimeError(time.value)
  if (timeError) {
    error.value = formError(timeError)
    return
  }
  running.value = true
  error.value = null
  try {
    const at = d.plan || !time.value ? null : isoDateTime(new Date(time.value))
    await saveTripCrewDuties(d.trip, at, draft.value[CrewDuty.LNP] ?? null, draft.value[CrewDuty.PEM] ?? null)
    Notify.create({ message: t(isLnp.value ? 'Начальник поезда изменён' : 'ПЭМ изменён'), position: 'bottom' })
    goBack()
  } catch (e) {
    error.value = shownError(e)
  } finally {
    running.value = false
  }
}

void load()
</script>

<style scoped lang="scss">
.duties__list {
  display: flex;
  flex-direction: column;
  overflow: hidden;
  border: 0.0625rem solid $zs-border;
  border-radius: 0.3rem;
  background: #fff;
}

// итог занимает оставшуюся высоту и прокручивается
.duties__list--main {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
}

.duties__row {
  display: flex;
  flex-direction: column;
  gap: 0.2rem;
  min-height: 3.3rem;
  border: 0;
  border-top: 0.0625rem solid $zs-border-row;
  background: #fff;
  color: $zs-text;
  font: inherit;
  text-align: left;
  cursor: pointer;

  &:first-child {
    border-top: 0;
  }
}

.duties__title {
  color: $zs-text-muted;
  font-size: 0.8rem;
}

.duties__bars {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 0.3rem;
}

.duties__bar {
  height: 0.2rem;
  border-radius: 0.1rem;
  background: $zs-border;

  // пройденные шаги и текущий — цветом кнопки
  &--on {
    background: $primary;
  }
}

.duties__time {
  min-width: 0;
  border: 0;

  &:disabled {
    opacity: 0.6;
  }
}

.duties__group {
  display: flex;
  flex-direction: column;
  gap: 0.5rem;

  & + & {
    margin-top: 1rem;
  }
}

// ФИО — каждое своей строкой, должность — колонкой вровень
.duties__pairs {
  display: grid;
  grid-template-columns: minmax(0, max-content) max-content;
  gap: 0.3rem 1.2rem;
}

.duties__sheet-btn {
  flex: 1;
}

.duties__muted {
  color: $zs-text-muted;
  font-size: 0.8rem;
}

.duties__field {
  display: flex;
  flex-direction: column;
  gap: 0.5rem;
}
</style>
