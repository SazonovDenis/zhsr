<template>
  <FilterBar>
    <slot name="kind" />
    <TextInput
      v-model="filter.number"
      placeholder="Номер вагона"
      width="8.8rem"
      @keydown.down.prevent="dataTable?.focus()"
    />
    <!-- поиск по номеру отменяет фильтры: они скрыты и не применяются, но не очищаются -->
    <span v-if="searching" class="qr-wagons__note">{{ t('При поиске по номеру фильтры не применяются.') }}</span>
    <template v-else>
      <TripCbList
        v-model="filter.trip"
        placeholder="Рейс"
        :values="tripChoices"
        :source="tripLoad"
        style="width: 26.6rem"
      />
      <CbButton
        v-model="filter.locationKinds"
        label="Расположение"
        :values="dictChoices('LocationKind')"
        :max-button-count="4"
      />
      <CbButton
        v-model="filter.states"
        label="Состояние"
        :values="dictChoices('WagonState')"
        :hidden="[WagonStatus.OUT_OF_SERVICE]"
        :max-button-count="5"
      />
    </template>
    <template #right>{{ t('{n} вагонов', rows.length) }}</template>
  </FilterBar>

  <DataTable
    ref="dataTable"
    space-pick
    :columns="[checkColumn, ...columns]"
    :rows="rows"
    :error="loadError"
    :retry="init"
    row-key="id"
    :sort="sort"
    :loading="busy.active.value"
    empty="Нет вагонов по выбранному фильтру"
    @sort="sort = $event"
    @row-click="toggle(($event as WagonRow).id)"
  />
</template>

<script setup lang="ts">
import { computed, reactive, ref, shallowRef, useTemplateRef, watch } from 'vue'

import { fetchTripOptions } from '@/api/trips'
import type { TripOption } from '@/api/trips'
import { fetchWagons, wagonQuery } from '@/api/wagons'
import type { WagonFilter, WagonRow } from '@/api/wagons'
import { t } from '@/boot/i18n'
import { wagonsColumns } from '@/desktop/wagons/wagonsColumns'
import { provideBusy } from '@/shared/busy'
import CbButton from '@/shared/components/choice/CbButton.vue'
import FilterBar from '@/shared/components/FilterBar.vue'
import TextInput from '@/shared/components/form/TextInput.vue'
import DataTable from '@/shared/components/table/DataTable.vue'
import type { TableSort } from '@/shared/components/table/types'
import { TripStatus, WagonStatus } from '@/shared/constants/systemDicts'
import { dictChoices } from '@/shared/dict/dictChoices'
import { dictManager } from '@/shared/dict/DictManager'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import { useLoad } from '@/shared/loadable'
import TripCbList from '@/shared/trips/TripCbList.vue'
import { tripOptionItem } from '@/shared/trips/tripOptionItem'
import QrCellWagonLocation from './QrCellWagonLocation.vue'
import type { QrItem } from './qrCode'
import { wagonBotUrl } from '@/api/telegram'
import { useQrChecks } from './qrChecks'

/**
 * Список вагонов генератора QR-кодов: поиск по номеру, рейсу, расположению и состоянию, колонки — как в списке
 * «Вагоны»; слот kind — переключатель вида, первым в панели фильтров. Отмеченные вагоны — событие items (QrItem):
 * адрес — онлайн-табло вагона, а при заданном bot — бот Telegram (подписка пассажира на рейс вагона).
 */
const props = withDefaults(defineProps<{ bot?: string | null }>(), { bot: null })
const emit = defineEmits<{ items: [QrItem[]] }>()

const dataTable = useTemplateRef<{ focus: () => void }>('dataTable')
// колонки — как в списке «Вагоны», но без «Принадлежности», а расположение — без ответственных; «Номер» и «Тип» —
// постоянной ширины, как там
const COLUMN_WIDTH: Record<string, string> = { number: '10ch', wagonType: '10rem' }
const columns = wagonsColumns
  .filter((c) => c.field !== 'depot')
  .map((c) => {
    const width = COLUMN_WIDTH[c.field]
    const own = c.field === 'locationType' ? { cell: QrCellWagonLocation } : {}
    return { ...c, ...own, ...(width ? { width } : {}) }
  })

const filter = reactive<WagonFilter>({ number: '', station: null, trip: null, locationKinds: [], states: [], classes: [] })
// поиск по номеру: остальные фильтры не применяются
const searching = computed(() => filter.number.trim() !== '')
const rows = shallowRef<WagonRow[]>([])
const busy = provideBusy()
const sort = ref<TableSort | null>(null)
const loadError = ref<ShownError | null>(null)
const trips = shallowRef<TripOption[]>([])
const tripChoices = computed(() => trips.value.map(tripOptionItem))

// ответ на устаревший запрос (фильтр успели изменить) не показывается
let seq = 0
let timer: ReturnType<typeof setTimeout> | undefined

async function load() {
  const current = ++seq
  loadError.value = null
  try {
    const found = await busy.run(fetchWagons(wagonQuery(filter), sort.value))
    if (current === seq) rows.value = found
  } catch (e) {
    if (current !== seq) return
    rows.value = []
    loadError.value = shownError(e)
  }
}

watch(
  () => filter.number,
  () => {
    clearTimeout(timer)
    timer = setTimeout(() => void load(), 300)
  },
)
// другой фильтр — другой список: отметки сняты
watch([() => filter.number, () => filter.trip, () => filter.locationKinds, () => filter.states], () => clear(), {
  deep: true,
})
watch([() => filter.trip, () => filter.locationKinds, () => filter.states, sort], () => void load(), { deep: true })

const { toggle, clear, checkColumn } = useQrChecks(
  () => rows.value,
  (row: WagonRow): QrItem =>
    props.bot
      ? {
          kind: 'telegram',
          path: `telegram/${row.number}`,
          url: wagonBotUrl(props.bot, row.number),
          caption: t('Вагон {n}', { n: row.number }),
          plateText: row.number,
          fileName: row.number,
        }
      : {
          kind: 'wagon',
          path: `time-table?vagon=${encodeURIComponent(row.number)}`,
          caption: t('Вагон {n}', { n: row.number }),
          plateText: row.number,
          fileName: row.number,
        },
  (items) => emit('items', items),
)

// варианты фильтра «Рейс»: рейсы и станции для строк вариантов — своя загрузка, список её не ждёт
const tripLoad = useLoad(async () => {
  const [, list] = await Promise.all([
    dictManager.prepareDict('Station'),
    fetchTripOptions({
      route: null,
      station: null,
      from: null,
      to: null,
      states: [TripStatus.PLANNED, TripStatus.IN_PROGRESS],
    }),
  ])
  trips.value = list
})

async function init() {
  try {
    await busy.run(
      dictManager.prepareDicts(
        'Station',
        'Yard',
        'WagonType',
        'WagonModel',
        'Depot',
        'Section',
        'TripState',
        'LocationKind',
      ),
    )
  } catch (e) {
    loadError.value = shownError(e)
    return
  }
  await load()
}
void init()
void tripLoad.run()
</script>

<style scoped lang="scss">
.qr-wagons__note {
  color: $zs-text-muted;
  font-size: 0.8rem;
}
</style>
