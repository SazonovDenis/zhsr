<template>
  <DialogFrame
    v-model:show="show"
    width="30rem"
    min-height="lg"
    :title="t('Подписка на уведомления в Telegram')"
    :actions="actions"
    :busy="busy"
    :error="error"
    @error-close="error = null"
  >
    <template v-if="link">
      <div class="telegram-link__hint">
        {{ t('Отсканируйте код камерой телефона или откройте ссылку в Telegram на телефоне.') }}
      </div>
      <img v-if="qr" class="telegram-link__qr q-my-md" :src="qr" :alt="link.url" />
      <a class="telegram-link__url zs-mono" :href="link.url" target="_blank" rel="noopener">{{ link.url }}</a>
      <div class="telegram-link__hint q-mt-md">
        {{ t('Ссылка действует до {at}. Окно закроется само, когда подписка будет оформлена.', { at: expireText }) }}
      </div>
    </template>
  </DialogFrame>
</template>

<script setup lang="ts">
import QRCode from 'qrcode'
import { computed, onBeforeUnmount, ref } from 'vue'

import type { TelegramLink } from '@/api/telegram'
import { createTelegramLink, fetchTelegramState } from '@/api/telegram'
import { t } from '@/boot/i18n'
import DialogFrame from '@/shared/components/dialog/DialogFrame.vue'
import type { DialogAction } from '@/shared/components/dialog/types'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import { formatDateTime } from '@/shared/format'

/**
 * Подписка на уведомления в Telegram с десктопа: ссылка подписки (одноразовая, на 10 минут) QR-кодом и текстом —
 * сотрудник сканирует код телефоном или открывает ссылку в Telegram. Диалог раз в несколько секунд спрашивает сервер,
 * оформлена ли подписка, и закрывается сам с результатом true. «Новая ссылка» — взамен устаревшей. Открывается через
 * openDialog.
 */
const show = defineModel<boolean>('show', { default: false })
const emit = defineEmits<{ done: [subscribed: boolean] }>()

/** Как часто спрашивать сервер, оформлена ли подписка, мс. */
const POLL_MS = 3000

const link = ref<TelegramLink | null>(null)
const qr = ref('')
const busy = ref(false)
const error = ref<ShownError | null>(null)

const expireText = computed(() => formatDateTime(link.value?.expireDt))

const actions: DialogAction[] = [
  { title: 'Новая ссылка', icon: 'refresh', left: true, exec: () => void load() },
  { title: 'Закрыть', default: true },
]

async function load() {
  error.value = null
  busy.value = true
  try {
    link.value = await createTelegramLink()
    qr.value = await QRCode.toDataURL(link.value.url, { width: 512, margin: 2, errorCorrectionLevel: 'M' })
  } catch (e) {
    error.value = shownError(e)
  } finally {
    busy.value = false
  }
}

// подписка оформлена — диалог закрывается сам; ошибка опроса не показывается: опрос повторится
const timer = setInterval(() => {
  if (!link.value) return
  fetchTelegramState()
    .then((state) => {
      if (state.subscribed) emit('done', true)
    })
    .catch(() => undefined)
}, POLL_MS)
onBeforeUnmount(() => clearInterval(timer))

void load()
</script>

<style scoped lang="scss">
.telegram-link__hint {
  color: $zs-text-muted;
}

.telegram-link__qr {
  align-self: center;
  width: 16rem;
  height: 16rem;
}

.telegram-link__url {
  align-self: center;
  font-size: 0.8rem;
  word-break: break-all;
}
</style>
