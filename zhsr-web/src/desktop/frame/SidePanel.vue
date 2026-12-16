<template>
  <div class="side-panel">
    <div v-if="empty" class="side-panel__empty q-pa-lg">{{ t(empty) }}</div>

    <template v-else>
      <!-- нечего показывать в шапке — шапки нет -->
      <div v-if="title || subtitle || closable || editReason !== null" class="side-panel__header q-pt-lg q-px-lg q-pb-md">
        <div class="side-panel__titles">
          <div class="side-panel__title row no-wrap items-start q-gutter-x-md">
            <span>{{ title }}</span>
            <!-- кнопка с карандашом — сразу после надписи, у многострочной — вровень с первой строкой; без права неактивна,
                 причина в подсказке -->
            <q-btn
              v-if="editReason !== null"
              outline
              padding="none"
              color="primary"
              icon="edit"
              size="sm"
              class="side-panel__edit"
              :disable="!!editReason"
              :title="editReason || t('Редактировать')"
              :aria-label="t('Редактировать')"
              @click="emit('edit')"
            />
          </div>
          <div v-if="subtitle" class="side-panel__subtitle">{{ subtitle }}</div>
        </div>
        <button v-if="closable" type="button" class="side-panel__close" :title="t('Закрыть')" @click="emit('close')">
          ✕
        </button>
      </div>

      <div class="side-panel__body q-py-md q-px-lg" :class="{ 'side-panel__body--fixed': !scroll }">
        <slot />
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { t } from '@/boot/i18n'

/**
 * Оформление правой панели фрейма по макету: заголовок, подзаголовок, крестик закрытия (closable) и тело (слот
 * default).
 * editReason задан — сразу после заголовка кнопка с карандашом «Редактировать» (событие edit).
 * Пока в списке ничего не выбрано, панель показывает подсказку empty («Выберите вагон в списке») — текст на русском,
 * переводится при показе.
 *
 * Тело прокручивается целиком (scroll); scroll = false — тело не прокручивается, прокрутку внутри себя делает
 * содержимое: например, только список остановок, а атрибуты над ним стоят на месте.
 */
withDefaults(
  defineProps<{
    title?: string
    subtitle?: string
    empty?: string
    scroll?: boolean
    closable?: boolean
    /** null — карандаша нет; пусто — править можно; иначе — почему нельзя */
    editReason?: string | null
  }>(),
  {
    editReason: null,
    title: '',
    subtitle: '',
    empty: '',
    scroll: true,
    closable: true,
  },
)

const emit = defineEmits<{ close: []; edit: [] }>()
</script>

<style scoped lang="scss">
.side-panel {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
}

.side-panel__empty {
  color: $zs-text-muted;
  font-size: 0.9rem;
}

// шапка — своим цветом из палитры таблицы (quasar.variables.scss): в варианте А — цветом выбранной строки
.side-panel__header {
  display: flex;
  align-items: flex-start;
  gap: 0.8rem;
  background: $zs-panel-head-bg;
}

.side-panel__titles {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 0.4rem;
  min-width: 0;
}

.side-panel__title {
  font-size: 1.3rem;
  font-weight: 700;
}

// квадратная; скругление и рамка — стандартные квазаровские
.side-panel__edit {
  flex: none;
  width: 2rem;
  height: 2rem;
  min-height: 2rem;
}

.side-panel__subtitle {
  font-size: 0.9rem;
  line-height: 1.35;
}

.side-panel__close {
  flex: none;
  width: 2rem;
  height: 2rem;
  border: 0;
  border-radius: 0.3rem;
  background: $zs-panel-close-bg;
  font-size: 0.9rem;
  cursor: pointer;
}

.side-panel__body {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 1.4rem;
  min-height: 0;
  overflow-y: auto;

  &--fixed {
    overflow-y: hidden;
  }
}
</style>
