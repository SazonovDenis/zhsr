<template>
  <AttachWagonsView
    v-if="data && kind === 'attach'"
    :card="data.card"
    :groups="data.groups"
    :trip-route="tripRoute"
    :at="at"
    :number="number"
    :back="back"
    :submit="submit"
    @done="back"
  />
  <DetachWagonsView
    v-else-if="data"
    :card="data.card"
    :groups="data.groups"
    :trip-route="tripRoute"
    :at="at"
    :wagon="wagon"
    :plan="plan === '1'"
    :back="back"
    :submit="submit"
    @done="back"
  />
  <DesktopFrame v-else :back="back" :title="t(TITLES[kind] ?? 'Прицепить вагоны')">
    <ErrorBox v-if="error" :error="error" :retry="load" />
    <LoadSpinner v-else />
  </DesktopFrame>
</template>

<script setup lang="ts">
import { ref, shallowRef } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import type { TripComposition } from '@/api/composition'
import { attachWagons, detachWagons, fetchTripComposition } from '@/api/composition'
import { fetchTripRouteCrew } from '@/api/trips'
import { t } from '@/boot/i18n'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import LoadSpinner from '@/shared/components/LoadSpinner.vue'
import { dictManager } from '@/shared/dict/DictManager'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import { isoDateTime } from '@/shared/format'
import DesktopFrame from '../frame/DesktopFrame.vue'
import { frameBackSteps } from '../frame/frameHistory'
import type { AttachChoice, StopGroup } from './attach'
import { attachBody, changeBody, stopGroups } from './attach'
import AttachWagonsView from './AttachWagonsView.vue'
import DetachWagonsView from './DetachWagonsView.vue'

/**
 * Экран прицепки или отцепки вагонов маршрута рейса (/trip-routes/:id/attach, /detach): загружает состав рейса и
 * остановки его маршрутов и показывает AttachWagonsView или DetachWagonsView. Параметры запроса: at — плановое время по умолчанию, ISO; wagon — вагон,
 * отмеченный при открытии отцепки; plan=1 — отцепка сразу планом; number — номер вагона, введённый в поиск прицепки.
 * После сохранения и по «Отмена» — возврат туда, откуда экран открыт.
 */
const props = defineProps<{ id: string; kind: string }>()

const TITLES: Record<string, string> = {
  attach: 'Прицепить вагоны',
  detach: 'Отцепить вагоны',
}

const router = useRouter()
const query = useRoute().query
const str = (v: unknown) => (typeof v === 'string' && v ? v : null)

const tripRoute = Number(props.id)
const wagon = str(query.wagon) ? Number(query.wagon) : null
const plan = str(query.plan)
const number = str(query.number)
const at = str(query.at) ?? isoDateTime(new Date())

const data = shallowRef<{ card: TripComposition; groups: StopGroup[] } | null>(null)
const error = ref<ShownError | null>(null)

function back() {
  const steps = frameBackSteps(router)
  if (steps > 0) router.go(-steps)
  else if (data.value)
    void router.replace({
      name: 'trip-composition',
      params: { id: String(data.value.card.trip.id) },
      query: { tripRoute: String(tripRoute) },
    })
  else void router.replace({ name: 'trips' })
}

function submit(choice: AttachChoice): Promise<TripComposition> {
  if (props.kind === 'attach') return attachWagons(tripRoute, attachBody(choice))
  return detachWagons(tripRoute, changeBody(choice.wagons, choice))
}

async function load() {
  error.value = null
  try {
    const [crew] = await Promise.all([
      fetchTripRouteCrew(tripRoute),
      dictManager.prepareDicts(
        'Station',
        'Depot',
        'Yard',
        'LocationKind',
        'WagonType',
        'WagonModel',
        'WagonState',
        'TripState',
        'CrewDuty',
      ),
    ])
    const card = await fetchTripComposition(crew.tripRoute.trip)
    data.value = { card, groups: stopGroups(card) }
  } catch (e) {
    error.value = shownError(e)
  }
}
void load()
</script>
