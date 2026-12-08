<template>
  <DesktopFrame v-model:floating="floating">
    <template #header>
      <h1 class="desktop-frame__title">{{ t('Генератор QR-кодов') }}</h1>
    </template>

    <!-- переключатель вида стоит в панели фильтров списка первым, перед всеми фильтрами -->
    <QrWagonList
      v-if="kind === 'wagon' || kind === 'telegram'"
      :key="kind"
      :bot="kind === 'telegram' ? bot : null"
      @items="items = $event"
    >
      <template #kind><CbSegment v-model="kind" single required :values="kinds" /></template>
    </QrWagonList>
    <QrStationList v-else @items="items = $event">
      <template #kind><CbSegment v-model="kind" single required :values="kinds" /></template>
    </QrStationList>

    <template #right>
      <QrPanel :items="items" :default-top-text="topText" />
    </template>
  </DesktopFrame>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'

import { fetchTelegramState } from '@/api/telegram'
import { t } from '@/boot/i18n'
import DesktopFrame from '@/desktop/frame/DesktopFrame.vue'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import { notifyError } from '@/shared/errors'
import QrPanel from './QrPanel.vue'
import QrStationList from './QrStationList.vue'
import QrWagonList from './QrWagonList.vue'
import type { QrItem, QrKind } from './qrCode'

/**
 * Генератор QR-кодов (администратор): переключатель «Вагон / Станция / Telegram» и список выбранного вида — вагоны
 * (QrWagonList) или станции маршрутов (QrStationList). В списке можно отметить несколько строк; справа всегда панель с
 * параметрами кода и «Скачать» (QrPanel): для одной строки — файл кода, для нескольких — архив.
 * Адрес в коде «Вагон» и «Станция» ведёт на онлайн-табло (/time-table): <базовый адрес>/time-table?station=<код станции>
 * и <базовый адрес>/time-table?vagon=<номер вагона>. Код «Telegram» — QR-код в вагоне для пассажира: ссылка на бота
 * t.me/<бот>?start=w<номер вагона>, бот подписывает пассажира на рейс вагона. Вид «Telegram» есть, только если бот
 * настроен на сервере.
 */

const KINDS = [
  { id: 'wagon', text: 'Вагон' },
  { id: 'station', text: 'Станция' },
  { id: 'telegram', text: 'Telegram' },
]

/** Текст над кодом по виду. */
const TOP_TEXT: Record<QrKind, string> = {
  wagon: t('Онлайн табло и подача жалоб'),
  station: t('Онлайн табло и подача жалоб'),
  telegram: t('Уведомления о рейсе в Telegram'),
}

// имя бота: вид «Telegram» — только при настроенном боте; своя загрузка, список её не ждёт
const bot = ref<string | null>(null)
fetchTelegramState()
  .then((state) => (bot.value = state.bot))
  .catch(notifyError)
const kinds = computed(() => KINDS.filter((k) => k.id !== 'telegram' || bot.value))
const topText = computed(() => TOP_TEXT[kind.value])

const kind = ref<QrKind>('wagon')
const items = ref<QrItem[]>([])
// панель плавает поверх списка на узком окне: решает DesktopFrame
const floating = ref(false)

// другой вид — другой список: отметки сняты
watch(kind, () => (items.value = []))
</script>
