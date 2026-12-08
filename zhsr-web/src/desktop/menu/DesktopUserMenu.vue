<template>
  <!-- клики здесь не сворачивают левое меню: до aside они не доходят -->
  <div class="user-block q-py-xs" :class="{ 'user-block--collapsed': collapsed }" @click.stop>
    <!-- блок внизу панели: подменю раскрывается вверх, над пользователем -->
    <div v-if="open" class="user-block__submenu">
      <!-- сведения о сборке сервера и клиента: не пункт, а справка над языками — только администратору, в развёрнутом
           меню -->
      <template v-if="!collapsed && hasRole(user, RoleType.ADMIN)">
        <BuildInfo class="user-block__build q-py-xs q-pr-md q-pl-lg" />
        <div class="user-block__separator q-my-xs q-mr-md q-ml-lg" />
      </template>
      <button
        v-for="option in LOCALES"
        :key="option.value"
        type="button"
        class="user-block__sub-item q-py-none q-pr-md q-pl-lg"
        :class="{ 'user-block__sub-item--active': option.value === locale }"
        :title="option.label"
        @click="choose(option.value)"
      >
        {{ collapsed ? option.short : option.label }}
      </button>
      <div class="user-block__separator q-my-xs q-mr-md q-ml-lg" />
      <!-- уведомления в Telegram: одна кнопка — подписаться (диалог с QR-кодом ссылки для телефона) или отписаться -->
      <button
        type="button"
        class="user-block__sub-item q-py-none q-pr-md q-pl-lg"
        :title="telegramTitle"
        :disabled="!telegram.state.value?.bot || telegram.loading.value"
        @click="onTelegram"
      >
        <q-icon name="send" size="1.1rem" />
        <span v-if="!collapsed">{{ telegramLabel }}</span>
      </button>
      <div class="user-block__separator q-my-xs q-mr-md q-ml-lg" />
      <button
        type="button"
        class="user-block__sub-item q-py-none q-pr-md q-pl-lg"
        :title="t('Сменить пароль')"
        @click="onChangePassword"
      >
        <q-icon name="lock" size="1.1rem" />
        <span v-if="!collapsed">{{ t('Сменить пароль') }}</span>
      </button>
      <button
        type="button"
        class="user-block__sub-item q-py-none q-pr-md q-pl-lg"
        :title="isOnline ? t('Выход') : t('Для выхода нужна связь')"
        :disabled="!isOnline"
        @click="onLogout"
      >
        <q-icon name="logout" size="1.1rem" />
        <span v-if="!collapsed">{{ t('Выход') }}</span>
      </button>
      <div class="user-block__separator user-block__separator--wide" />
    </div>

    <!-- клик по пользователю разворачивает подменю прямо в панели: язык, смена пароля и выход -->
    <button
      type="button"
      class="user-block__user q-py-xs q-px-sm"
      :class="{ 'user-block__user--open': open }"
      :title="`${user.name}, ${roles}`"
      @click="toggle"
    >
      <SvgIcon name="user" class="user-block__icon" />
      <span v-if="!collapsed" class="user-block__text">
        <span class="user-block__name">{{ user.name }}</span>
        <span class="user-block__role">{{ roles }}</span>
      </span>

      <SvgIcon v-if="!collapsed" name="chevron-down" size="0.8rem" class="user-block__chevron q-ml-auto" />
    </button>
  </div>
</template>

<script setup lang="ts">
import { computed, watch } from 'vue'
import { useRouter } from 'vue-router'

import type { CurrentUser } from '@/api/session'
import ChangePasswordDialog from '@/auth/ChangePasswordDialog.vue'
import type { MessageLanguages } from '@/boot/i18n'
import { i18n, t } from '@/boot/i18n'
import BuildInfo from '@/shared/components/BuildInfo.vue'
import { openDialog } from '@/shared/components/dialog/openDialog'
import TelegramLinkDialog from '@/shared/components/telegram/TelegramLinkDialog.vue'
import { RoleType } from '@/shared/constants/systemDicts'
import SvgIcon from '@/shared/icons/SvgIcon.vue'
import { compareText } from '@/shared/format'
import { dictManager } from '@/shared/dict/DictManager'
import { LOCALES } from '@/shared/locale'
import { notifyError } from '@/shared/errors'
import { isOnline } from '@/shared/network'
import { useTelegramSubscription } from '@/shared/telegram'
import { chooseLocale, hasRole, logoutUser } from '@/shared/user'
import { menuState, USER_MENU_GROUP } from './menuState'

/**
 * Текущий пользователь внизу левого меню: иконка, фамилия и роль. Клик по пользователю разворачивает подменю прямо
 * в панели, как у «Администрирования»: языки, подписка на уведомления в Telegram, смена пароля и выход; администратору
 * над языками — сведения о сборке. Выход завершает сеанс на сервере и переводит на страницу входа. Подписка — одна
 * кнопка: не подписан — диалог со ссылкой подписки QR-кодом (TelegramLinkDialog), подписан — отписка. В свёрнутом
 * меню — иконка пользователя (подсказка — фамилия и роль); подменю разворачивается так же, с кодами языков и иконками
 * подписки, смены пароля и выхода.
 */
const props = defineProps<{ user: CurrentUser; collapsed: boolean }>()

// роли совмещаются: все роли пользователя через запятую
const roles = computed(() =>
  props.user.roles
    .map((r) => dictManager.getValue('Role', r))
    .sort(compareText)
    .join(', '),
)

const router = useRouter()

const locale = computed(() => i18n.global.locale.value)

// подменю пользователя развёрнуто: оно одна из групп меню (menuState.openGroup)
const open = computed(() => menuState.openGroup === USER_MENU_GROUP)

function toggle() {
  menuState.openGroup = open.value ? null : USER_MENU_GROUP
}

function choose(value: MessageLanguages) {
  chooseLocale(value)
  menuState.openGroup = null
}

async function onLogout() {
  if (await logoutUser()) await router.push({ name: 'login' })
}

// подписка на уведомления в Telegram: состояние загружается при каждом раскрытии подменю
const telegram = useTelegramSubscription()
watch(open, (value) => {
  if (value) void telegram.load()
})

const telegramLabel = computed(() =>
  telegram.state.value?.subscribed ? t('Отписаться от Telegram') : t('Подписаться в Telegram'),
)

// подсказка недоступной кнопки — причина: загрузка, ошибка, бот не настроен
const telegramTitle = computed(() => {
  if (telegram.loading.value) return t('Загрузка')
  if (telegram.error.value) return telegram.error.value.text
  if (!telegram.state.value?.bot) return t('Бот Telegram не настроен')
  return telegram.state.value.subscribed
    ? t('Отписаться от уведомлений в Telegram')
    : t('Подписаться на уведомления в Telegram')
})

async function onTelegram() {
  if (telegram.state.value?.subscribed) {
    await telegram.unsubscribe()
    if (telegram.error.value) notifyError(new Error(telegram.error.value.text))
    return
  }
  menuState.openGroup = null
  await openDialog(TelegramLinkDialog)
}

function onChangePassword() {
  menuState.openGroup = null
  void openDialog(ChangePasswordDialog)
}
</script>

<style scoped lang="scss">
.user-block {
  display: flex;
  flex-direction: column;
  // промежуток между подменю и пользователем — как отступ блока сверху (q-py-xs): строка пользователя стоит от черты
  // над ней одинаково, раскрыто подменю или нет
  gap: 0.25rem;
  color: $zs-menu-fg;
  cursor: default;

  &--collapsed {
    align-items: center;
  }
}

.user-block__user {
  display: flex;
  align-items: center;
  gap: 0.6rem;
  width: 100%;

  .user-block--collapsed & {
    width: auto;
  }

  border: 0;
  border-radius: 0.3rem;
  background: transparent;
  color: inherit;
  font: inherit;
  line-height: 1.3;
  text-align: left;
  cursor: pointer;

  &:hover {
    background: rgba(255, 255, 255, 0.08);
  }
}

// подменю раскрывается вверх: свёрнутое — шеврон вверх, раскрытое — вниз
.user-block__chevron {
  transform: rotate(180deg);
  transition: transform 0.15s;

  .user-block__user--open & {
    transform: none;
  }
}

// подменю — пункты с отступом под ФИО, как пункты группы «Администрирование»
.user-block__submenu {
  display: flex;
  flex-direction: column;
  gap: 0.1rem;

  .user-block--collapsed & {
    align-self: stretch;
    align-items: center;
  }
}

.user-block__sub-item {
  display: flex;
  align-items: center;
  gap: 0.5rem;
  height: 2rem;
  border: 0;
  border-radius: 0.3rem;
  background: transparent;
  color: $zs-menu-fg;
  font: inherit;
  font-size: 0.8rem;
  text-align: left;
  cursor: pointer;

  &:hover {
    background: rgba(255, 255, 255, 0.08);
  }

  &--active {
    background: rgba(255, 255, 255, 0.14);
    color: #fff;
  }

  &:disabled {
    background: transparent;
    opacity: 0.5;
    cursor: default;
  }

  .user-block--collapsed & {
    justify-content: center;
    width: 2.8rem;
    padding: 0;
  }
}

.user-block__build {
  color: $zs-menu-fg-muted;
}

.user-block__separator {
  border-top: 0.0625rem solid rgba(255, 255, 255, 0.14);

  .user-block--collapsed & {
    width: 2.8rem;
    margin: 0.3rem 0;
  }

  // во всю ширину меню: за боковой отступ обёртки блока пользователя (DesktopMenu, 0.5rem)
  &--wide {
    margin: 0.3rem -0.5rem 0;

    .user-block--collapsed & {
      align-self: stretch;
      width: auto;
      margin: 0.3rem 0 0;
    }
  }
}

.user-block__text {
  display: flex;
  flex-direction: column;
  gap: 0.1rem;
  min-width: 0;
}

.user-block__name {
  overflow: hidden;
  color: #fff;
  font-size: 0.8rem;
  font-weight: 600;
  white-space: nowrap;
  text-overflow: ellipsis;
}

// роли не обрезаются: не помещаются в строку — переносятся
.user-block__role {
  overflow: hidden;
  color: $zs-menu-fg-muted;
  font-size: 0.8rem;
  // одной строкой, лишнее — многоточием (полностью — в подсказке): при разворачивании меню ширина растёт плавно, и
  // переносимый текст на это время вытягивал блок в несколько строк — высота прыгала
  white-space: nowrap;
  text-overflow: ellipsis;
}
</style>
