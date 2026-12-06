<template>
  <component
    :is="view"
    v-if="data"
    :card="data.card"
    :groups="data.groups"
    :station="data.card.station"
    :at="at"
    :trip="trip"
    :wagon="wagon"
    :number="kind === 'attach' ? number : undefined"
    :plan="plan === '1'"
    :back="back"
    :submit="submit"
    @done="back"
  />
  <DesktopFrame v-else :back="back" :title="kind === 'attach' ? t('Прицепить вагоны') : t('Отцепить вагоны')">
    <ErrorBox v-if="error" :error="error" :retry="load" />
    <LoadSpinner v-else />
  </DesktopFrame>
</template>

<script setup lang="ts">
import { computed, ref, shallowRef } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import type { TrainCard } from '@/api/trains'
import { attachWagons, detachWagons, fetchTrain } from '@/api/trains'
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
import { changeBody, loadStopGroups } from './attach'
import AttachWagonsView from './AttachWagonsView.vue'
import DetachWagonsView from './DetachWagonsView.vue'

/**
 * Экран прицепки или отцепки вагонов поезда (/trains/:id/attach и /trains/:id/detach): загружает поезд и остановки его
 * рейсов и показывает AttachWagonsView или DetachWagonsView. Параметры запроса: trip — рейс, предложенный для плана
 * первым; at — плановое время по умолчанию, ISO; wagon — вагон, отмеченный при открытии отцепки; plan=1 — отцепка сразу
 * планом; number — номер вагона, введённый в поиск прицепки. После сохранения и по «Отмена» — возврат туда, откуда экран открыт.
 */
const props = defineProps<{ id: string; kind: string }>()

const router = useRouter()
const query = useRoute().query
const str = (v: unknown) => (typeof v === 'string' && v ? v : null)

const trip = str(query.trip) ? Number(query.trip) : null
const wagon = str(query.wagon) ? Number(query.wagon) : null
const plan = str(query.plan)
const number = str(query.number)
const at = str(query.at) ?? isoDateTime(new Date())

const view = computed(() => (props.kind === 'attach' ? AttachWagonsView : DetachWagonsView))
const data = shallowRef<{ card: TrainCard; groups: StopGroup[] } | null>(null)
const error = ref<ShownError | null>(null)

function back() {
  const steps = frameBackSteps(router)
  if (steps > 0) router.go(-steps)
  else
    void router.replace({
      name: 'train-form',
      params: { id: props.id },
      query: trip === null ? {} : { trip: String(trip) },
    })
}

function submit(choice: AttachChoice): Promise<TrainCard> {
  const send = props.kind === 'attach' ? attachWagons : detachWagons
  return send(Number(props.id), changeBody(choice.wagons, choice))
}

async function load() {
  error.value = null
  try {
    const [card] = await Promise.all([
      fetchTrain(Number(props.id)),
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
    data.value = { card, groups: await loadStopGroups(card) }
  } catch (e) {
    error.value = shownError(e)
  }
}
void load()
</script>
