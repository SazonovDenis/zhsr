<template>
  <FormDialog
    v-model:show="show"
    min-height="min(clamp(18rem, 40vh, 26rem), calc(100vh - 3rem))"
    title="Добавить сотрудника"
    ok-text="Добавить"
    width="35rem"
    hint="Добавленный пользователь не входит в Систему: логина и пароля у него нет."
    :running="running"
    :error="error"
    @ok="save"
  >
    <FormSection columns="minmax(0, 1fr)">
      <FormField label="Организация *">
        <CbList
          v-model="organization"
          single
          placeholder="Выберите организацию"
          :values="dictChoices('Organization')"
          :source="dictSource('Organization')"
        />
      </FormField>
      <FormField label="ФИО *">
        <TextInput v-model="fullName" placeholder="Фамилия Имя Отчество" />
      </FormField>
      <FormField label="Роли">
        <CbList v-model="roles" placeholder="Выберите…" :values="roleChoices" style="--cb-chip-text-max: none" />
      </FormField>
      <!-- принадлежность: филиал, участок, станция, парк отстоя или депо - ровно одно -->
      <FormField label="Принадлежность">
        <CbOrgPlace v-model="relation" placeholder="Нет" />
      </FormField>
    </FormSection>
  </FormDialog>
</template>

<script setup lang="ts">
import { ref } from 'vue'

import type { StaffRow } from '@/api/staff'
import { addUser } from '@/api/staff'
import { t } from '@/boot/i18n'
import type { ChoiceId } from '@/shared/components/choice/choice'
import CbList from '@/shared/components/choice/CbList.vue'
import CbOrgPlace from '@/shared/components/choice/CbOrgPlace.vue'
import type { OrgPlaceKind } from '@/shared/components/choice/orgPlace'
import { parseOrgPlace } from '@/shared/components/choice/orgPlace'
import FormDialog from '@/shared/components/dialog/FormDialog.vue'
import FormField from '@/shared/components/form/FormField.vue'
import FormSection from '@/shared/components/form/FormSection.vue'
import TextInput from '@/shared/components/form/TextInput.vue'
import { RoleType } from '@/shared/constants/systemDicts'
import { dictChoices, dictSource } from '@/shared/dict/dictChoices'
import type { ShownError } from '@/shared/errors'
import { formError, shownError } from '@/shared/errors'

/**
 * Добавить сотрудника по месту, где ФИО вводят строкой: пользователя, у которого нет логина. ФИО подставляется
 * из набранного в поле текста; организация обязательна; роли и принадлежность необязательны, как в карточке администрирования. Добавленный пользователь войти в Систему не может. Открывается
 * через openDialog, результат — созданный сотрудник.
 */
const props = defineProps<{ fullName: string }>()

const show = defineModel<boolean>('show', { default: false })
const emit = defineEmits<{ done: [row: StaffRow] }>()

const fullName = ref(props.fullName)
const organization = ref<ChoiceId | null>(null)
const roles = ref<ChoiceId[]>([])
// роль «Администратор компании» здесь не назначается
const roleChoices = dictChoices('Role').filter((r) => r.id !== RoleType.ADMIN)
const relation = ref<ChoiceId | null>(null)
const running = ref(false)
const error = ref<ShownError | null>(null)

async function save() {
  if (!fullName.value.trim() || organization.value === null) {
    error.value = formError(t('Заполните обязательные поля'))
    return
  }
  error.value = null
  running.value = true
  try {
    const place = parseOrgPlace(relation.value)
    const placeOf = (kind: OrgPlaceKind) => (place?.kind === kind ? place.id : null)
    emit(
      'done',
      await addUser({
        fullName: fullName.value.trim(),
        organization: Number(organization.value),
        roles: roles.value.map(Number),
        depot: placeOf('depot'),
        branch: placeOf('branch'),
        section: placeOf('section'),
        station: placeOf('station'),
        yard: placeOf('yard'),
      }),
    )
  } catch (e) {
    error.value = shownError(e)
  } finally {
    running.value = false
  }
}
</script>
