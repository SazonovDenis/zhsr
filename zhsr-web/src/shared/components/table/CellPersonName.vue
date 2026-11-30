<template>
  <span
    >{{ row.name
    }}<template v-if="row.me"
      >&nbsp;<InlineBadge>{{ t('вы') }}</InlineBadge></template
    ></span
  >
  <div v-if="row.warning" :class="row.warningFuture ? 'cell-person-name__future' : 'cell-person-name__warn'">
    {{ row.warning }}
  </div>
</template>

<script lang="ts">
/** Строка таблицы с ФИО сотрудника. */
export interface PersonItem {
  id: number
  /** ФИО без пометки «(вы)»: текущего пользователя отмечает me */
  name: string
  me: boolean
  /** должность в бригаде; не в бригаде — служба («депо станции») */
  duty: string
  /** предупреждение под ФИО; пусто — нет */
  warning?: string
  /** предупреждение о том, что только будет нарушено, — серым */
  warningFuture?: boolean
}
</script>

<script setup lang="ts">
import { t } from '@/boot/i18n'
import InlineBadge from '../InlineBadge.vue'
import type { CellProps } from './types'

/** ФИО обычным текстом таблицы: себя — с плашкой «вы»; под ним — предупреждение, если есть. */
defineProps<CellProps<PersonItem>>()
</script>

<style scoped lang="scss">
.cell-person-name__warn {
  color: $zs-error-fg;
}

.cell-person-name__future {
  color: $zs-text-muted;
}
</style>
