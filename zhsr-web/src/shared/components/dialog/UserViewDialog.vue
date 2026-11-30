<template>
  <DialogFrame v-model:show="show" width="35rem" min-height="sm" :title="title" :actions="actions">
    <UserOption
      v-for="u in users"
      :key="u.id"
      class="user-view__item q-py-xs q-px-sm"
      :name="u.name"
      :me="u.me ?? false"
      :duty="u.duty ?? ''"
      :place="u.place ?? ''"
    />
    <div v-if="users.length === 0" class="user-view__empty">{{ t('Не назначен') }}</div>
    <template v-if="others.length">
      <div class="user-view__empty q-mt-md">{{ t(othersTitle) }}</div>
      <UserOption
        v-for="u in others"
        :key="u.id"
        class="user-view__item q-py-xs q-px-sm"
        :name="u.name"
        :me="u.me ?? false"
        :duty="u.duty ?? ''"
        :place="u.place ?? ''"
      />
    </template>
  </DialogFrame>
</template>

<script setup lang="ts">
import { t } from '@/boot/i18n'
import DialogFrame from '@/shared/components/dialog/DialogFrame.vue'
import type { DialogAction } from '@/shared/components/dialog/types'
import type { UserPickRow } from '@/shared/components/dialog/UserPickDialog.vue'
import UserOption from '@/shared/components/UserOption.vue'

/**
 * Просмотр назначенных сотрудников, только для чтения: строки «Списка ФИО» (UserOption) и кнопка «Закрыть»; сотрудников
 * нет — «Не назначен». Открывается там, где назначить (UserPickDialog) нельзя. title — готовый (переведён). Открывается
 * через openDialog.
 * others — остальные сотрудники теми же строками под заголовком othersTitle (на русском).
 */
withDefaults(defineProps<{ title: string; users: UserPickRow[]; others?: UserPickRow[]; othersTitle?: string }>(), {
  others: () => [],
  othersTitle: '',
})

const show = defineModel<boolean>('show', { default: false })

const actions: DialogAction[] = [{ title: 'Закрыть', default: true }]
</script>

<style scoped lang="scss">
.user-view__item {
  flex: none;
  border: 0.1rem solid $zs-border;
  border-radius: 0.4rem;
}

.user-view__empty {
  color: $zs-text-muted;
}
</style>
