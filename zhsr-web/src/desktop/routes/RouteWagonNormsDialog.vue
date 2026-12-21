<template>
  <FormDialog
    v-model:show="show"
    title="Норма вагонов маршрута"
    width="40rem"
    :running="running"
    :error="error"
    hint="Маршрут рейса, у которого вагонов какого-то типа и класса не столько, сколько в норме, получает жёлтую неготовность"
    @ok="save"
  >
    <div class="column q-gutter-y-sm">
      <div v-if="rows.length > 0" class="norms__grid">
        <FieldLabel>{{ t('Тип вагона') }}</FieldLabel>
        <FieldLabel>{{ t('Класс вагона') }}</FieldLabel>
        <FieldLabel>{{ t('Вагонов') }}</FieldLabel>
        <span />
        <template v-for="(r, index) in rows" :key="r.key">
          <CbList
            v-model="r.wagonType"
            single
            placeholder="Выберите…"
            :values="dictChoices('WagonType')"
            :source="dictSource('WagonType')"
          />
          <CbList
            v-model="r.wagonClass"
            single
            placeholder="Выберите…"
            :values="dictChoices('WagonClass')"
            :source="dictSource('WagonClass')"
          />
          <TextInput v-model="r.quantity" inputmode="numeric" width="5rem" />
          <q-btn
            unelevated
            outline
            color="remove"
            class="zs-soft-border"
            icon="close"
            padding="0.4rem"
            :title="t('Удалить')"
            @click="rows.splice(index, 1)"
          />
        </template>
      </div>
      <div v-else class="zs-sub">{{ t('Норма не задана') }}</div>
      <div>
        <SoftLink text="+ Строка нормы" @click="add" />
      </div>
    </div>
  </FormDialog>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'

import type { Route, RouteWagonNorm } from '@/api/routes'
import { saveWagonNorms } from '@/api/routes'
import { t } from '@/boot/i18n'
import CbList from '@/shared/components/choice/CbList.vue'
import FormDialog from '@/shared/components/dialog/FormDialog.vue'
import FieldLabel from '@/shared/components/form/FieldLabel.vue'
import SoftLink from '@/shared/components/form/SoftLink.vue'
import TextInput from '@/shared/components/form/TextInput.vue'
import { dictChoices, dictSource } from '@/shared/dict/dictChoices'
import type { ShownError } from '@/shared/errors'
import { formError, shownError } from '@/shared/errors'

/**
 * Норма вагонов маршрута: строки «тип вагона, класс вагона, сколько вагонов». Набор сохраняется целиком, прежние строки
 * заменяются. Пустой набор — нормы нет. Проверки — при сохранении: тип и класс выбраны, число вагонов больше нуля,
 * пара типа и класса не повторяется. Открывается через openDialog, результат — карточка маршрута (Route).
 *
 * @prop route   маршрут — id
 * @prop norms   текущая норма маршрута
 */
const props = defineProps<{ route: number; norms: RouteWagonNorm[] }>()

const show = defineModel<boolean>('show', { default: false })
const emit = defineEmits<{ done: [route: Route] }>()

/** Строка нормы в форме: число вагонов — текстом, как введено. */
interface NormRow {
  key: number
  wagonType: number | null
  wagonClass: number | null
  quantity: string
}

let nextKey = 1
const rows = reactive<NormRow[]>(
  props.norms.map((n) => ({
    key: nextKey++,
    wagonType: n.wagonType,
    wagonClass: n.wagonClass,
    quantity: String(n.quantity),
  })),
)

function add() {
  rows.push({ key: nextKey++, wagonType: null, wagonClass: null, quantity: '' })
}

const running = ref(false)
const error = ref<ShownError | null>(null)

/** Ошибка строк нормы; ошибок нет — пусто. */
function rowsError(): string {
  const pairs = new Set<string>()
  for (const r of rows) {
    if (r.wagonType === null) return t('Выберите тип вагона')
    if (r.wagonClass === null) return t('Выберите класс вагона')
    const quantity = Number(r.quantity.trim())
    if (!/^\d+$/.test(r.quantity.trim()) || quantity <= 0) return t('Число вагонов в норме - больше нуля')
    const pair = `${r.wagonType}:${r.wagonClass}`
    if (pairs.has(pair)) return t('Норма на тип и класс вагона задана дважды')
    pairs.add(pair)
  }
  return ''
}

async function save() {
  const message = rowsError()
  if (message) {
    error.value = formError(message)
    return
  }
  error.value = null
  running.value = true
  try {
    const norms = rows.map((r) => ({
      wagonType: r.wagonType!,
      wagonClass: r.wagonClass!,
      quantity: Number(r.quantity.trim()),
    }))
    emit('done', await saveWagonNorms(props.route, norms))
  } catch (e) {
    error.value = shownError(e)
  } finally {
    running.value = false
  }
}
</script>

<style scoped lang="scss">
.norms__grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr) max-content max-content;
  gap: 0.5rem;
  align-items: center;
}
</style>
