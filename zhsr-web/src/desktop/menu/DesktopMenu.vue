<template>
  <!-- клик по свободному месту меню сворачивает и разворачивает его; клики по пунктам до сюда не доходят -->
  <aside class="desktop-menu" :class="{ 'desktop-menu--collapsed': collapsed }" @click="onToggleClick">
    <div class="desktop-menu__brand q-pa-md">
      <!-- знак без фона, вариант для тёмного меню -->
      <SvgIcon name="logo-dark" size="1.6rem" />
      <span v-if="!collapsed" class="desktop-menu__brand-name">Jolserik</span>
    </div>

    <nav class="desktop-menu__list q-py-none q-px-sm">
      <DesktopMenuItem
        v-for="item in visibleItems"
        :key="item.id"
        :item="item"
        :active="isActive(item)"
        :collapsed="collapsed"
        :count="menuCount(counters, item.id)"
        @click.stop="select(item)"
      />

      <!-- «Администрирование» — последним в верхней группе; пункты раскрываются вниз, под заголовком группы. Пункт без
           route — раздел пока не сделан: виден, но не выбирается -->
      <div class="desktop-menu__admin">
        <button
          type="button"
          class="desktop-menu__group q-py-none q-px-md"
          :title="t(menu.admin.label)"
          @click.stop="onAdminClick"
        >
          <span class="desktop-menu__item-body">
            <SvgIcon v-if="menu.admin.icon" :name="menu.admin.icon" />
            <span v-if="!collapsed" class="desktop-menu__label">{{ t(menu.admin.label) }}</span>
          </span>
          <SvgIcon
            v-if="!collapsed"
            name="chevron-down"
            size="0.8rem"
            class="desktop-menu__chevron"
            :class="{ 'desktop-menu__chevron--open': adminOpen }"
          />
        </button>
        <template v-if="adminOpen && !collapsed">
          <template v-for="item in visibleAdminItems" :key="item.id">
            <!-- подгруппа: раскрытие одной сворачивает другую -->
            <template v-if="isMenuGroup(item)">
              <button
                type="button"
                class="desktop-menu__subgroup q-py-none q-pr-md"
                :title="t(item.label)"
                @click.stop="toggleSubGroup(item.id)"
              >
                <span class="desktop-menu__label">{{ t(item.label) }}</span>
                <SvgIcon
                  name="chevron-down"
                  size="0.7rem"
                  class="desktop-menu__chevron"
                  :class="{ 'desktop-menu__chevron--open': menuState.openSubGroup === item.id }"
                />
              </button>
              <template v-if="menuState.openSubGroup === item.id">
                <DesktopMenuItem
                  v-for="sub in item.items.filter(roleVisible)"
                  :key="sub.id"
                  :item="sub"
                  indent
                  class="desktop-menu__deep"
                  :active="isActive(sub)"
                  :collapsed="collapsed"
                  :count="menuCount(counters, sub.id)"
                  :disabled="!sub.route"
                  @click.stop="bus.emit(menuEvent(sub))"
                />
              </template>
            </template>
            <DesktopMenuItem
              v-else
              :item="item"
              indent
              :active="isActive(item)"
              :collapsed="collapsed"
              :count="menuCount(counters, item.id)"
              :disabled="!item.route"
              @click.stop="bus.emit(menuEvent(item))"
            />
          </template>
        </template>
      </div>
    </nav>

    <div v-if="user" class="desktop-menu__user q-py-none q-px-sm">
      <DesktopUserMenu :user="user" :collapsed="collapsed" />
    </div>
  </aside>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, shallowRef, watch } from 'vue'
import { useRoute } from 'vue-router'

import type { CurrentUser } from '@/api/session'
import { fetchCurrentState, menuCount } from '@/api/state'
import { t } from '@/boot/i18n'
import { bus } from '@/shared/bus'
import SvgIcon from '@/shared/icons/SvgIcon.vue'
import { isMenuAutoCollapsed } from '@/shared/screen'
import { hasRole, loadCurrentUser } from '@/shared/user'
import { MENU_COLLAPSED_WIDTH, MENU_WIDTH, menuState } from './menuState'
import DesktopMenuItem from './DesktopMenuItem.vue'
import DesktopUserMenu from './DesktopUserMenu.vue'
import type { MenuItem } from './menu'
import { isMenuGroup, menu, menuEvent } from './menu'

/**
 * Левое меню десктопной части.
 *
 * Пункты описаны в menu.json. Выбранный пункт отправляет в шину событие `menu-<id>`, а переход выполняет layout.
 * Меню само слушает события `menu-collapse` и `menu-expand`, и клик по свободному месту меню отправляет их же:
 * свернуть и развернуть меню можно из любого места приложения.
 * Пока пользователь не сворачивал меню сам, оно сворачивается само на узком окне (уже 1300px), как в макете.
 */

const route = useRoute()

// Свёрнуто ли меню. Пока пользователь сам не сворачивал и не разворачивал меню (menuState.userCollapsed = null), оно
// сворачивается само: на узком окне (уже 1300px) или когда фрейму с правой панелью не хватает места при развёрнутом
// меню (menuState.panelNeedsSpace, решает DesktopFrame). Выбор пользователя дальше сохраняется
const collapsed = computed(() => menuState.userCollapsed ?? (isMenuAutoCollapsed() || menuState.panelNeedsSpace))
const adminOpen = computed(() => menuState.openGroup === menu.admin.id)
const user = shallowRef<CurrentUser | null>(null)
// пункты с ролями видны только этим ролям
const roleVisible = (item: MenuItem) => !item.roles || item.roles.some((r) => hasRole(user.value, r))
const visibleItems = computed(() => menu.items.filter(roleVisible))
const visibleAdminItems = computed(() => menu.admin.items.filter(roleVisible))

// счётчики пунктов меню из текущего состояния (fetchCurrentState); загружаются при показе меню, после
// восстановления связи и по событию шины state-refresh — его отправляет тот, кто изменил данные, влияющие на счётчики
const counters = shallowRef<Record<string, number>>({})

// счётчики: ошибку их загрузки осознанно не показываем — пункты меню остаются без чисел
async function loadState() {
  try {
    counters.value = (await fetchCurrentState()).counters
  } catch {
    counters.value = {}
  }
}

const onStateRefresh = () => void loadState()
bus.on('state-refresh', onStateRefresh)
bus.on('connection-restored', onStateRefresh)

onMounted(async () => {
  user.value = await loadCurrentUser()
  await loadState()
})

const onCollapse = () => (menuState.userCollapsed = true)
const onExpand = () => (menuState.userCollapsed = false)
bus.on('menu-collapse', onCollapse)
bus.on('menu-expand', onExpand)
onBeforeUnmount(() => {
  bus.off('menu-collapse', onCollapse)
  bus.off('menu-expand', onExpand)
  bus.off('state-refresh', onStateRefresh)
  bus.off('connection-restored', onStateRefresh)
})

function onToggleClick() {
  bus.emit(collapsed.value ? 'menu-expand' : 'menu-collapse')
}

function select(item: MenuItem) {
  bus.emit(menuEvent(item))
}

// в свёрнутом меню пунктам группы показаться негде: меню разворачивается и сразу показывает их
function onAdminClick() {
  if (collapsed.value) {
    menuState.openGroup = menu.admin.id
    bus.emit('menu-expand')
    return
  }
  menuState.openGroup = adminOpen.value ? null : menu.admin.id
}

function toggleSubGroup(id: string) {
  menuState.openSubGroup = menuState.openSubGroup === id ? null : id
}

// открыта страница из подгруппы — подгруппа раскрыта
const activeSubGroup = computed(
  () => menu.admin.items.find((item) => isMenuGroup(item) && item.items.some((sub) => isActive(sub)))?.id ?? null,
)
watch(
  activeSubGroup,
  (id) => {
    if (id) menuState.openSubGroup = id
  },
  { immediate: true },
)

function isActive(item: MenuItem): boolean {
  return !!item.route && route.name === item.route
}
</script>

<style scoped lang="scss">
.desktop-menu {
  display: flex;
  flex: none;
  flex-direction: column;
  width: v-bind(MENU_WIDTH);
  // прокручивается только список пунктов, меню пользователя внизу стоит на месте
  overflow: hidden;
  background: var(--zs-header-bg);
  color: #fff;
  cursor: pointer;
  transition: width 0.15s;

  &--collapsed {
    width: v-bind(MENU_COLLAPSED_WIDTH);
  }
}

.desktop-menu__brand {
  display: flex;
  align-items: center;
  gap: 0.6rem;
}

.desktop-menu__brand-name {
  font-size: 1.1rem;
  font-weight: 700;
  letter-spacing: 0;
  white-space: nowrap;
}

.desktop-menu__list {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 0.1rem;
  min-height: 0;
  overflow-x: hidden;
  overflow-y: auto;

  // пункты не сжимаются, когда их больше, чем помещается: список прокручивается
  > * {
    flex: none;
  }

  // полоса прокрутки на тёмном меню: тонкая, светлая, полупрозрачная, без фона и без кнопок
  scrollbar-width: thin;
  scrollbar-color: rgba(255, 255, 255, 0.25) transparent;

  &::-webkit-scrollbar {
    width: 0.4rem;
  }

  &::-webkit-scrollbar-track,
  &::-webkit-scrollbar-corner {
    background: transparent;
  }

  &::-webkit-scrollbar-button {
    display: none;
  }

  &::-webkit-scrollbar-thumb {
    border-radius: 0.2rem;
    background: rgba(255, 255, 255, 0.25);
  }
}

.desktop-menu__admin {
  display: flex;
  flex-direction: column;
  gap: 0.1rem;
}

.desktop-menu__group {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 0.5rem;
  height: 2.4rem;
  border: 0;
  border-radius: 0.3rem;
  background: transparent;
  // как соседние пункты меню (DesktopMenuItem)
  color: $zs-menu-fg;
  font: inherit;
  font-size: 0.9rem;
  font-weight: 500;
  text-align: left;
  cursor: pointer;

  .desktop-menu--collapsed & {
    justify-content: center;
  }
}

.desktop-menu__item-body {
  display: flex;
  align-items: center;
  gap: 0.6rem;
  min-width: 0;
}

.desktop-menu__label {
  white-space: nowrap;
}

.desktop-menu__user {
  flex: none;
  border-top: 0.0625rem solid rgba(255, 255, 255, 0.15);
}

// группа раскрывается вниз: свёрнутая — шеврон вниз, раскрытая — вверх
.desktop-menu__chevron {
  transition: transform 0.15s;

  &--open {
    transform: rotate(180deg);
  }
}

// подгруппа администрирования: заголовок на уровне пунктов группы, её пункты — глубже
.desktop-menu__subgroup {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
  flex: none;
  height: 2rem;
  padding-left: 2.7rem;
  border: 0;
  border-radius: 0.3rem;
  background: none;
  color: $zs-menu-fg;
  font: inherit;
  font-size: 0.8rem;
  font-weight: 500;
  text-align: left;
  cursor: pointer;

  &:hover {
    background: rgba(255, 255, 255, 0.06);
  }
}

// пункты подгруппы — на ступень глубже её заголовка
.desktop-menu__admin .desktop-menu__deep {
  padding-left: 3.7rem;
}
</style>
