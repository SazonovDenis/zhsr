<template>
  <div class="transfer-person column no-wrap q-gutter-y-xs">
    <!-- сотрудники по расположениям: первая группа — расположение акта; без набранного текста — сотрудники узла с
         нужной ролью, при поиске — все; не администратору — он сам -->
    <CbUser
      v-model="model"
      :users="rows"
      :shortlist="shortlist"
      empty-text="Нет подходящих по роли в расположении, ищите по ФИО"
      :source="usersLoad"
      :disabled="disabled || locked || !!name.trim()"
    />
    <div v-if="warning.length" class="transfer-person__warn q-py-xs q-px-sm">
      <span v-for="(part, i) in warning" :key="i" :class="part.bold ? 'text-weight-bold' : 'text-weight-regular'">{{
        part.text
      }}</span>
    </div>
    <div v-if="roleWarning.length" class="transfer-person__warn q-py-xs q-px-sm">
      <span v-for="(part, i) in roleWarning" :key="i" :class="part.bold ? 'text-weight-bold' : 'text-weight-regular'">{{
        part.text
      }}</span>
    </div>
    <!-- другого сотрудника — окном выбора или ФИО строкой; указывает только администратор; выбор и строка взаимно
         блокируются -->
    <TextInput
      v-model="name"
      placeholder="Или введите ФИО"
      :disabled="disabled || locked || otherPicked"
      @update:model-value="onName"
    />
  </div>
</template>

<script setup lang="ts">
import { computed, shallowRef, watch } from 'vue'

import type { TransferUser } from '@/api/transfers'
import { t } from '@/boot/i18n'
import type { CbUserItem } from '@/shared/components/choice/CbUser.vue'
import CbUser from '@/shared/components/choice/CbUser.vue'
import TextInput from '@/shared/components/form/TextInput.vue'
import { RoleType } from '@/shared/constants/systemDicts'
import { compareText } from '@/shared/format'
import { useLoad } from '@/shared/loadable'
import type { ActNode } from '@/shared/transferUser'
import { userEffectiveStation, userLocationLabel, userPlace, userRoleWarning, userRoles, userWarning } from '@/shared/transferUser'
import { currentUser, isMe } from '@/shared/user'

/**
 * Сдающий или принявший вагоны в акте (v-model — id сотрудника): выбором в CbUser из сотрудников (load) или ФИО строкой
 * (v-model:name); выбор и строка взаимно блокируются. В списке сотрудники по расположениям: первая группа — расположение акта (place), затем остальные по
 * названию. Без набранного текста — сотрудники узла с нужной ролью; при поиске — все. Выбранный сотрудник не из участка акта — предупреждение под полем.
 * disabled — не хватает параметров акта (расположение).
 */
const props = defineProps<{
  load: () => Promise<TransferUser[]>
  /** от чего зависит список — одной строкой: меняется — список грузится заново */
  loadKey: string
  disabled: boolean
  /** только просмотр: список грузится, чтобы показать сотрудника, но менять его нельзя */
  locked?: boolean
  /** кого выбирать, когда ФИО строкой стёрто: id сотрудника или null — никого */
  fallback: number | null
  /** участок акта: где сотрудник должен находиться; null — не выбран */
  node: ActNode | null
  /** расположение акта, где сотрудник должен находиться: название («депо Астана») и станция; null — не выбрано */
  place: { label: string; station: number | null } | null
  /** роль, нужная стороне акта (RoleType); у сотрудника без неё — предупреждение; администратор подходит всегда */
  role: number
}>()

const model = defineModel<number | null>({ default: null })
const name = defineModel<string>('name', { default: '' })

const users = shallowRef<TransferUser[]>([])

/** От чего зависит список — одной строкой. */
const paramsKey = () => `${props.disabled}|${props.loadKey}`
let requested = ''
const usersLoad = useLoad(async () => {
  const key = (requested = paramsKey())
  const res = props.disabled ? [] : await props.load()
  // пока шла загрузка, параметры изменились: ответ устарел
  if (key === paramsKey()) users.value = res
})
/** Загрузить сотрудников; изменившееся за время загрузки грузится после неё. */
async function reload() {
  await usersLoad.run()
  if (requested !== paramsKey()) await reload()
}
watch(paramsKey, () => void reload(), { immediate: true })

/**
 * Строки списка по группам: расположение акта, кто в рейсе, другие расположения (внутри — по названию), расположение
 * не известно; в группе — по порядку ФИО.
 */
const rows = computed<CbUserItem[]>(() => {
  const items = users.value.map((u) => {
    const station = userEffectiveStation(u)
    const here = props.place !== null && station !== null && station === props.place.station
    const label = userLocationLabel(u)
    // порядок групп: расположение акта, кто в рейсе, другие расположения, расположение не известно
    const rank = here ? 0 : u.trip ? 1 : station !== null ? 2 : 3
    return {
      rank,
      label,
      item: {
        id: u.id,
        name: u.name,
        fullName: u.fullName,
        me: isMe(u),
        duty: userRoles(u),
        place: userPlace(u),
        group: rank === 0 ? t('Текущее расположение: {where}', { where: props.place!.label }) : label,
      } satisfies CbUserItem,
    }
  })
  items.sort((a, b) => a.rank - b.rank || (a.rank === 0 ? 0 : compareText(a.label, b.label)))
  const res: CbUserItem[] = items.map((x) => x.item)
  // текущий пользователь есть в списке всегда: он значение по умолчанию, хотя бы и без данных списка
  const me = currentUser.value
  if (me && !res.some((r) => r.id === me.id)) res.unshift({ id: me.id, name: me.name, me: true })
  return res
})

// рекомендованные: сотрудники узла акта с нужной ролью; пока ничего не набрано, список показывает их
const shortlist = computed(() => users.value.filter((u) => u.recommended).map((u) => u.id))

// выбран сотрудник, не выбираемый по умолчанию: строка ФИО заблокирована
const otherPicked = computed(() => model.value !== null && model.value !== props.fallback)

const warning = computed(() =>
  userWarning(
    users.value.find((u) => u.id === model.value),
    props.node,
  ),
)

// выбранный сотрудник без нужной роли
const roleWarning = computed(() => {
  const u = users.value.find((x) => x.id === model.value)
  if (!u || u.roles.includes(RoleType.ADMIN) || u.roles.includes(props.role)) return []
  return userRoleWarning(props.role)
})

/** Ввод ФИО строкой снимает выбор сотрудника, а при пустой строке выбран снова текущий пользователь. */
function onName(value: string) {
  model.value = value.trim() ? null : props.fallback
}
</script>

<style scoped lang="scss">
// предупреждение под полем выбора сотрудника: на жёлтой плашке, обычным шрифтом
.transfer-person__warn {
  border-radius: 0.3rem;
  background: $zs-warning-bg;
  color: $zs-text;
  font-size: 0.8rem;
  // подпись поля (FormField) задаёт среднюю насыщенность: в плашке шрифт обычный, жирные — только названия
  font-weight: 400;
  line-height: 1.45;
}
</style>
