<template>
  <!-- вид как у LanguageSwitcher: иконка языка с кодом текущего языка, по нажатию — список языков; последним — «Войти» -->
  <button type="button" class="board-language q-py-xs q-px-sm" :title="t('Язык')" @click.stop>
    <q-icon name="language" size="1.3rem" />
    <span class="board-language__short">{{ current?.short }}</span>

    <q-menu anchor="bottom right" self="top right" :offset="[0, 4]">
      <q-list class="q-my-sm">
        <q-item
          v-for="option in LOCALES"
          :key="option.value"
          v-close-popup
          clickable
          :active="option.value === locale"
          active-class="board-language__active"
          @click="setLocale(option.value)"
        >
          <q-item-section side class="board-language__code">{{ option.short }}</q-item-section>
          <q-item-section class="q-mr-lg">{{ option.label }}</q-item-section>
        </q-item>
        <q-separator class="q-my-xs" />
        <q-item v-close-popup clickable @click="router.push({ name: 'login' })">
          <q-item-section side class="board-language__code"><q-icon name="login" size="1.1rem" /></q-item-section>
          <q-item-section class="q-mr-lg">{{ t('Войти') }}</q-item-section>
        </q-item>
      </q-list>
    </q-menu>
  </button>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useRouter } from 'vue-router'

import { i18n, t } from '@/boot/i18n'
import { LOCALES, setLocale } from '@/shared/locale'

/**
 * Переключатель языка электронного табло: как LanguageSwitcher, но последним пунктом списка стоит «Войти» — переход на
 * страницу входа. Цвет берётся от родителя.
 */
const router = useRouter()
const locale = computed(() => i18n.global.locale.value)
const current = computed(() => LOCALES.find((l) => l.value === locale.value))
</script>

<style scoped lang="scss">
.board-language {
  display: inline-flex;
  align-items: center;
  gap: 0.3rem;
  border: 0;
  border-radius: 0.3rem;
  background: transparent;
  color: inherit;
  height: 2rem;
  font: inherit;
  line-height: 1;
  cursor: pointer;
}

.board-language__short {
  // тем же шрифтом, что станция и время в тёмной шапке: надписи стоят на одной линии
  font-size: 1.2rem;
  font-weight: 700;
  line-height: 1;
  font-weight: 600;
}

.board-language__code {
  min-width: 2rem;
  color: $zs-text-muted;
  font-weight: 600;
}

.board-language__active {
  background: $zs-bg-hover;
  color: $primary;
}
</style>
