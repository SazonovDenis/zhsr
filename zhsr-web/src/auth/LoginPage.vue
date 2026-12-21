<template>
  <q-page class="login-page q-pa-md" :class="{ 'login-page--mobile': isMobile }">
    <form ref="formEl" class="login-page__card q-pa-lg" @submit.prevent="submit">
      <!-- выбор языка — в рамке формы, справа от названия -->
      <div class="login-page__brand q-mb-sm">
        <SvgIcon name="logo" size="2.1rem" />
        <span class="login-page__title">Jolserik</span>
        <LanguageSwitcher
          class="login-page__lang q-ml-auto"
          icon-size="1.3rem"
          menu-anchor="bottom right"
          menu-self="top right"
        />
      </div>

      <!-- вход потребовался по пути на страницу (?redirect): после входа — переход на неё -->
      <InfoPanel v-if="returnNotice" class="q-mb-sm">{{ returnNotice }}</InfoPanel>

      <FormField label="Логин">
        <TextInput v-model="username" />
      </FormField>
      <FormField label="Пароль">
        <TextInput v-model="password" password />
      </FormField>

      <div v-if="queued > 0 && owner" class="login-page__warning">
        {{ warning }}
      </div>

      <ErrorBox v-if="error" :error="error" class="login-page__error q-py-sm q-px-md" />

      <!-- синяя стандартная: на телефоне — как кнопки страниц телефона (zs-pwa-btn) -->
      <q-btn
        type="submit"
        unelevated
        no-caps
        color="primary"
        :class="{ 'zs-pwa-btn': isMobile }"
        :label="t('Войти')"
        :loading="running"
      />
      <SoftRouteLink class="self-center q-mt-md" text="Электронное табло" :to="{ name: 'time-table' }" />
    </form>

    <!-- низ окна: сведения о сборке — бледно, справа; под ними панель быстрого входа -->
    <div class="login-page__bottom">
      <BuildInfo class="login-page__build q-pa-sm" />

      <!-- быстрый вход демо-пользователями — только если БД сервера с демо-данными: клик заполняет логин и пароль -->
      <div v-if="demo" class="login-page__dev q-py-sm q-px-md">
        <span class="login-page__dev-title">{{ t('Демо вход') }}:</span>
        <button
          v-for="u in DEMO_LOGINS"
          :key="u.login"
          type="button"
          class="login-page__dev-user q-py-xs q-px-sm"
          @click="fillDemo(u.login, u.password)"
        >
          <b>{{ u.login }}</b> {{ u.name }}
        </button>
      </div>
    </div>
  </q-page>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { isPasswordChangeRequired } from '@/api/http'
import { DEMO_LOGINS, fetchDemo, login } from '@/api/session'
import { t } from '@/boot/i18n'
import BuildInfo from '@/shared/components/BuildInfo.vue'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import InfoPanel from '@/shared/components/InfoPanel.vue'
import { openDialog } from '@/shared/components/dialog/openDialog'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import { clearOutbox } from '@/shared/offline/outbox'
import { homeRouteName } from '@/shared/homeRoute'
import { lastLogin, loadCurrentUser, rememberLogin } from '@/shared/user'
import SoftRouteLink from '@/shared/components/form/SoftRouteLink.vue'
import FormField from '@/shared/components/form/FormField.vue'
import TextInput from '@/shared/components/form/TextInput.vue'
import LanguageSwitcher from '@/shared/components/LanguageSwitcher.vue'
import { db } from '@/shared/db/db'
import { isMobile } from '@/shared/device'
import SvgIcon from '@/shared/icons/SvgIcon.vue'
import ForeignQueueDialog from './ForeignQueueDialog.vue'
import { afterLogin, returnFrameName } from './returnTo'

/**
 * Заготовка страницы входа: логин, пароль и «Войти». После входа — страница, где потребовался вход (?redirect,
 * auth/returnTo), иначе раздел по роли пользователя (homeRouteName); часть приложения (мобильная или
 * десктопная) выбирается по устройству (см. src/router/index.ts). Язык можно сменить до входа — переключатель в рамке
 * формы. На десктопе форма — карточкой в верхней трети окна; на телефоне — прижата к верху, без фона страницы и рамки.
 * Логин подставляется — последнего вошедшего. На телефоне лежат его неотправленные записи — страница предупреждает об
 * этом; вход другого пользователя удаляет их после подтверждения.
 * При dev-запуске внизу страницы — панель быстрого входа демо-пользователями (DEMO_LOGINS); в сборке продукта
 * её нет.
 */

// БД сервера с демо-данными (db_info.demo) — показывается быстрый вход
const demo = ref(false)

const router = useRouter()
const route = useRoute()

// куда ведёт вход: «Войдите в приложение, чтобы перейти в «Заявки»»; раздел не найден — без названия
const returnNotice = computed(() => {
  if (!route.query.redirect) return null
  const frame = returnFrameName(router, route.query)
  return frame
    ? t('Войдите в приложение, чтобы перейти в «{frame}»', { frame: t(frame) })
    : t('Войдите в приложение, чтобы перейти по ссылке')
})

const username = ref('')
const password = ref('')
const running = ref(false)
// ошибка формы: проверки (formError) или запроса (shownError, запрос второй строкой); null — ошибки нет
const error = ref<ShownError | null>(null)

// последний вошедший и сколько его записей ждёт отправки
const owner = ref('')
const queued = ref(0)

// при открытии страницы фокус — в поле логина; логин подставлен — в поле пароля
const formEl = ref<HTMLFormElement | null>(null)
onMounted(async () => {
  const inputs = formEl.value?.querySelectorAll('input')
  inputs?.[0]?.focus()
  // признак демо-БД — подсказка, а не данные формы: сервер недоступен — быстрого входа просто нет, ошибку входа
  // покажет сама форма (осознанно не показываем)
  fetchDemo()
    .then((v) => (demo.value = v))
    .catch(() => (demo.value = false))
  queued.value = await db.outbox.count()
  owner.value = await lastLogin()
  if (owner.value && !username.value) {
    username.value = owner.value
    inputs?.[1]?.focus()
  }
})

const warning = computed(() =>
  t(
    'На телефоне есть неотправленные записи пользователя {login}: {n}. При входе другого пользователя они будут удалены.',
    { login: owner.value, n: queued.value },
  ),
)

// входит другой, а на телефоне записи прежнего
const isOther = () => queued.value > 0 && !!owner.value && username.value.trim() !== owner.value

// быстрый вход: заполнить логин фиктивного пользователя и пароль (у каждого пользователя свой — DEMO_LOGINS)
function fillDemo(login: string, demoPassword: string) {
  username.value = login
  password.value = demoPassword
  error.value = null
}

async function submit() {
  error.value = null
  const other = isOther()
  if (other && !(await openDialog(ForeignQueueDialog, { login: owner.value, count: queued.value }))) return
  running.value = true
  try {
    await login(username.value, password.value)
    // записи удаляются только после успешного входа: неверный пароль ничего не стирает
    if (other) await clearOutbox()
    await rememberLogin(username.value.trim())
    // локальная БД сверяется с сервером до загрузки страниц
    const user = await loadCurrentUser(true)
    await router.replace(afterLogin(router, route.query, homeRouteName(user)))
  } catch (e) {
    // нужно сменить пароль: переход на страницу смены пароля уже выполнен (onPasswordChangeRequired)
    if (isPasswordChangeRequired(e)) return
    error.value = shownError(e)
  } finally {
    running.value = false
  }
}
</script>

<style scoped lang="scss">
// форма — в верхней трети окна: свободное место над ней и под ней делится как 1 : 2
.login-page {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  background: $zs-bg-header;

  &::before {
    content: '';
    flex: 1;
  }

  &::after {
    content: '';
    flex: 2;
  }

  // телефон: форма прижата к верху, без фона страницы и без рамки карточки
  &--mobile {
    padding: 0;
    background: #fff;

    &::before {
      display: none;
    }
  }
}

.login-page--mobile .login-page__card {
  width: 100%;
  border: 0;
  border-radius: 0;
  box-shadow: none;
}

// выбор языка в строке с названием — крупнее обычного (иконка 1.3rem, код языка 0.9rem) и не сжимается, в обоих
// вариантах
.login-page__lang {
  flex: none;
  color: $zs-text-muted;

  :deep(.language-switcher__short) {
    font-size: 0.9rem;
  }
}

.login-page__card {
  display: flex;
  flex-direction: column;
  gap: 1rem;
  width: 22rem;
  max-width: 100%;
  border: 0.0625rem solid $zs-border;
  border-radius: 0.3rem;
  background: #fff;
  box-shadow: 0 0.8rem 1.9rem rgba(0, 0, 0, 0.08);
}

.login-page__brand {
  display: flex;
  align-items: center;
  gap: 0.8rem;
}

.login-page__title {
  color: $zs-menu-bg;
  font-size: 1.5rem;
  font-weight: 700;
  letter-spacing: 0;
}

.login-page__error {
  border-radius: 0.3rem;
  background: $zs-error-bg;
  color: $zs-error-fg;
  font-size: 0.8rem;
}

// низ окна: сведения о сборке справа, под ними панель быстрого входа
.login-page__bottom {
  position: absolute;
  right: 0;
  bottom: 0;
  left: 0;
  display: flex;
  flex-direction: column;
}

.login-page__build {
  align-self: flex-end;
  color: $zs-text-muted;
  opacity: 0.5;
}

.login-page__dev {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: center;
  gap: 0.5rem;
  border-top: 0.0625rem dashed $zs-border;
  color: $zs-text-muted;
  font-size: 0.8rem;
}

.login-page__dev-user {
  border: 0.0625rem solid $zs-border;
  border-radius: 0.3rem;
  background: #fff;
  color: inherit;
  font: inherit;
  cursor: pointer;

  &:hover {
    border-color: $primary;
  }
}

.login-page__warning {
  padding: 0.6rem 0.9rem;
  border-radius: 0.3rem;
  background: #fff1cc;
  color: #5c3d00;
  font-size: 0.8rem;
}
</style>
