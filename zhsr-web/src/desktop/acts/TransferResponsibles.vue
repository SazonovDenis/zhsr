<template>
  <!-- столбец целиком, как у прицепки и отцепки: ширину, черту слева и прокрутку задаёт он сам -->
  <div class="transfer-resp">
    <div class="transfer-resp__scroll q-pl-md">
      <div class="column no-wrap q-gutter-y-sm">
        <GroupTitle>{{ t('Ответственные за вагоны') }}</GroupTitle>
        <div v-if="!section" class="transfer-resp__muted">{{ t('Выберите участок') }}</div>
        <template v-else>
          <LoadSpinner v-if="load.loading && staff.length === 0" size="1.5rem" />
          <ErrorBox v-else-if="load.error" :error="load.error" :retry="load.run" />
          <CheckList
            v-else-if="items.length"
            :columns="columns"
            :items="items"
            :selected="model"
            :disabled="disabled"
            @toggle="toggle"
          />
          <div v-else-if="loaded" class="transfer-resp__muted">{{ t('Нет сотрудников участка') }}</div>
        </template>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'

import type { TransferUser } from '@/api/transfers'
import { fetchTransferStaff } from '@/api/transfers'
import { t } from '@/boot/i18n'
import CheckList from '@/shared/components/CheckList.vue'
import { useDialogEdit } from '@/shared/components/dialog/dialogEdit'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import LoadSpinner from '@/shared/components/LoadSpinner.vue'
import CellPersonName from '@/shared/components/table/CellPersonName.vue'
import type { PersonItem } from '@/shared/components/table/CellPersonName.vue'
import { defineColumns } from '@/shared/components/table/types'
import { useLoad } from '@/shared/loadable'
import { userBelonging, userNow } from '@/shared/transferUser'
import { isMe } from '@/shared/user'

/**
 * Ответственные за вагоны акта таблицей с галочками — правым столбцом страницы акта. Кандидаты — сотрудники узла
 * участка section по принадлежности и расположению, как и у «кто сдал»; справа от ФИО — принадлежность и, если
 * сотрудник сейчас в другом месте, оно же. v-model — id отмеченных; никого — ответственных нет. disabled — только
 * просмотр.
 */
const props = defineProps<{ section: number | null; disabled?: boolean }>()
const model = defineModel<number[]>({ default: () => [] })

const staff = shallowRef<TransferUser[]>([])
const loaded = ref(false)
// для какого участка шла последняя загрузка
let requested: number | null | undefined
const load = useLoad(async () => {
  const section = (requested = props.section)
  const list = section ? await fetchTransferStaff(section) : []
  // пока шла загрузка, участок изменился: ответ устарел
  if (section !== props.section) return
  staff.value = list
  loaded.value = true
  // отмеченные не из этого участка снимаются
  const rest = model.value.filter((id) => list.some((u) => u.id === id))
  if (rest.length !== model.value.length) model.value = rest
})
/** Загрузить сотрудников; изменившийся за время загрузки участок грузится после неё. */
async function reload() {
  await load.run()
  if (requested !== props.section) await reload()
}
watch(
  () => props.section,
  () => {
    loaded.value = false
    void reload()
  },
  { immediate: true },
)

interface Item extends PersonItem {
  where: string
}
const items = computed<Item[]>(() =>
  staff.value.map((u) => {
    const now = userNow(u)
    return {
      id: u.id,
      name: u.name,
      me: isMe(u),
      duty: '',
      where: now ? `${userBelonging(u)} • ${t('сейчас: {where}', { where: now })}` : userBelonging(u),
    }
  }),
)

const columns = defineColumns<Item>([
  { field: 'name', title: 'Сотрудник', width: 'minmax(0, 1.2fr)', cell: CellPersonName },
  { field: 'where', title: 'Принадлежность', width: 'minmax(0, 1fr)' },
])

// отметка — ввод: убирает ошибку экрана
const edited = useDialogEdit()

function toggle(id: number) {
  edited()
  model.value = model.value.includes(id) ? model.value.filter((x) => x !== id) : [...model.value, id]
}
</script>

<style scoped lang="scss">
.transfer-resp {
  position: relative;
  flex: none;
  width: 24rem;
  // список внутри высоты столбцу не даёт: без наименьшей высоты в родителе столбец пропадает целиком
  min-height: 18rem;
  border-left: 0.1rem solid $zs-border;
}

// столбец не растит родителя: список прокручивается внутри
.transfer-resp__scroll {
  position: absolute;
  inset: 0;
  overflow-y: auto;
}

.transfer-resp__muted {
  color: $zs-text-muted;
  font-size: 0.8rem;
}
</style>
