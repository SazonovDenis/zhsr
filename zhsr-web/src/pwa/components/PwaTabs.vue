<template>
  <nav class="pwa-tabs">
    <router-link
      v-for="tab in tabs"
      :key="tab.name"
      :to="{ name: tab.name }"
      class="pwa-tabs__tab"
      :class="{ 'pwa-tabs__tab--active': route.name === tab.name }"
      @click="onTab(tab.name)"
    >
      <span class="pwa-tabs__icon">
        <SvgIcon v-if="tab.svg" :name="tab.svg" size="1.3rem" />
        <q-icon v-else :name="tab.icon" size="1.4rem" />
        <span
          v-if="tab.badge"
          class="pwa-tabs__badge q-py-none q-px-xs"
          :class="{ 'pwa-tabs__badge--neutral': tab.neutral }"
          >{{ tab.badge }}</span
        >
      </span>
      <span class="pwa-tabs__label">{{ t(tab.label) }}</span>
    </router-link>
  </nav>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'

import { fetchLnpTrips } from '@/api/session'
import { fetchCurrentState, menuCount } from '@/api/state'
import { t } from '@/boot/i18n'
import { canSeeAnalytics } from '@/shared/analytics/rights'
import { bus } from '@/shared/bus'
import type { IconName } from '@/shared/icons/icons'
import SvgIcon from '@/shared/icons/SvgIcon.vue'
import { loadCached } from '@/shared/offline/cache'
import { RoleType } from '@/shared/constants/systemDicts'
import { hasRole, loadCurrentUser } from '@/shared/user'
import { lnpTrips } from '../home/homeState'

/**
 * Нижняя панель вкладок мобильной части: «Профиль», «Аналитика» (кому доступна — canSeeAnalytics), «Рейс», «Заявки»
 * (число — заявки, ожидающие обработки; у ЛНП «ждут меня + не назначены»), «Проверки». У «Рейса» начальника поезда — нейтральное число его рейсов
 * (листов вкладки), если их больше одного; повторное нажатие на открытую вкладку листает их по кругу.
 */
const route = useRoute()

const requests = ref<number | string>(0)

async function loadTrips() {
  try {
    if (!hasRole(await loadCurrentUser(), RoleType.LNP)) return
    lnpTrips.value = (await loadCached('lnp-trips', fetchLnpTrips)).data
  } catch {
    // счётчик: ошибку осознанно не показываем
  }
}

async function loadState() {
  void loadTrips()
  try {
    requests.value = menuCount((await loadCached('state', fetchCurrentState)).data.counters, 'requests')
  } catch {
    // счётчик: ошибку осознанно не показываем — без связи и без копии счётчик просто не виден
  }
}

interface Tab {
  name: string
  label: string
  icon?: string
  svg?: IconName
  badge?: number | string
  /** число — справочное, а не «ждёт действия»: серым */
  neutral?: boolean
}

const tabs = computed<Tab[]>(() => [
  // профиль — первым
  { name: 'pwa-profile', label: 'Профиль', svg: 'user' },
  ...(canSeeAnalytics() ? [{ name: 'pwa-analytics', label: 'Аналитика', svg: 'analytics' as const }] : []),
  {
    name: 'pwa-home',
    label: 'Рейс',
    icon: 'today',
    badge: lnpTrips.value.length > 1 ? lnpTrips.value.length : 0,
    neutral: true,
  },
  { name: 'pwa-requests', label: 'Заявки', svg: 'requests', badge: requests.value },
  { name: 'pwa-checks', label: 'Проверки', svg: 'checks' },
])

/** Повторное нажатие на открытую вкладку «Рейс» — следующий лист рейса. */
function onTab(name: string) {
  if (name === 'pwa-home' && route.name === name) bus.emit('pwa-trip-next')
}

const onRefresh = () => void loadState()
bus.on('state-refresh', onRefresh)
bus.on('connection-restored', onRefresh)
onBeforeUnmount(() => {
  bus.off('state-refresh', onRefresh)
  bus.off('connection-restored', onRefresh)
})

onMounted(loadState)
</script>

<style scoped lang="scss">
.pwa-tabs {
  display: grid;
  flex: none;
  // все вкладки в одну строку, поровну
  grid-auto-columns: 1fr;
  grid-auto-flow: column;
  // цвет верхней строки
  background: var(--zs-header-bg);
}

.pwa-tabs__tab {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 0.1rem;
  min-height: 3.1rem;
  padding: 0.3rem 0 calc(0.3rem + env(safe-area-inset-bottom));
  color: $zs-menu-fg-muted;
  font-size: 0.7rem;
  font-weight: 500;
  text-decoration: none;

  // выделенный пункт — прямоугольник цвета выделенного пункта меню десктопа на всю ячейку, без зазоров
  &--active {
    background: $zs-menu-active-bg;
    color: #fff;
    font-weight: 700;
  }
}

.pwa-tabs__icon {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 1.6rem;
  height: 1.6rem;
  border-radius: 0.4rem;
}

.pwa-tabs__badge {
  position: absolute;
  top: -0.4rem;
  right: -1.1rem;
  min-width: 1.1rem;
  height: 1.1rem;
  border-radius: 0.6rem;
  background: #c62828;
  color: #fff;
  font-size: 0.7rem;
  font-weight: 700;
  line-height: 1.1rem;
  text-align: center;
  white-space: nowrap;

  &--neutral {
    background: #d5d9e0;
    color: $zs-text;
  }
}
</style>
