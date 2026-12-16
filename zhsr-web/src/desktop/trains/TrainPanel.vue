<template>
  <!-- тело не прокручивается: прокручивается только таблица вагонов внизу -->
  <SidePanel
    :empty="train ? '' : 'Выберите поезд в списке'"
    :title="train && !formPage ? t('Поезд – {name}', { name: train.name }) : ''"
    :edit-reason="train && !formPage ? editReason : null"
    :closable="closable"
    :scroll="formPage"
    @close="emit('close')"
    @edit="emit('edit')"
  >
    <template v-if="train">
      <SidePanelFields>
        <span>{{ t('Сформирован') }}</span>
        <span>{{ formatDateTime(train.dbeg) }}</span>
        <template v-if="train.dend">
          <span>{{ t('Расформирован') }}</span>
          <span>{{ formatDateTime(train.dend) }}</span>
        </template>
        <span>{{ t('По плану') }}</span>
        <span>{{ t('{n} прицепок и отцепок', { n: train.plannedCount }) }}</span>
        <template v-if="tripsAsField">
          <span>{{ t('Рейсы') }}</span>
          <span>{{ tripsText }}</span>
        </template>
      </SidePanelFields>
      <!-- рейсы — тем же блоком, что у вагона; от атрибутов — чертой во всю ширину панели -->
      <section v-if="trips.length > 0 && !tripsAsField" class="train-panel__trips q-pt-md q-px-lg">
        <TripLinks :trips="trips" :title="pastTrips ? 'Прошлые рейсы' : 'Текущий и будущие рейсы'" />
      </section>

      <!-- вагоны поезда по порядку — под чертой ниже всего, таблицей: номер в поезде и колонки «Номер» и «Тип» списка вагонов;
           прокручивается только она. Справа от подписи — «Состав поезда», как «Редактировать» у маршрута. На экране
           состава поезда блока нет: состав — в середине экрана -->
      <section v-if="!formPage" class="train-panel__wagons q-pt-md q-px-lg q-pb-md">
        <GroupTitle>
          <span>{{ t('Вагоны') }}</span>
          <SoftLink text="Состав поезда" class="q-ml-auto" @click="emit('open')" />
        </GroupTitle>
        <!-- вагонов нет — без таблицы, одной надписью -->
        <DataTable v-if="train.wagons.length > 0" :columns="wagonColumns" :rows="train.wagons" row-key="id" />
        <div v-else class="train-panel__empty">{{ t('Вагонов нет') }}</div>
      </section>

      <!-- экран состава: под рейсами — подробности (неготовности вагонов) -->
      <section v-if="$slots.details" class="train-panel__details q-pt-md q-px-lg">
        <slot name="details" />
      </section>

      <!-- низ панели экрана состава (карта поезда) -->
      <section v-if="$slots.bottom" class="train-panel__bottom q-pt-md q-px-lg q-pb-md">
        <slot name="bottom" />
      </section>
    </template>
  </SidePanel>
</template>

<script setup lang="ts">
import { computed } from 'vue'

import type { TrainCard, TrainRow, TrainRowWagon } from '@/api/trains'
import type { TripRef } from '@/api/wagons'
import { t } from '@/boot/i18n'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import { formatDateTime } from '@/shared/format'
import SidePanel from '../frame/SidePanel.vue'
import SidePanelFields from '../frame/SidePanelFields.vue'
import DataTable from '@/shared/components/table/DataTable.vue'
import type { Column } from '@/shared/components/table/types'
import { TripStatus } from '@/shared/constants/systemDicts'
import SoftLink from '@/shared/components/form/SoftLink.vue'
import TripLinks from '../trips/TripLinks.vue'
import { wagonsColumns } from '../wagons/wagonsColumns'

/**
 * Панель поезда (Ф-ПОЕ-00): обозначение, число плановых
 * прицепок и отцепок; после заголовка — карандаш «Редактировать» (обозначение поезда, событие edit; editReason — почему
 * недоступен); ниже — рейсы поезда ссылками на состав поезда с рейсом и вагоны списком по порядку. На списке поездов —
 * блок «Вагоны» с кнопкой «Состав поезда»; на экране состава поезда (formPage) нет заголовка с карандашом и блока «Вагоны» (состав — в середине
 * экрана), под рейсами — слот details, внизу — слот bottom; панель тогда прокручивается целиком. Справочники Station, Depot, Yard, LocationKind, WagonType, WagonModel, TripState готовит страница.
 */
const props = withDefaults(
  defineProps<{
    train: TrainRow | TrainCard | null
    formPage?: boolean
    closable?: boolean
    editReason?: string
    /** прошлые рейсы вместо текущего и будущих (режим «Прошлое» экрана поезда); null — текущий и будущие */
    pastTrips?: TripRef[] | null
  }>(),
  { formPage: false, closable: true, editReason: '', pastTrips: null },
)
const emit = defineEmits<{ close: []; open: []; edit: [] }>()

/** Рейсы поезда — у строки списка и у карточки одинаково: выполняющийся и все в статусе «план». */
const trips = computed<{ trip: TripRef; tripStatusType: number }[]>(() => {
  const tr = props.train
  if (!tr) return []
  if (props.pastTrips) return props.pastTrips.map((x) => ({ trip: x, tripStatusType: TripStatus.DONE }))
  // выполняющийся — trip; остальные — в плане
  const status = (x: TripRef) => (tr.trip?.id === x.id ? TripStatus.IN_PROGRESS : TripStatus.PLANNED)
  return tr.trips.map((x) => ({ trip: x, tripStatusType: status(x) }))
})

/** На экране состава рейсы — атрибутом «Рейсы: 1 текущий, 2 планируемых», без блока ссылок; прошлые рейсы — блоком. */
const tripsAsField = computed(() => props.formPage && !props.pastTrips && trips.value.length > 0)
const tripsText = computed(() => {
  const current = trips.value.filter((x) => x.tripStatusType === TripStatus.IN_PROGRESS).length
  const planned = trips.value.length - current
  return [
    ...(current ? [t('{n} текущий', current)] : []),
    ...(planned ? [t('{n} планируемых', planned)] : []),
  ].join(', ')
})

// номер в поезде и колонки «Номер» и «Тип» списка вагонов: строка вагона поезда несёт их поля
const wagonColumns: Column<TrainRowWagon>[] = [
  { field: 'num', title: '№', width: '2.2rem', dense: true },
  ...(wagonsColumns as unknown as Column<TrainRowWagon>[])
    .filter((c) => c.field === 'number' || c.field === 'wagonType')
    .map((c) => ({ ...c, sortable: false })),
]
</script>

<style scoped lang="scss">
// рейсы под чертой во всю ширину панели, как вагоны ниже
.train-panel__trips {
  flex: none;
  margin: 0 -1.5rem;
  border-top: 0.0625rem solid $zs-border;
}

.train-panel__details {
  flex: none;
  margin: 0 -1.5rem;
  border-top: 0.0625rem solid $zs-border;

  // показывать в слоте нечего — нет ни черты, ни отступа
  &:empty {
    display: none;
  }
}

.train-panel__bottom {
  display: flex;
  flex: 1 0 20rem;
  flex-direction: column;
  margin: 0 -1.5rem -1rem;
  border-top: 0.0625rem solid $zs-border;
}

// вагоны занимают всё место панели под атрибутами, отделены чертой во всю ширину панели
.train-panel__wagons {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 0.6rem;
  min-height: 0;
  margin: 0 -1.5rem -1rem;
  border-top: 0.0625rem solid $zs-border;
}

.train-panel__empty {
  color: $zs-text-muted;
}
</style>
