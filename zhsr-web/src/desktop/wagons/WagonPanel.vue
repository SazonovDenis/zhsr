<template>
  <SidePanel
    :empty="wagon ? '' : 'Выберите вагон в списке'"
    :title="wagon ? t('Вагон № {number}', { number: wagon.number }) : ''"
    :subtitle="
      wagon
        ? dictManager.getValue('WagonType', wagon.wagonType)
        : ''
    "
    :closable="!journal"
    @close="emit('close')"
  >
    <SidePanelFields v-if="wagon">
      <span>{{ t('Модель') }}</span>
      <span>{{ dictManager.getValue('WagonModel', wagon.modelType) }}</span>
      <span>{{ t('Класс вагона') }}</span>
      <span>{{ dictManager.getValue('WagonClass', wagon.wagonClass) }}</span>
      <span>{{ t('Изготовитель') }}</span>
      <span>
        {{ wagon.maker || '—'
        }}<template v-if="wagon.buildYear"> • {{ t('{year} г.', { year: wagon.buildYear }) }}</template>
      </span>
      <span>{{ t('Ввод в эксплуатацию') }}</span>
      <span>{{ isoDate(wagon.dbeg) }}</span>
      <template v-if="wagon.dend">
        <span>{{ t('Вывод из эксплуатации') }}</span>
        <span>{{ isoDate(wagon.dend) }}</span>
      </template>
    </SidePanelFields>
    <!-- паспорт — выше; от остальных полей — чертой во всю ширину панели, как у поезда -->
    <SidePanelFields v-if="wagon" class="wagon-panel__main q-pt-md q-px-lg">
      <span>{{ t('Расположение') }}</span>
      <span>
        {{ wagonPlace(wagon) }}
        <span v-if="wagon.dbegLocation" class="zs-sub wagon-panel__since">{{
          sinceText(wagon.dbegLocation, nowMinute)
        }}</span>
      </span>
      <span>{{ t('Состояние') }}</span>
      <span>
        <DictBadge :id="wagon.wagonStatusType" dict="WagonState" />
        <span class="zs-sub wagon-panel__since">{{ sinceText(wagon.dbegStatus, nowMinute) }}</span>
      </span>
      <span>{{ t('Ответственные') }}</span>
      <span>
        <UserNames :users="wagon.responsibleUsrs" />
        <!-- ответственные — тем же окном, что «Ответственные за вагоны» рейса вагона; нельзя — ссылка неактивна,
             причина во всплывающей подсказке -->
        <SoftLink
          :text="wagon.responsibleUsrs.length > 0 ? 'Сменить' : 'Назначить'"
          class="q-ml-sm"
          :disabled="!!responsibleReason"
          :title="responsibleReason || undefined"
          @click="changeResponsible"
        />
        <span v-if="wagon.dbegResponsible" class="zs-sub wagon-panel__since">{{
          sinceText(wagon.dbegResponsible, nowMinute)
        }}</span>
      </span>
      <span>{{ t('Пробег') }}</span>
      <span>{{ t('{km} км', { km: formatThousands(wagon.runKm) }) }}</span>
      <span>{{ t('Поезд') }}</span>
      <span>
        <SoftRouteLink
          v-if="wagon.train"
          text="{name}"
          :params="{ name: wagon.train.name }"
          :to="{ name: 'train-form', params: { id: wagon.train.id } }"
        />
        <template v-else>{{ t('не в поезде') }}</template>
      </span>
      <template v-if="wagon.pendingTransfer">
        <span>{{ t('Ожидает приёма') }}</span>
        <span>
          {{ t('Акт № {n}', { n: wagon.pendingTransfer.number }) }}
          <span class="zs-sub wagon-panel__since">→ {{ transferPlaceText(pendingTo(wagon.pendingTransfer)) }}</span>
        </span>
      </template>
      <span>{{ t('Принадлежность') }}</span>
      <span>
        <template v-if="wagon.section"
          >{{ t('Участок') }}: {{ dictManager.getValue('Section', wagon.section) }}</template
        >
        <template v-else>{{ dictManager.getValue('Depot', wagon.depot) }}</template>
      </span>
    </SidePanelFields>
    <!-- переходы в списки с фильтром по этому вагону; число — сколько там будет строк; от полей — чертой во всю ширину панели -->
    <div v-if="wagon" class="wagon-panel__links q-pt-md q-px-lg">
      <SoftRouteLink
        text="Рейсы вагона ({n})"
        :params="{ n: wagon.trips.length }"
        :to="{ name: 'trips', query: { wagon: wagon.number } }"
      />
      <SoftRouteLink
        :text="requestCount === null ? 'Заявки вагона' : 'Заявки вагона ({n})'"
        :params="{ n: requestCount }"
        :to="{ name: 'requests', query: { wagon: String(wagon.id), number: wagon.number } }"
      />
      <SoftRouteLink
        :text="checkCount === null ? 'Чек-листы вагона' : 'Чек-листы вагона ({n})'"
        :params="{ n: checkCount }"
        :to="{ name: 'checks', query: { wagon: String(wagon.id), number: wagon.number } }"
      />
      <!-- последняя опись вагона — в окне, без перехода -->
      <SoftLink text="Посмотреть список имущества" @click="openEquip" />
    </div>
  </SidePanel>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'

import { fetchCheckLists } from '@/api/checks'
import { fetchRequestCounts } from '@/api/requests'
import type { WagonPendingTransfer, WagonRow } from '@/api/wagons'
import { fetchWagonByNumber } from '@/api/wagons'
import { t } from '@/boot/i18n'
import DictBadge from '@/shared/components/DictBadge.vue'
import SoftLink from '@/shared/components/form/SoftLink.vue'
import SoftRouteLink from '@/shared/components/form/SoftRouteLink.vue'
import { dictManager } from '@/shared/dict/DictManager'
import { wagonRequestsFilter, wagonRequestsPeriod } from '@/shared/requests/requestView'
import { nowMinute, sinceText } from '@/shared/since'
import { transferPlaceText } from '@/shared/transferPlace'
import { TripStatus } from '@/shared/constants/systemDicts'
import { openDialog } from '@/shared/components/dialog/openDialog'
import { formatThousands } from '@/shared/format'
import { wagonPlace } from '@/shared/wagonPlace'
import UserNames from '@/shared/components/UserNames.vue'
import SidePanel from '../frame/SidePanel.vue'
import SidePanelFields from '../frame/SidePanelFields.vue'
import TripResponsiblesDialog from '../trips/TripResponsiblesDialog.vue'

/**
 * Правая панель списка вагонов и журнала вагона: карточка выбранного вагона — депо приписки, расположение, состояние и
 * ответственный с длительностью, общий пробег, ожидающий акт передачи, паспорт; ссылки «Рейсы вагона» и «Заявки
 * вагона» — в списки с фильтром по вагону. Действия с вагоном — в меню строки списка (wagonActions). Справочники Station, Depot и Yard
 * загружает страница.
 */
const props = withDefaults(
  defineProps<{
    wagon: WagonRow | null
    /** панель на странице журнала вагона: без крестика */
    journal?: boolean
  }>(),
  { journal: false },
)

const emit = defineEmits<{ close: []; changed: [wagon: WagonRow] }>()

// рейс вагона для окна ответственных: выполняющийся, а если такого нет — ближайший в плане (рейсы идут по плановому отправлению)
const responsibleTrip = computed(() => {
  const trips = props.wagon?.trips ?? []
  return (trips.find((tr) => tr.tripStatusType === TripStatus.IN_PROGRESS) ?? trips[0])?.trip.id ?? null
})
// почему нельзя назначить ответственных: окно открывается на рейсе вагона; пусто — можно
const responsibleReason = computed(() => (responsibleTrip.value === null ? t('У вагона нет рейса в плане или в пути') : ''))

// окно «Ответственные за вагоны» рейса, вагон выбран; сохранило — вагон перечитывается и уходит в событие changed
async function changeResponsible() {
  const w = props.wagon
  const tripId = responsibleTrip.value
  if (!w || tripId === null) return
  const saved = await openDialog<boolean>(TripResponsiblesDialog, { tripId, wagon: w.id })
  if (saved) emit('changed', await fetchWagonByNumber(w.number))
}

const router = useRouter()

/** ISO-дата «2026-10-30» → «30.10.2026 г.»; пусто — прочерк. */
const isoDate = (iso: string | null) => (iso ? t('{date} г.', { date: iso.split('-').reverse().join('.') }) : '—')

/** Куда передаётся вагон по ожидающему акту. */
const pendingTo = (a: WagonPendingTransfer) => ({ station: a.toStation, depot: a.toDepot, yard: a.toYard })

// число у ссылки «Заявки вагона» — по тому же фильтру, что у перехода; null — ещё не посчитано или не удалось
const requestCount = ref<number | null>(null)
watch(
  () => props.wagon?.id,
  async (id) => {
    requestCount.value = null
    if (!id) return
    try {
      const counts = await fetchRequestCounts(wagonRequestsFilter(id))
      if (props.wagon?.id === id)
        requestCount.value = Object.values(counts.requestStatusType).reduce((a, b) => a + b, 0)
    } catch {
      // счётчик: ошибку осознанно не показываем — ссылка остаётся без числа
    }
  },
  { immediate: true },
)

// число у ссылки «Чек-листы и описи вагона» — за месяц, как в списке по переходу; null — ещё не посчитано или не удалось
const checkCount = ref<number | null>(null)
watch(
  () => props.wagon?.id,
  async (id) => {
    checkCount.value = null
    if (!id) return
    const filter = { template: null, wagon: id, query: '', ...wagonRequestsPeriod() }
    try {
      const checks = await fetchCheckLists(filter)
      if (props.wagon?.id !== id) return
      checkCount.value = checks.length
    } catch {
      // счётчик: ошибку осознанно не показываем — ссылка остаётся без числа
    }
  },
  { immediate: true },
)

/** Список имущества: последняя опись вагона на отдельной странице. */
function openEquip() {
  if (props.wagon)
    void router.push({ name: 'wagon-equip', params: { id: props.wagon.id }, query: { number: props.wagon.number } })
}
</script>

<style scoped lang="scss">
.wagon-panel__since {
  display: block;
}

// остальные поля — под чертой во всю ширину панели, как у поезда
.wagon-panel__main {
  margin: 0 -1.5rem;
  border-top: 0.0625rem solid $zs-border;
}

// подзаголовок блока — как «История» в панели заявки

.wagon-panel__links {
  display: flex;
  flex-wrap: wrap;
  gap: 1rem;
  margin: 0 -1.5rem;
  border-top: 0.0625rem solid $zs-border;
}
</style>
