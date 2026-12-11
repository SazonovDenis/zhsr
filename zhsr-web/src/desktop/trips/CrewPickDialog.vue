<template>
  <FormDialog
    v-model:show="show"
    min-height="xl"
    title="Поездная бригада"
    ok-text="Сохранить"
    width="80rem"
    :running="running"
    :error="error"
    @ok="save"
  >
    <FormSection columns="repeat(2, minmax(0, 1fr))">
      <FormField label="Рейс">
        <span class="crew-pick__value">{{ tripName }}</span>
      </FormField>
      <FormField label="Станция отправления">
        <span class="crew-pick__value">{{ station || t('не задана') }}</span>
      </FormField>
    </FormSection>

    <!-- начальник поезда и ПЭМ: «Список ФИО»; занятый в пересекающемся рейсе виден с пометкой, назначить его не даст сервер -->
    <FormSection columns="repeat(2, minmax(0, 1fr))">
      <FormField v-for="d in duties" :key="d.duty" :label="d.title" :title="dutyReason || undefined">
        <q-checkbox
          v-model="d.notRequired.value"
          dense
          :label="t(d.notRequiredText)"
          :disable="!!dutyReason"
          @update:model-value="d.notRequired.value && (d.model.value = null)"
        />
        <CbList
          v-model="d.model.value"
          single
          placeholder="Не назначен"
          :disabled="!!dutyReason || d.notRequired.value"
          :values="d.choices"
          :source="staffLoad"
        >
          <template #option="{ item }">
            <UserOption
              :name="item.text ?? ''"
              :me="isMe({ id: Number(item.id) })"
              :duty="t(d.title)"
              :place="(item.data?.busy as string | undefined) ?? ''"
            />
          </template>
        </CbList>
      </FormField>
    </FormSection>

    <!-- проводники: подпись — как подписи полей; отступ до таблицы — как у поля -->
    <div class="crew-pick__conductors">
      <FieldLabel>{{ t('Проводники') }}</FieldLabel>
      <div v-if="conductorReason" class="zs-sub">{{ conductorReason }}</div>
      <!-- поиск по ФИО и роли и категория «старший» — отбор в памяти; отметки скрытых фильтром сохраняются -->
      <!-- справа в том же ряду бледным — сколько назначено -->
      <PersonFilter v-model="personFilter">
        <span class="crew-pick__count">{{ countText }}</span>
      </PersonFilter>
      <!-- таблица, как в списке сотрудников; клик по строке отмечает или снимает -->
      <DataTable
        space-pick
        :columns="conductorColumns"
        :rows="conductorRows"
        row-key="id"
        :loading="loading"
        :empty="emptyText"
        class="crew-pick__table"
        @row-click="onRowClick($event as StaffRow)"
      />
    </div>
  </FormDialog>
</template>

<script setup lang="ts">
import { computed, provide, ref, shallowRef } from 'vue'

import type { StaffRow } from '@/api/staff'
import { fetchStaff } from '@/api/staff'
import type { ConductorCandidate, CrewMember, StaffCandidate } from '@/api/trips'
import { fetchConductorCandidates, fetchStaffCandidates, setTripCrew } from '@/api/trips'
import { t } from '@/boot/i18n'
import { provideBusy } from '@/shared/busy'
import CbList from '@/shared/components/choice/CbList.vue'
import FormDialog from '@/shared/components/dialog/FormDialog.vue'
import FieldLabel from '@/shared/components/form/FieldLabel.vue'
import FormField from '@/shared/components/form/FormField.vue'
import FormSection from '@/shared/components/form/FormSection.vue'
import PersonFilter from '@/shared/components/PersonFilter.vue'
import { emptyPersonFilter, personMatches } from '@/shared/components/personFilter'
import DataTable from '@/shared/components/table/DataTable.vue'
import UserOption from '@/shared/components/UserOption.vue'
import { dictManager } from '@/shared/dict/DictManager'
import { CrewDuty, RoleType } from '@/shared/constants/systemDicts'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import { formatDateTime } from '@/shared/format'
import { useLoad } from '@/shared/loadable'
import { roleReason } from '@/shared/roleReason'
import { tripRefText } from '@/shared/trips/tripRefText'
import { isMe, userName } from '@/shared/user'
import { staffColumns } from '../staff/staffColumns'
import CellCrewPick from './cells/CellCrewPick.vue'
import CellCrewPlan from './cells/CellCrewPlan.vue'
import { CREW_PICK } from './crewPick'

/**
 * Диалог «Поездная бригада» (Ф-РЕЙ-02, Ф-РЕЙ-06): сверху — рейс и станция отправления, ниже — начальник поезда и ПЭМ
 * (назначает планировщик вагонов) и проводники станции отправления и уже назначенные в рейс (набирает планировщик
 * проводников); назначенные отмечены. Начальник поезда и ПЭМ — строками «Списка ФИО» (UserOption), проводники —
 * таблицей с колонками списка сотрудников (staffColumns) и отметкой у ФИО; над таблицей — поиск по ФИО и роли и
 * категория «старший» (PersonFilter), отбор в памяти. Проводник, занятый в другом рейсе, показан,
 * если освободится к отправлению. Новые проводники попадают в
 * нераспределённые, снятые — уходят из бригады и с вагона. «Сохранить» записывает бригаду одной операцией.
 * Открывается через openDialog, результат — true.
 */
const props = defineProps<{
  tripId: number
  tripName: string
  station: string
  crew: CrewMember[]
  /** должности с отметкой «не требуется» (TripCrew.notRequired) */
  notRequired: number[]
}>()

const show = defineModel<boolean>('show', { default: false })
// ожидание диалога: спиннер в подвале (FormDialog) — на всю цепочку загрузок формы
const busy = provideBusy()
const emit = defineEmits<{ done: [saved: boolean] }>()

const memberOf = (duty: number) => props.crew.find((m) => m.crewDutyType === duty)?.usr ?? null

const dutyReason = computed(() =>
  roleReason([RoleType.WAGON_PLANNER], 'Начальника поезда и ПЭМ назначает планировщик вагонов'),
)
const conductorReason = computed(() =>
  roleReason([RoleType.CREW_PLANNER], 'Проводников рейса набирает планировщик проводников'),
)

const lnp = ref<number | null>(memberOf(CrewDuty.LNP)?.id ?? null)
const pem = ref<number | null>(memberOf(CrewDuty.PEM)?.id ?? null)
// отметка «не требуется»: у должности есть строка бригады без сотрудника
const lnpNotRequired = ref(props.notRequired.includes(CrewDuty.LNP))
const pemNotRequired = ref(props.notRequired.includes(CrewDuty.PEM))

// варианты начальника поезда и ПЭМ — свои выпадающие списки, форма их не ждёт; ошибка — в самом списке
const chiefs = shallowRef<StaffCandidate[]>([])
const pems = shallowRef<StaffCandidate[]>([])
const staffLoad = useLoad(async () => {
  const [a, b] = await Promise.all([
    fetchStaffCandidates(props.tripId, CrewDuty.LNP),
    fetchStaffCandidates(props.tripId, CrewDuty.PEM),
  ])
  chiefs.value = a
  pems.value = b
})
void staffLoad.run()

/** Занятость кандидата: «занят на рейсе … до …»; свободен — пусто. */
function staffBusy(c: StaffCandidate): string {
  if (!c.busyUntil) return ''
  return t('занят на рейсе {trip} до {until}', {
    trip: c.busyTrip ? tripRefText(c.busyTrip) : '',
    until: formatDateTime(c.busyUntil),
  })
}

const duties = computed(() => {
  const line = (
    duty: number,
    title: string,
    notRequiredText: string,
    list: StaffCandidate[],
    model: typeof lnp,
    notRequired: typeof lnpNotRequired,
  ) => {
    const member = memberOf(duty)
    const choices: { id: number; text: string; data?: Record<string, unknown> }[] = list.map((c) => ({
      id: c.id,
      text: userName(c),
      data: { busy: staffBusy(c) },
    }))
    // назначенный виден и если сейчас недоступен для выбора
    if (member && !choices.some((c) => c.id === member.id)) choices.unshift({ id: member.id, text: userName(member) })
    return { duty, title, notRequiredText, choices, model, notRequired }
  }
  return [
    line(CrewDuty.LNP, 'Начальник поезда', 'ЛНП не требуется', chiefs.value, lnp, lnpNotRequired),
    line(CrewDuty.PEM, 'ПЭМ', 'ПЭМ не требуется', pems.value, pem, pemNotRequired),
  ]
})

const candidates = shallowRef<ConductorCandidate[]>([])
const selected = ref<number[]>([])
const loading = ref(true)
const running = ref(false)
// ошибка формы: проверки (formError) или запроса (shownError, запрос второй строкой); null — ошибки нет
const error = ref<ShownError | null>(null)

// загрузка формы — сразу в setup и в счёт ожидания диалога: спиннер в подвале с первой отрисовки
void busy.run(async () => {
  try {
    const [list, staff] = await Promise.all([
      fetchConductorCandidates(props.tripId),
      fetchStaff(
        {
          search: '',
          organization: null,
          branch: null,
          section: null,
          trip: null,
          train: null,
          recent: false,
          createdFrom: null,
          createdTo: null,
        },
        null,
      ),
      // справочники для колонки «Местонахождение» списка сотрудников
      dictManager.prepareDicts('Station', 'Section', 'Depot', 'Organization', 'Branch', 'Category'),
    ])
    candidates.value = list
    staffRows.value = staff
    selected.value = list.filter((c) => c.assigned).map((c) => c.id)
  } catch (e) {
    error.value = shownError(e)
  } finally {
    loading.value = false
  }
})

function toggle(id: number) {
  if (candidates.value.find((c) => c.id === id)?.busy) return
  selected.value = selected.value.includes(id) ? selected.value.filter((x) => x !== id) : [...selected.value, id]
}

/** Сколько проводников назначено в рейс: не старших и старших. */
const countText = computed(() => {
  const senior = selected.value.filter((id) => candidates.value.find((c) => c.id === id)?.senior).length
  return t('Назначено в рейс: проводников {plain}, старших {senior}', {
    senior,
    plain: selected.value.length - senior,
  })
})

// поиск по ФИО и роли (с категорией) и категория «старший» над таблицей проводников
const personFilter = ref(emptyPersonFilter())

/** Роли и категория проводника строкой — по ним ищет фильтр. */
function rolesText(row: StaffRow): string {
  const roles = row.roles.map((id) => dictManager.getValue('Role', id))
  if (row.conductorCategory !== null) roles.push(dictManager.getValue('Category', row.conductorCategory))
  if (row.lnpCategory !== null) roles.push(dictManager.getValue('Category', row.lnpCategory))
  return roles.join(' ')
}

// строки проводников — строки списка сотрудников (GET /staff) для кандидатов, в порядке кандидатов, прошедшие фильтр
const staffRows = shallowRef<StaffRow[]>([])
const conductorRows = computed(() => {
  const byId = new Map(staffRows.value.map((r) => [r.id, r]))
  return candidates.value.flatMap((c) => {
    const row = byId.get(c.id)
    if (!row) return []
    return personMatches(personFilter.value, { name: row.fullName, duty: rolesText(row), senior: c.senior })
      ? [row]
      : []
  })
})

// колонки списка сотрудников без сортировки: первая — ФИО с отметкой выбора
// «Назначен»: рейс этого диалога — надпись «Назначен в этот рейс»
const conductorColumns = staffColumns().map((col) => {
  if (col.field === 'fullName') return { ...col, sortable: false, cell: CellCrewPick }
  if (col.field === 'station') return { ...col, sortable: false, width: 'minmax(15rem, 1.7fr)' }
  if (col.field === 'planTrip')
    return { ...col, sortable: false, title: 'Занятость', width: 'minmax(21rem, 2.5fr)', cell: CellCrewPlan }
  return { ...col, sortable: false }
})

provide(CREW_PICK, {
  tripId: props.tripId,
  isBusy: (id) => candidates.value.find((c) => c.id === id)?.busy ?? false,
  busy: (id) => {
    const c = candidates.value.find((x) => x.id === id)
    return c?.busyUntil ? { trip: c.busyTrip, until: c.busyUntil } : null
  },
  isPicked: (id) => selected.value.includes(id),
  toggle,
  reason: () => conductorReason.value,
})

function onRowClick(row: StaffRow) {
  if (!conductorReason.value) toggle(row.id)
}

// пусто — с причиной: фильтр никого не оставил или кандидаты — проводники депо станции отправления
const emptyText = computed(() =>
  candidates.value.length > 0
    ? t('Никто не найден')
    : props.station
      ? t('В депо станции {station} нет проводников', { station: props.station })
      : t('У маршрута рейса нет остановок: станция отправления не задана, проводников выбрать не из кого'),
)

async function save() {
  error.value = null
  running.value = true
  try {
    await setTripCrew(props.tripId, {
      lnp: lnpNotRequired.value ? null : lnp.value,
      pem: pemNotRequired.value ? null : pem.value,
      lnpNotRequired: lnpNotRequired.value,
      pemNotRequired: pemNotRequired.value,
      conductors: selected.value,
    })
    emit('done', true)
  } catch (e) {
    error.value = shownError(e)
  } finally {
    running.value = false
  }
}
</script>

<style scoped lang="scss">
// значение поля только для чтения — обычным текстом под подписью
.crew-pick__value {
  color: $zs-text;
  font-size: var(--zs-control-font-size);
}

// блок проводников занимает свободную высоту окна; подпись над таблицей — с отступом, как у поля (FormField)
.crew-pick__conductors {
  display: flex;
  flex: 1 1 0;
  flex-direction: column;
  gap: 0.4rem;
  min-height: 0;
}

// сколько назначено — бледным, обычным начертанием
.crew-pick__count {
  color: $zs-text-faint;
  font-weight: 400;
  white-space: nowrap;
}

.crew-pick__table {
  flex: 1 1 0;
  min-height: 0;
}
</style>
