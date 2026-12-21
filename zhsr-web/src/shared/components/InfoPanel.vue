<template>
  <div class="info-panel" :class="`info-panel--${kind}`" :role="kind === 'error' ? 'alert' : 'note'">
    <!-- с заголовком: лампочка и название; справа шеврон сворачивания, нажатие на заголовок — тоже свернуть/развернуть -->
    <template v-if="title">
      <div class="info-panel__head q-px-md q-py-sm" @click="collapsed = !collapsed">
        <SvgIcon name="lightbulb" size="1.1rem" class="q-mr-sm" />
        <span class="info-panel__title col">{{ title }}</span>
        <button
          type="button"
          tabindex="-1"
          class="info-panel__toggle q-pa-xs"
          :title="collapsed ? t('Развернуть') : t('Свернуть')"
          :aria-expanded="!collapsed"
          @mousedown.prevent
          @click.stop="collapsed = !collapsed"
        >
          <SvgIcon
            name="chevron-down"
            size="0.8rem"
            class="info-panel__chevron"
            :class="{ 'info-panel__chevron--open': !collapsed }"
          />
        </button>
      </div>

      <div v-if="!collapsed" class="info-panel__body q-px-md q-pb-md">
        <div v-if="subtitle" class="info-panel__subtitle q-mb-sm">{{ subtitle }}</div>
        <div class="info-panel__text"><slot /></div>
      </div>
    </template>

    <!-- без заголовка: лампочка и сразу текст, сворачивания нет -->
    <div v-else class="info-panel__plain" :class="corner ? 'info-panel__plain--corner' : 'q-px-md q-py-sm'">
      <SvgIcon name="lightbulb" size="1.1rem" class="info-panel__icon q-mr-sm" />
      <div class="col">
        <div v-if="subtitle" class="info-panel__subtitle q-mb-sm">{{ subtitle }}</div>
        <div class="info-panel__text"><slot /></div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { t } from '@/boot/i18n'
import SvgIcon from '@/shared/icons/SvgIcon.vue'

/**
 * Инфо-панель для сообщений о проблемах и предупреждений (в диалогах и на страницах): рамка со скруглением, лампочка,
 * подзаголовок жирным (subtitle), затем текст слотом.
 * С названием (title) — лампочка и название в заголовке, справа шеврон: сворачивает панель до заголовка и разворачивает обратно;
 * свёрнутость — v-model:collapsed (по умолчанию развёрнута). Без названия заголовка и сворачивания нет: лампочка слева, сразу текст.
 * Внешние отступы — классами вызывающего (q-mt-sm).
 *
 * kind — вид: info (по умолчанию) — пояснение, зелёная; warning — предупреждение; error — ошибка.
 * corner — без названия: лампочка в левом верхнем углу, на равном отступе от верхнего и левого края.
 * Ошибку загрузки с повтором и крестиком показывает ErrorBox, а не эта панель.
 */
withDefaults(
  defineProps<{
    kind?: 'info' | 'warning' | 'error'
    title?: string | null
    subtitle?: string | null
    corner?: boolean
  }>(),
  {
    kind: 'info',
    title: null,
    subtitle: null,
    corner: false,
  },
)

const collapsed = defineModel<boolean>('collapsed', { default: false })
</script>

<style scoped lang="scss">
.info-panel {
  border: 0.1rem solid var(--info-panel-border);
  border-radius: 0.6rem;
  background: var(--info-panel-bg);
  color: $zs-text;
  font-size: 0.9rem;
  // подпись поля (FormField) задаёт среднюю насыщенность: в панели шрифт обычный
  font-weight: 400;
  line-height: 1.6;
}

.info-panel--info {
  --info-panel-bg: #{$zs-ok-bg};
  --info-panel-border: color-mix(in srgb, #{$zs-ok-fg} 22%, #{$zs-ok-bg});
  --info-panel-accent: color-mix(in srgb, #{$zs-ok-fg} 70%, black);
}

.info-panel--warning {
  --info-panel-bg: #{$zs-warning-bg};
  --info-panel-border: color-mix(in srgb, #b45309 25%, #{$zs-warning-bg});
  --info-panel-accent: color-mix(in srgb, #b45309 75%, black);
}

.info-panel--error {
  --info-panel-bg: #{$zs-error-bg};
  --info-panel-border: color-mix(in srgb, #{$zs-error-fg} 22%, #{$zs-error-bg});
  --info-panel-accent: #{$zs-error-fg};
}

.info-panel__head {
  display: flex;
  align-items: center;
  color: var(--info-panel-accent);
  cursor: pointer;
  user-select: none;
}

.info-panel__plain {
  display: flex;
  align-items: flex-start;
}

// лампочка по первой строке текста
.info-panel__icon {
  flex: none;
  margin-top: 0.2rem;
  color: var(--info-panel-accent);
}

// лампочка в углу: отступы сверху и слева равны
.info-panel__plain--corner {
  padding: 0.6rem 1rem 0.6rem 0.6rem;

  .info-panel__icon {
    margin-top: 0;
  }

  // подзаголовок по вертикали — по центру лампочки: строка высотой с лампочку
  .info-panel__subtitle {
    line-height: 1.1rem;
  }
}

.info-panel__title,
.info-panel__subtitle {
  color: var(--info-panel-accent);
  font-weight: 600;
}

.info-panel__text {
  // перевод строки в тексте сообщения
  white-space: pre-line;

  :deep(a) {
    color: inherit;
    text-decoration: underline;
  }
}

.info-panel__toggle {
  display: inline-flex;
  border: none;
  border-radius: 0.3rem;
  background: transparent;
  color: inherit;
  cursor: pointer;

  &:hover {
    background: color-mix(in srgb, currentColor 10%, transparent);
  }
}

.info-panel__chevron {
  transition: transform 0.15s;

  &--open {
    transform: rotate(180deg);
  }
}
</style>
