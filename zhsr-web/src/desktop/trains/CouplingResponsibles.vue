<template>
  <!-- столбец целиком: ширину, черту слева и прокрутку задаёт он сам; высоту — соседи по строке -->
  <div class="coupling-resp">
    <div class="coupling-resp__scroll q-pl-md">
      <div class="column no-wrap q-gutter-y-sm">
        <GroupTitle>{{ t('Ответственные за вагоны') }}</GroupTitle>
        <div v-if="reason" class="coupling-resp__muted">{{ t(reason) }}</div>
        <template v-else>
          <!-- отмеченные в другой группе остаются отмеченными -->
          <CbSegment v-if="!crewOnly" v-model="group" single required :values="GROUPS" class="coupling-resp__groups" />
          <LoadSpinner v-if="load.loading && candidates.length === 0" size="1.5rem" />
          <ErrorBox v-else-if="load.error" :error="load.error" :retry="load.run" />
          <!-- в группе никого — пустой таблицы нет, только подпись -->
          <CheckList v-else-if="items.length" :columns="columns" :items="items" :selected="model" @toggle="toggle" />
          <div v-if="emptyText" class="coupling-resp__muted">{{ t(emptyText) }}</div>
        </template>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'

import { t } from '@/boot/i18n'
import CheckList from '@/shared/components/CheckList.vue'
import type { ChoiceItem } from '@/shared/components/choice/choice'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import { useDialogEdit } from '@/shared/components/dialog/dialogEdit'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import LoadSpinner from '@/shared/components/LoadSpinner.vue'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import CellPersonName from '@/shared/components/table/CellPersonName.vue'
import type { PersonItem } from '@/shared/components/table/CellPersonName.vue'
import { defineColumns } from '@/shared/components/table/types'
import { useLoad } from '@/shared/loadable'
import { isMe } from '@/shared/user'
import type { ResponsibleCandidate } from '@/shared/wagons/responsible'
import { candidateDuty, fetchResponsibles } from '@/shared/wagons/responsible'

/**
 * Ответственные за вагоны таблицей с галочками — готовым правым столбцом (ставится последним в строку «.row.no-wrap»,
 * своей обёртки и стилей вызывающему не нужно; длинный список прокручивается в столбце): на экранах прицепки и отцепки (общие для всех отмеченных
 * вагонов), окна исправления плана (ChangeEditDialog) и отметки его исполнения (MarkChangeDialog). Кандидаты — бригада рейса trip и сотрудники депо станции остановки station. v-model — id отмеченных;
 * никого — ответственных нет. Переключатель «Поездная бригада» / «Сотрудники станции» показывает одну из групп; в пустой
 * группе под таблицей написано почему.
 *
 * @prop reason   почему ответственных здесь не выбирают — на русском; пусто — выбирают
 * @prop crewOnly выбирают только из поездной бригады: переключателя групп нет
 */
const props = defineProps<{
  reason: string
  station: number | null
  trip: number | null
  crewOnly: boolean
}>()

const model = defineModel<number[]>({ default: () => [] })

const candidates = shallowRef<ResponsibleCandidate[]>([])
/** От чего зависят кандидаты — одной строкой. */
const paramsKey = () => JSON.stringify([props.reason, props.station, props.trip, props.crewOnly])
/** Для чего шла последняя загрузка. */
let requested = ''
/** Для чего загружены candidates; пусто — ещё не загружены. */
const loaded = ref('')
const load = useLoad(async () => {
  const key = (requested = paramsKey())
  const list = props.reason ? [] : await fetchResponsibles(props.station, props.trip)
  // пока шла загрузка, выбор изменился: ответ устарел, отметки по нему не снимаются
  if (key !== paramsKey()) return
  loaded.value = key
  candidates.value = props.crewOnly ? list.filter((c) => c.crewDutyType !== null) : list
  // отмеченные, которых на этой станции назначить нельзя, снимаются
  const picked = model.value
  if (!props.reason) {
    const rest = picked.filter((id) => candidates.value.some((c) => c.id === id))
    if (rest.length !== picked.length) model.value = rest
  }
})
/**
 * Загрузить кандидатов. Во время идущей загрузки load.run новую не начинает: изменившееся за это время грузится после
 * неё.
 */
async function reload() {
  await load.run()
  if (requested !== paramsKey()) await reload()
}
watch(paramsKey, () => void reload(), { immediate: true })

type Group = 'conductors' | 'station'
const group = ref<Group>('conductors')
const GROUPS: ChoiceItem[] = [
  { id: 'conductors', text: 'Поездная бригада' },
  { id: 'station', text: 'Сотрудники станции' },
]
// выбирают только из бригады — показана бригада
watch(
  () => props.crewOnly,
  (only) => {
    if (only) group.value = 'conductors'
  },
)
/** Сотрудники группы: член бригады — в «Поездная бригада», даже если он и сотрудник станции. */
const groupCandidates = computed(() =>
  candidates.value.filter((c) =>
    group.value === 'station' ? c.depotStaff && c.crewDutyType === null : c.crewDutyType !== null,
  ),
)
/** Почему в группе никого нет; пусто — есть кого назначить или список ещё не загружен. */
const emptyText = computed(() => {
  if (load.loading || load.error || loaded.value !== paramsKey() || groupCandidates.value.length) return ''
  return group.value === 'station' ? 'Нет сотрудников станции' : 'Бригада рейса не назначена'
})

const items = computed<PersonItem[]>(() =>
  groupCandidates.value.map((c) => ({ id: c.id, name: c.name, me: isMe(c), duty: candidateDuty(c) })),
)

const columns = defineColumns<PersonItem>([
  { field: 'name', title: 'Сотрудник', width: 'minmax(0, 1.4fr)', cell: CellPersonName },
  { field: 'duty', title: 'Должность', width: 'minmax(0, 1fr)' },
])

// отметка — ввод: убирает ошибку экрана
const edited = useDialogEdit()

function toggle(id: number) {
  edited()
  model.value = model.value.includes(id) ? model.value.filter((x) => x !== id) : [...model.value, id]
}
</script>

<style scoped lang="scss">
.coupling-resp {
  position: relative;
  flex: none;
  width: 22rem;
  // список внутри высоты столбцу не даёт: без наименьшей высоты в родителе, который его не растягивает, столбец
  // пропадает целиком
  min-height: 18rem;
  border-left: 0.1rem solid $zs-border;
}

// столбец не растит родителя: список прокручивается внутри
.coupling-resp__scroll {
  position: absolute;
  inset: 0;
  overflow-y: auto;
}

// на экране уже 1300px столбец уже на 20%, как правая панель
@media (max-width: 1299px) {
  .coupling-resp {
    width: 17.6rem;
  }
}

.coupling-resp__groups {
  --zs-control-height: 2.1rem;
  flex: none;
}

.coupling-resp__muted {
  color: $zs-text-muted;
  font-size: 0.8rem;
}
</style>
