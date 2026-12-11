<template>
  <FormDialog
    v-model:show="show"
    min-height="lg"
    :title="user ? 'Пользователь' : 'Новый пользователь'"
    :ok-text="user ? 'Сохранить' : 'Создать пользователя'"
    width="40rem"
    :hint="'Логин и пароль задаются вместе: без логина пользователь не входит в Систему. Заданный здесь пароль пользователь сменит при первом входе.'"
    :running="running"
    :error="error"
    @ok="save"
  >
    <FormSection title="Учётная запись" columns="repeat(2, minmax(0, 1fr))">
      <FormField label="Логин" :style="place('login')">
        <TextInput v-model="draft.login" mono placeholder="Как правило, ИИН" />
      </FormField>
      <FormField :label="user ? 'Новый пароль' : 'Пароль'" :style="place('password')">
        <TextInput v-model="draft.password" password :placeholder="user ? 'Пусто — не менять' : ''" />
      </FormField>
      <!-- подпись и «Да / Нет» - в одну строку, подпись вне контрола -->
      <div class="row items-center no-wrap q-gutter-x-sm" :style="place('disabled')">
        <FieldLabel>{{ t('Отключена') }}</FieldLabel>
        <CbSegment v-model="disabled" single required :values="yesNo" />
      </div>
    </FormSection>

    <FormSection title="Сотрудник" divided columns="repeat(2, minmax(0, 1fr))">
      <!-- организация - над всеми, ширина колонки, как у соседей -->
      <FormField label="Организация *" :style="place('organization')">
        <CbList
          v-model="organization"
          single
          placeholder="Выберите…"
          :values="organizationChoices"
          :source="organizationLoad"
        />
      </FormField>
      <!-- вторая ячейка строки организации пуста -->
      <div :style="place('gap')" />
      <FormField label="ФИО *" :style="place('fullName')">
        <TextInput v-model="draft.fullName" placeholder="Фамилия Имя Отчество" />
      </FormField>
      <FormField label="Телефон" :style="place('phone')">
        <TextInput v-model="draft.phone" mono placeholder="+7XXXXXXXXXX" />
      </FormField>
    </FormSection>

    <FormSection title="Роли и принадлежность" divided columns="repeat(2, minmax(0, 1fr))">
      <FormField label="Роли" class="admin-user__wide" :style="place('roles')">
        <CbList
          v-model="roles"
          placeholder="Выберите…"
          :values="roleChoices"
          :source="roleLoad"
          style="--cb-chip-text-max: none"
        />
      </FormField>
      <!-- принадлежность: филиал, участок, станция, парк отстоя или депо - ровно одно, деревом -->
      <FormField label="Принадлежность" class="admin-user__wide" :style="place('relation')">
        <CbOrgPlace v-model="relation" placeholder="Нет" />
      </FormField>
      <FormField label="Категория проводника" :style="place('conductorCategory')">
        <CbList v-model="conductorCategory" single placeholder="Нет" :values="conductorChoices" :source="categoryLoad" />
      </FormField>
      <FormField label="Категория ЛНП" :style="place('lnpCategory')">
        <CbList v-model="lnpCategory" single placeholder="Нет" :values="lnpChoices" :source="categoryLoad" />
      </FormField>
    </FormSection>
  </FormDialog>
</template>

<script setup lang="ts">
import { reactive, ref, shallowRef } from 'vue'

import type { AdminUser, AdminUserDraft } from '@/api/admin'
import { createAdminUser, updateAdminUser } from '@/api/admin'
import { t } from '@/boot/i18n'
import type { ShownError } from '@/shared/errors'
import { formError, shownError } from '@/shared/errors'
import type { ChoiceId, ChoiceItem } from '@/shared/components/choice/choice'
import CbList from '@/shared/components/choice/CbList.vue'
import CbOrgPlace from '@/shared/components/choice/CbOrgPlace.vue'
import type { OrgPlaceKind } from '@/shared/components/choice/orgPlace'
import { orgPlaceId, parseOrgPlace } from '@/shared/components/choice/orgPlace'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import { provideBusy } from '@/shared/busy'
import { CategoryKind } from '@/shared/constants/CategoryKind'
import { categoryChoices } from '@/shared/dict/categories'
import { dictManager } from '@/shared/dict/DictManager'
import { useLoad } from '@/shared/loadable'
import FormDialog from '@/shared/components/dialog/FormDialog.vue'
import FieldLabel from '@/shared/components/form/FieldLabel.vue'
import FormField from '@/shared/components/form/FormField.vue'
import FormSection from '@/shared/components/form/FormSection.vue'
import TextInput from '@/shared/components/form/TextInput.vue'
import { fieldRank } from '../shared/adminFieldOrder'
import { adminOptions } from '../table/adminTables'

/**
 * Карточка сотрудника: ФИО, организация, логин (без него пользователь не входит в Систему), телефон, роли, принадлежность, категория проводника, отключение и пароль. user = null — новый
 * сотрудник, пароль обязателен. Сотрудник не удаляется, а отключается. Результат (событие done) — сохранённый
 * сотрудник.
 */

const props = defineProps<{ user: AdminUser | null }>()

const show = defineModel<boolean>('show', { default: false })
// ожидание диалога: спиннер в подвале (FormDialog) — на всю цепочку загрузок формы
provideBusy()
const emit = defineEmits<{ done: [user: AdminUser] }>()

// порядок полей внутри разделов — adminFieldOrder; разделы формы постоянные, поэтому место задаётся сеткой раздела
/** Принадлежность сотрудника в виде значения дерева: ровно одно из пяти полей. */
function initialRelation(user: AdminUser | null): string | null {
  if (!user) return null
  const kinds: [OrgPlaceKind, number | null][] = [
    ['depot', user.depot],
    ['branch', user.branch],
    ['section', user.section],
    ['station', user.station],
    ['yard', user.yard],
  ]
  const found = kinds.find(([, id]) => id !== null)
  return found ? orgPlaceId(found[0], found[1]!) : null
}

const place = (field: string) => ({ order: fieldRank('usr', field) })

const yesNo: ChoiceItem[] = [
  { id: 'yes', text: 'Да' },
  { id: 'no', text: 'Нет' },
]

const draft = reactive({
  login: props.user?.login ?? '',
  fullName: props.user?.fullName ?? '',
  phone: props.user?.phone ?? '',
  password: '',
})
const organization = ref<ChoiceId | null>(props.user?.organization ?? null)
const roles = ref<ChoiceId[]>([...(props.user?.roles ?? [])])
const relation = ref<ChoiceId | null>(initialRelation(props.user))
const conductorCategory = ref<ChoiceId | null>(props.user?.conductorCategory ?? null)
const lnpCategory = ref<ChoiceId | null>(props.user?.lnpCategory ?? null)
const disabled = ref<ChoiceId | null>(props.user?.disabled ? 'yes' : 'no')

const roleChoices = shallowRef<ChoiceItem[]>([])
const organizationChoices = shallowRef<ChoiceItem[]>([])
const conductorChoices = shallowRef<ChoiceItem[]>([])
const lnpChoices = shallowRef<ChoiceItem[]>([])

const running = ref(false)
// ошибка формы: проверки (formError) или запроса (shownError, запрос второй строкой); null — ошибки нет
const error = ref<ShownError | null>(null)

// загрузка формы — сразу в setup и в счёт ожидания диалога: спиннер в подвале с первой отрисовки
// варианты выпадающих списков — свои загрузки: форма их не ждёт, ошибка — в самом списке
const toChoices = (list: { id: number; text: string }[]) => list.map((o) => ({ id: o.id, text: o.text }))
const roleLoad = useLoad(async () => {
  roleChoices.value = toChoices(await adminOptions('role_type'))
})
const organizationLoad = useLoad(async () => {
  organizationChoices.value = toChoices(await adminOptions('organization'))
})
const categoryLoad = useLoad(async () => {
  await dictManager.prepareDict('Category')
  conductorChoices.value = categoryChoices(CategoryKind.CONDUCTOR)
  lnpChoices.value = categoryChoices(CategoryKind.LNP)
})
void roleLoad.run()
void organizationLoad.run()
void categoryLoad.run()

function toDraft(): AdminUserDraft {
  return {
    login: draft.login.trim(),
    fullName: draft.fullName.trim(),
    phone: draft.phone.trim(),
    organization: organization.value === null ? null : Number(organization.value),
    roles: roles.value.map(Number),
    depot: placeOf('depot'),
    branch: placeOf('branch'),
    section: placeOf('section'),
    station: placeOf('station'),
    yard: placeOf('yard'),
    conductorCategory: conductorCategory.value === null ? null : Number(conductorCategory.value),
    lnpCategory: lnpCategory.value === null ? null : Number(lnpCategory.value),
    disabled: disabled.value === 'yes',
    password: draft.password,
  }
}

/** Принадлежность из дерева: id, если выбран этот вид, иначе null. */
function placeOf(kind: OrgPlaceKind): number | null {
  const place = parseOrgPlace(relation.value)
  return place?.kind === kind ? place.id : null
}

async function save() {
  const incomplete =
    !draft.fullName.trim() || organization.value === null || (!props.user && !!draft.login.trim() && !draft.password)
  if (incomplete) {
    error.value = formError(t('Заполните обязательные поля'))
    return
  }
  error.value = null
  running.value = true
  try {
    const user = props.user ? await updateAdminUser(props.user.id, toDraft()) : await createAdminUser(toDraft())
    emit('done', user)
  } catch (e) {
    error.value = message(e)
  } finally {
    running.value = false
  }
}

function message(e: unknown): ShownError {
  return shownError(e)
}
</script>

<style scoped lang="scss">
.admin-user__wide {
  grid-column: 1 / -1;
}
</style>
