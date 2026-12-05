<template>
  <div class="geo-help">
    <div class="geo-help__title">{{ t('Как разрешить определение места') }}</div>
    <!-- схема, не снимок экрана: адресная строка с отмеченным значком и окно разрешений -->
    <svg
      class="geo-help__picture"
      viewBox="0 0 300 190"
      role="img"
      :aria-label="t('Схема: значок слева от адреса, Разрешения, Местоположение')"
    >
      <rect x="1" y="1" width="298" height="188" rx="14" fill="#f2f4f7" stroke="#d9dbdf" stroke-width="2" />
      <!-- адресная строка -->
      <rect x="14" y="14" width="272" height="34" rx="17" fill="#fff" stroke="#d9dbdf" stroke-width="2" />
      <circle cx="35" cy="31" r="14" fill="#e8eefc" stroke="#1f4fd1" stroke-width="3" />
      <path d="M28 27h14M28 35h14" stroke="#1f4fd1" stroke-width="3" stroke-linecap="round" />
      <circle cx="33" cy="27" r="3" fill="#1f4fd1" />
      <circle cx="38" cy="35" r="3" fill="#1f4fd1" />
      <rect x="62" y="25" width="140" height="12" rx="6" fill="#d9dbdf" />
      <text x="48" y="68" font-size="13" font-weight="700" fill="#1f4fd1">1</text>
      <!-- окно разрешений -->
      <rect x="14" y="76" width="272" height="100" rx="12" fill="#fff" stroke="#d9dbdf" stroke-width="2" />
      <text x="28" y="100" font-size="13" font-weight="600" fill="#101828">{{ t('Разрешения') }}</text>
      <text x="262" y="100" font-size="16" fill="#667085">›</text>
      <path d="M28 110h244" stroke="#e4e7ec" stroke-width="2" />
      <rect x="22" y="116" width="256" height="26" rx="8" fill="#e8eefc" stroke="#1f4fd1" stroke-width="2" />
      <text x="34" y="134" font-size="13" font-weight="600" fill="#101828">{{ t('Местоположение') }}</text>
      <text x="262" y="134" font-size="16" fill="#667085">›</text>
      <rect x="22" y="148" width="120" height="22" rx="11" fill="#1f4fd1" />
      <text x="82" y="163" font-size="12" font-weight="700" fill="#fff" text-anchor="middle">{{ t('Разрешить') }}</text>
    </svg>
    <ol class="geo-help__steps">
      <li>{{ t('Нажмите значок слева от адреса сайта.') }}</li>
      <li>{{ t('Откройте «Разрешения» и выберите «Местоположение».') }}</li>
      <li>{{ t('Выберите «Разрешить» и нажмите «Проверить снова».') }}</li>
    </ol>
    <div class="geo-help__safari">
      {{ t('В Safari: значок «аА» в адресной строке → «Настройки веб-сайта» → «Геопозиция» → «Разрешить».') }}
    </div>
  </div>
</template>

<script setup lang="ts">
import { t } from '@/boot/i18n'

/** Как включить определение места для сайта в мобильном браузере: схема и шаги. */
</script>

<style scoped lang="scss">
.geo-help {
  margin-top: 1rem;
}

.geo-help__title {
  margin-bottom: 0.5rem;
  color: var(--board-fg, $zs-text);
  font-weight: 700;
}

.geo-help__picture {
  display: block;
  width: 100%;
  max-width: 20rem;
}

.geo-help__steps {
  margin: 0.8rem 0 0;
  padding-left: 1.2rem;
}

.geo-help__safari {
  margin-top: 0.6rem;
  font-size: 0.85rem;
}
</style>
