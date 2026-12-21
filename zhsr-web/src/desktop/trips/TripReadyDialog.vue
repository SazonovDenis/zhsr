<template>
  <FormDialog
    v-model:show="show"
    min-height="sm"
    :title="ready ? 'Готовность маршрута рейса' : 'Отмена готовности маршрута рейса'"
    :ok-text="ready ? 'Отметить готовность' : 'Отменить готовность'"
    :running="running"
    :error="error"
    @ok="save"
  >
    <div class="column q-gutter-y-md">
      <div>
        {{
          ready
            ? t('Отметить маршрут {trip} готовым?', { trip: tripName })
            : t('Отменить отметку готовности маршрута {trip}?', { trip: tripName })
        }}
      </div>
      <!-- ролей несколько (администратор, сотрудник с несколькими ролями) — выбор роли -->
      <div v-if="roles.length > 1" class="column q-gutter-y-sm">
        <FieldLabel>{{ t('За роль') }}</FieldLabel>
        <CbSegment v-model="role" single required :values="roleItems" />
      </div>
      <div v-else-if="roles.length === 1">
        {{ t('Роль: {role}', { role: roleName(roles[0]!) }) }}
      </div>
    </div>
  </FormDialog>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'

import type { TripCrew } from '@/api/trips'
import { markTripReady } from '@/api/trips'
import { t } from '@/boot/i18n'
import { bus } from '@/shared/bus'
import type { ChoiceItem } from '@/shared/components/choice/choice'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import FormDialog from '@/shared/components/dialog/FormDialog.vue'
import FieldLabel from '@/shared/components/form/FieldLabel.vue'
import { dictManager } from '@/shared/dict/DictManager'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'

/**
 * Подтверждение отметки готовности рейса ролью или отмены отметки. Ролей несколько — выбор роли (первая по порядку
 * отметок выбрана сразу). Открывается через openDialog, результат — формирование рейса (TripCrew).
 *
 * @prop roles роли, за которые отмечается или отменяется готовность, в порядке отметок; не пусто
 * @prop ready true — отметить готовность, false — отменить отметку
 */
const props = defineProps<{ tripRoute: number; tripName: string; roles: number[]; ready: boolean }>()

const show = defineModel<boolean>('show', { default: false })
const emit = defineEmits<{ done: [crew: TripCrew] }>()

const role = ref<number | null>(props.roles[0] ?? null)
const roleName = (r: number) => dictManager.getValue('Role', r)
const roleItems = computed<ChoiceItem[]>(() => props.roles.map((r) => ({ id: r, text: roleName(r) })))

const running = ref(false)
const error = ref<ShownError | null>(null)

async function save() {
  if (role.value === null) return
  error.value = null
  running.value = true
  try {
    const crew = await markTripReady(props.tripRoute, role.value, props.ready)
    // готовность меняет счётчик пункта меню «Рейсы»
    bus.emit('state-refresh')
    emit('done', crew)
  } catch (e) {
    error.value = shownError(e)
  } finally {
    running.value = false
  }
}
</script>
