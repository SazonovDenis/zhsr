<template>
  <PwaPage :back="goBack" :title="t('Состав')" :subtitle="subtitle" fill>
    <ErrorBox v-if="error" :error="error" :retry="load" />
    <LoadSpinner v-if="busy.active.value && !crew" />

    <template v-if="crew">
      <GroupTitle>
        <span>{{ t('Вагоны') }}</span>
        <span class="trip-wagons__muted q-ml-auto text-weight-regular">{{ t('{n} вагонов', riding.length) }}</span>
      </GroupTitle>
      <!-- строки вагона (WagonOption): номер, тип, справа — ответственные; под ними — пометки о прицепках и отцепках и
           готовность по норме проводников; вагон вне состава — бледной строкой -->
      <div class="trip-wagons__list">
        <div
          v-for="w in items"
          :key="w.number"
          class="trip-wagons__row q-py-sm q-px-md"
          :class="{ 'trip-wagons__row--ghost': w.ghost }"
        >
          <WagonOption :number="w.number" :type="w.type" :place="w.place" />
          <div
            v-for="mark in w.marks"
            :key="mark.text"
            class="trip-wagons__mark"
            :class="{ 'trip-wagons__mark--muted': mark.muted }"
          >
            {{ mark.text }}
          </div>
          <div v-if="w.issues.length" class="q-mt-xs">
            <ReadinessChip :level="normLevel">{{
              w.lack.length ? problemsText(w.lack) : t('Проводники не по норме')
            }}</ReadinessChip>
            <div v-for="issue in w.issues.filter((x) => !w.lack.includes(x))" :key="issue" class="trip-wagons__detail">
              {{ issue }}
            </div>
          </div>
        </div>
        <div v-if="items.length === 0" class="trip-wagons__muted q-py-lg q-px-md">{{ t('Вагонов нет') }}</div>
      </div>
    </template>
  </PwaPage>
</template>

<script setup lang="ts">
import { computed, ref, shallowRef } from 'vue'
import { useRouter } from 'vue-router'

import type { TripComposition } from '@/api/composition'
import { fetchTripComposition } from '@/api/composition'
import type { TripCrew } from '@/api/trips'
import { fetchTripRouteCrew } from '@/api/trips'
import { t } from '@/boot/i18n'
import { provideBusy } from '@/shared/busy'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import LoadSpinner from '@/shared/components/LoadSpinner.vue'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import { dictManager } from '@/shared/dict/DictManager'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import WagonOption from '@/shared/components/WagonOption.vue'
import { loadCached } from '@/shared/offline/cache'
import ReadinessChip from '@/shared/components/ReadinessChip.vue'
import { ReadinessLevel } from '@/shared/constants/ReadinessLevel'
import { CrewDuty, TripStatus } from '@/shared/constants/systemDicts'
import { lastFactDt } from '@/shared/trains/trainJournal'
import { placeGhosts, tripWagonMarks } from '@/shared/trains/tripWagonMarks'
import { crewNorm, problemsText } from '@/shared/trips/crewNorm'
import { userName } from '@/shared/user'
import PwaPage from '../components/PwaPage.vue'

/**
 * Состав маршрута рейса на телефоне — по ссылке «Состав» в карточке бригады, всегда на сейчас (до отправления — состав на
 * отправление, у выполненного маршрута рейса — на прибытие). Строки WagonOption: номер, тип с позицией, справа — ответственные
 * из бригады. Вместе с настоящим — прошлое и будущее рейса (tripWagonMarks): пометки о прицепках и отцепках под
 * вагоном, ожидающие — серым; отцепленные и ожидающие прицепки вагоны — бледными строками без позиции на своих местах.
 * Под вагоном состава с невыполненной нормой проводников — плашка с нехваткой: «Не хватает 1 проводника» (жёлтая; в
 * бригаде нет ни одного проводника — красная), под ней нарушения проводников; нехватки нет — плашка «Проводники не по
 * норме». Без связи —
 * сохранённая на телефоне копия.
 *
 * @prop id маршрут рейса
 */
const props = defineProps<{ id: string }>()

const router = useRouter()
const busy = provideBusy()
const crew = shallowRef<TripCrew | null>(null)
const error = ref<ShownError | null>(null)

const subtitle = computed(() =>
  crew.value ? `${crew.value.tripRoute.routeNumber} • ${crew.value.tripRoute.name}` : '',
)

const card = shallowRef<TripComposition | null>(null)

/** Вагоны, которые едут в составе, по позиции. */
const riding = computed(() => crew.value?.wagons.filter((w) => w.riding).sort((a, b) => a.seq - b.seq) ?? [])

/**
 * Пометки о прицепках и отцепках маршрута рейса и вагоны вне состава. Состав — на сейчас; до отправления — на отправление,
 * у выполненного — на прибытие.
 */
const past = computed(() => {
  const c = crew.value
  const train = card.value
  const tr = c?.tripRoute
  if (!c || !tr || !train || tr.tripStatusType === TripStatus.CANCELLED) return null
  const planned = tr.tripStatusType === TripStatus.PLANNED
  const last = lastFactDt(train, tr.id)
  let at = Date.now()
  if (planned) at = Math.max(Date.parse(tr.plannedDt), last ? Date.parse(last) : 0)
  else if (tr.tripStatusType === TripStatus.DONE) at = Date.parse(tr.arrivedDt!)
  return tripWagonMarks(train, tr.id, { at, planView: planned, present: riding.value.map((w) => w.wagon) })
})

/** Уровень невыполненной нормы: без единого проводника в бригаде — неустранимая проблема. */
const normLevel = computed(() =>
  crew.value?.crew.some((m) => m.crewDutyType === CrewDuty.CONDUCTOR)
    ? ReadinessLevel.PROBLEM
    : ReadinessLevel.CRITICAL,
)

const items = computed(() => {
  const c = crew.value
  if (!c) return []
  const norm = crewNorm(c).wagons
  const inside = new Map(riding.value.map((w) => [w.wagon, w]))
  const wagons = new Map(card.value?.compositionWagons.map((w) => [w.wagon, w]) ?? [])
  const lines = placeGhosts(
    riding.value.map((w) => w.wagon),
    past.value?.ghosts ?? [],
  )
  return lines.flatMap(({ wagon: id, ghost }) => {
    const member = inside.get(id)
    const wagon = member ?? wagons.get(id)
    if (!wagon) return []
    const type = dictManager.getValue('WagonType', wagon.wagonType)
    const usrs = member ? c.crew.filter((m) => m.wagons.includes(wagon.number)).map((m) => userName(m.usr)) : []
    return [
      {
        number: wagon.number,
        ghost,
        type: member ? `${member.num}. ${type}` : type,
        // у вагона вне состава ответственные рейса не показываются
        place: ghost ? '' : usrs.length > 0 ? usrs.join(', ') : t('не назначен'),
        marks: past.value?.marks.get(id) ?? [],
        issues: member ? (norm.find((n) => n.number === wagon.number)?.issues ?? []) : [],
        // нехватка проводников и старших у вагона — текстом плашки
        lack: member ? (norm.find((n) => n.number === wagon.number)?.wagonIssues ?? []) : [],
      },
    ]
  })
})

async function load() {
  error.value = null
  try {
    await busy.run(async () => {
      const [cached] = await Promise.all([
        loadCached(`crew:${props.id}`, () => fetchTripRouteCrew(Number(props.id))),
        dictManager.prepareDict('WagonType'),
      ])
      const data = cached.data
      const trip = data.tripRoute.trip
      card.value = (await loadCached(`trip-composition:${trip}`, () => fetchTripComposition(trip))).data
      crew.value = data
    })
  } catch (e) {
    error.value = shownError(e)
  }
}
void load()

function goBack() {
  if (window.history.state?.back) router.back()
  else void router.push({ name: 'pwa-home' })
}
</script>

<style scoped lang="scss">
.trip-wagons__list {
  flex: 0 1 auto;
  min-height: 0;
  overflow-y: auto;
  border: 0.1rem solid $zs-border;
  border-radius: 0.3rem;
  background: #fff;
}

.trip-wagons__row + .trip-wagons__row {
  border-top: 0.1rem solid $zs-border-row;
}

.trip-wagons__row--ghost {
  opacity: 0.55;
}

.trip-wagons__mark {
  font-size: 0.8rem;

  &--muted {
    color: $zs-text-muted;
  }
}

.trip-wagons__detail {
  color: $zs-text-muted;
  font-size: 0.8rem;
}

.trip-wagons__muted {
  color: $zs-text-muted;
  font-size: 0.8rem;
  font-weight: 400;
}
</style>
