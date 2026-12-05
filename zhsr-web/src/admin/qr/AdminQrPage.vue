<template>
  <DesktopFrame v-model:floating="floating">
    <template #header>
      <h1 class="desktop-frame__title">{{ t('Генератор QR-кодов') }}</h1>
    </template>

    <!-- переключатель вида стоит в панели фильтров списка первым, перед всеми фильтрами -->
    <QrWagonList v-if="kind === 'wagon'" @items="items = $event">
      <template #kind><CbSegment v-model="kind" single required :values="KINDS" /></template>
    </QrWagonList>
    <QrStationList v-else @items="items = $event">
      <template #kind><CbSegment v-model="kind" single required :values="KINDS" /></template>
    </QrStationList>

    <template #right>
      <QrPanel :items="items" />
    </template>
  </DesktopFrame>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'

import { t } from '@/boot/i18n'
import DesktopFrame from '@/desktop/frame/DesktopFrame.vue'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import QrPanel from './QrPanel.vue'
import QrStationList from './QrStationList.vue'
import QrWagonList from './QrWagonList.vue'
import type { QrItem, QrKind } from './qrCode'

/**
 * Генератор QR-кодов (администратор): переключатель «Вагон / Станция» и список выбранного вида — вагоны (QrWagonList)
 * или станции маршрутов (QrStationList). В списке можно отметить несколько строк; справа всегда панель с параметрами
 * кода и «Скачать» (QrPanel): для одной строки — файл кода, для нескольких — архив.
 * Адрес в коде ведёт на онлайн-табло (/time-table): <базовый адрес>/time-table?station=<код станции> и
 * <базовый адрес>/time-table?vagon=<номер вагона>.
 */

const KINDS = [
  { id: 'wagon', text: 'Вагон' },
  { id: 'station', text: 'Станция' },
]

const kind = ref<QrKind>('wagon')
const items = ref<QrItem[]>([])
// панель плавает поверх списка на узком окне: решает DesktopFrame
const floating = ref(false)

// другой вид — другой список: отметки сняты
watch(kind, () => (items.value = []))
</script>
