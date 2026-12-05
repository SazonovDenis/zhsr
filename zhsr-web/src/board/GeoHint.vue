<template>
  <div class="geo-hint">
    <div>{{ t('Разрешите определение геолокации на телефоне или выберите свою станцию.') }}</div>
    <!-- причина, по которой место не определилось -->
    <div v-if="reason" class="geo-hint__reason q-mt-sm">{{ reason }}</div>
    <!-- нажатие поможет, если определение не вышло случайно или разрешение только что включили; на небезопасном адресе
         и в браузере без геолокации браузер не ответит ни на какое нажатие -->
    <q-btn
      v-if="kind !== GeoKind.INSECURE && kind !== GeoKind.UNSUPPORTED"
      unelevated
      no-caps
      color="primary"
      class="q-mt-md"
      icon="my_location"
      :label="kind === GeoKind.DENIED ? t('Проверить снова') : t('Определить место')"
      :loading="locating"
      @click="emit('locate')"
    />
    <GeoHelp v-if="kind === GeoKind.DENIED" />
  </div>
</template>

<script setup lang="ts">
import { t } from '@/boot/i18n'
import { GeoKind } from './geo'
import GeoHelp from './GeoHelp.vue'

/**
 * Станция не определена: что делать, причина отказа геолокации (reason, уже переведена) и кнопка. Запрос места идёт по
 * нажатию — браузер не может его проигнорировать, как запрос без действия пользователя. Запрещено в браузере — ещё и
 * как это включить (GeoHelp).
 */
defineProps<{
  /** причина, по которой место не определилось; null — места ещё не просили */
  reason: string | null
  /** вид причины: GeoKind; null — места ещё не просили */
  kind: number | null
  /** место определяется */
  locating: boolean
}>()

const emit = defineEmits<{ locate: [] }>()
</script>

<style scoped lang="scss">
.geo-hint {
  color: var(--board-muted, $zs-text-muted);
}

.geo-hint__reason {
  color: $zs-error-fg;
}
</style>
