<template>
  <!-- плашки ролей по порядку отметок, прижаты вправо: зелёная — роль отметила готовность, без фона — нет -->
  <div class="ready-marks row justify-end q-gutter-x-sm">
    <button
      v-for="m in marks"
      :key="m.role"
      type="button"
      class="ready-marks__mark q-py-none q-px-sm"
      :class="{ 'ready-marks__mark--ready': m.ready }"
      :disabled="!!m.reason"
      :title="m.title"
      @click="emit('pick', m.role, !m.ready)"
    >
      {{ t(m.short) }}
    </button>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'

import type { TripReady } from '@/api/trips'
import { t } from '@/boot/i18n'
import { dictManager } from '@/shared/dict/DictManager'
import { formatDateTime } from '@/shared/format'
import { TRIP_READY_ROLES } from '@/shared/trips/tripReady'

/**
 * Отметки готовности рейса ролями — скруглённые плашки с сокращением роли («План», «Экип», «Приём», «Инстр», «Мед»,
 * «ЛНП») в порядке отметок, блок прижат вправо: зелёная, как плашка готовности (ReadinessChip), — роль отметила
 * готовность, без фона — нет; контур у доступной для отметки — цветом шрифта, у недоступной — цветом фона. В
 * подсказке — роль, кто и когда отметил, а у недоступной плашки — причина. Клик — событие pick: роль и что сделать
 * (true — отметить, false — отменить).
 *
 * @prop ready текущие отметки рейса
 * @prop reasonOf почему пользователь не отмечает готовность за роль; пусто — отмечает
 */
const props = defineProps<{ ready: TripReady[]; reasonOf: (role: number) => string }>()
const emit = defineEmits<{ pick: [role: number, ready: boolean] }>()

const marks = computed(() =>
  TRIP_READY_ROLES.map(({ role, short }) => {
    const rec = props.ready.find((r) => r.roleType === role)
    const ready = !!rec?.ready
    const reason = props.reasonOf(role)
    const state = rec
      ? t(ready ? 'готов: {usr}, {at}' : 'готовность отменена: {usr}, {at}', {
          usr: rec.usr.name,
          at: formatDateTime(rec.dbeg),
        })
      : t('готовность не отмечена')
    const title = `${dictManager.getValue('Role', role)} — ${state}${reason ? `\n${reason}` : ''}`
    return { role, short, ready, reason, title }
  }),
)
</script>

<style scoped lang="scss">
// цвета и размеры — как у зелёной плашки готовности (ReadinessChip, уровень OK): текст цветом её шрифта, отмечено — её
// фон, не отмечено — без фона. Контур у всех: доступная для отметки — цветом шрифта, недоступная — цветом фона
.ready-marks__mark {
  border: 0.0625rem solid #1d5e2c;
  border-radius: 62.5rem;
  background: transparent;
  color: #1d5e2c;
  font-size: 0.8rem;
  line-height: 1.35;
  cursor: pointer;

  &--ready {
    background: #dff0e2;
  }

  // недоступная — не бледная (Quasar глушит [disabled] прозрачностью), контур цветом фона
  &:disabled {
    border-color: #dff0e2;
    opacity: 1 !important;
  }
}
</style>
