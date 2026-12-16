<template>
  <!-- правый столбец страницы: цепочка событий выбранного вагона до расположения «откуда» -->
  <div class="transfer-chain">
    <div class="transfer-chain__scroll q-pl-md">
      <div class="column no-wrap q-gutter-y-sm">
        <GroupTitle>{{ t('Как вагон окажется: {place}', { place: transferPlaceText(props.from) }) }}</GroupTitle>
        <div v-if="!wagon" class="transfer-chain__muted">{{ t('Выберите вагон в списке') }}</div>
        <LoadSpinner v-else-if="load.loading && steps.length === 0" size="1.5rem" />
        <ErrorBox v-else-if="load.error" :error="load.error" :retry="load.run" />
        <div v-else-if="!steps.length" class="transfer-chain__muted">
          {{
            t('Вагон {n} стоит: {place}, других событий не запланировано', {
              n: number,
              place: transferPlaceText(props.from),
            })
          }}
        </div>
        <template v-else>
          <div class="transfer-chain__muted">{{ t('Вагон {n}', { n: number }) }}</div>
          <ol class="transfer-chain__steps">
            <li v-for="(step, i) in steps" :key="i" class="transfer-chain__step">
              <div class="transfer-chain__time">{{ step.dt ? formatDateTime(step.dt) : t('Сейчас') }}</div>
              <div><PhraseView :phrase="stepPhrase(step)" /></div>
            </li>
          </ol>
        </template>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'

import type { TransferChainStep, TransferPlace } from '@/api/transfers'
import { fetchTransferChain } from '@/api/transfers'
import { t } from '@/boot/i18n'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import LoadSpinner from '@/shared/components/LoadSpinner.vue'
import { WagonLocationCause } from '@/shared/constants/WagonLocationCause'
import { LocationType } from '@/shared/constants/systemDicts'
import { dictManager } from '@/shared/dict/DictManager'
import { formatDateTime } from '@/shared/format'
import { useLoad } from '@/shared/loadable'
import { tripRefDatedText } from '@/shared/trips/tripRefText'
import { transferPlaceText } from '@/shared/transferPlace'
import type { Phrase } from '@/shared/trains/phrase'
import PhraseView from '@/shared/trains/PhraseView.vue'

/**
 * Цепочка событий, которая приведёт вагон в расположение «откуда»: сейчас и каждое запланированное событие (прицепка,
 * прибытие рейса, отцепка, передача) отдельной строкой, по времени. Справочники Station, Depot, Yard и LocationKind
 * готовит страница. wagon — id выбранного вагона; null — не выбран.
 */
const props = defineProps<{ wagon: number | null; number: string; from: TransferPlace }>()

const steps = ref<TransferChainStep[]>([])
// для какого вагона и расположения шла последняя загрузка
let requested = ''
const key = () => `${props.wagon}|${props.from.station}|${props.from.depot}|${props.from.yard}`
const load = useLoad(async () => {
  const mine = (requested = key())
  const res = props.wagon ? await fetchTransferChain(props.wagon, props.from) : []
  // пока шла загрузка, выбор изменился: ответ устарел
  if (mine === requested && mine === key()) steps.value = res
})
watch(
  key,
  () => {
    steps.value = []
    void load.run()
  },
  { immediate: true },
)

const stationName = (id: number | null) => dictManager.getValue('Station', id)

/** Где вагон после шага, для показа. */
function placeOf(step: TransferChainStep): string {
  const place = {
    station: step.locationType === LocationType.STATION ? step.place : null,
    depot: step.locationType === LocationType.DEPOT ? step.place : null,
    yard: step.locationType === LocationType.YARD ? step.place : null,
  }
  return transferPlaceText(place)
}

/** Шаг цепочки фразой: названия мест, поездов и рейсов — жирным. */
function stepPhrase(step: TransferChainStep): Phrase {
  const train = { bold: step.train?.name ?? '' }
  switch (step.cause) {
    case WagonLocationCause.CURRENT:
      return step.trip
        ? { key: 'Едет в рейсе {trip}', params: { trip: { bold: tripRefDatedText(step.trip) } } }
        : { bold: placeOf(step) }
    case WagonLocationCause.ATTACH:
      return {
        key: 'Прицепка к поезду {train} на станции {station}',
        params: { train, station: { bold: stationName(step.station) } },
      }
    case WagonLocationCause.ARRIVAL:
      return {
        key: 'Рейс {trip} прибывает на станцию {station}',
        params: {
          trip: { bold: step.trip ? tripRefDatedText(step.trip) : '' },
          station: { bold: stationName(step.place) },
        },
      }
    case WagonLocationCause.DETACH:
      return {
        key: 'Отцепка от поезда {train} на станции {station}',
        params: { train, station: { bold: stationName(step.place) } },
      }
    default:
      return { key: 'Передача: {place}', params: { place: { bold: placeOf(step) } } }
  }
}
</script>

<style scoped lang="scss">
.transfer-chain {
  position: relative;
  flex: 1 1 0;
  width: 24rem;
  min-height: 18rem;
  border-left: 0.1rem solid $zs-border;
}

// столбец не растит родителя: цепочка прокручивается внутри
.transfer-chain__scroll {
  position: absolute;
  inset: 0;
  overflow-y: auto;
}

.transfer-chain__muted {
  color: $zs-text-muted;
  font-size: 0.8rem;
}

.transfer-chain__steps {
  margin: 0;
  padding: 0;
  list-style: none;
}

.transfer-chain__step {
  padding: 0.4rem 0;
  border-bottom: 0.0625rem solid $zs-border;
}

.transfer-chain__time {
  font-weight: bold;
  color: $zs-text-muted;
  font-size: 0.8rem;
}
</style>
