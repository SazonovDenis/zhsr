<template>
  <span class="change-line">
    <span :class="{ 'change-line__overdue': change.overdue }">{{ kind }}{{ text }}</span>
    <span v-if="deviation" class="change-line__muted">{{ deviation }}</span>
    <span v-for="note in notes" :key="note" class="change-line__overdue">{{ note }}</span>
    <q-btn
      v-for="a in actions"
      :key="a.label"
      flat
      dense
      no-caps
      color="primary"
      padding="0"
      :disable="!!a.reason || disable"
      :title="a.reason || undefined"
      @click="a.run"
    >
      {{ t(a.label) }}
    </q-btn>
  </span>
</template>

<script setup lang="ts">
import { computed } from 'vue'

import type { CompositionChange } from '@/api/composition'
import { t } from '@/boot/i18n'
import { dictManager } from '@/shared/dict/DictManager'
import { formatDateTime } from '@/shared/format'
import {
  changeActions,
  deviationText,
  isAttach,
  isSeq,
  isWaiting,
  numNotes,
  seqNumKey,
} from '@/shared/trains/trainJournal'

/**
 * Прицепка или отцепка вагона одной строкой с действиями: план — «прицепка по плану: Астана, 30.10 11:00, №12» с
 * «Отметить выполнение» и «Отменить план»; факт — «прицеплен: Астана, 28.10 06:00» с отклонением от плана и «Удалить факт».
 * Порядок и нумерация — «смена нумерации по плану» или «смена нумерации» (по тому, что меняется). У ожидающего плана с
 * занятым номером — пояснение.
 * Кнопки видны всегда; недоступные — неактивны, причина во всплывающей подсказке. Справочник Station готовит страница.
 *
 * @prop change     запись журнала
 * @prop facts      известные факты поезда или рейса: факт не удалить, пока после него есть факты того же вагона
 * @prop disable    идёт другое действие
 */
const props = withDefaults(
  defineProps<{ change: CompositionChange; facts?: CompositionChange[]; disable?: boolean }>(),
  {
    facts: () => [],
    disable: false,
  },
)
const emit = defineEmits<{
  mark: [change: CompositionChange]
  cancel: [change: CompositionChange]
  undo: [change: CompositionChange]
}>()

const waiting = computed(() => isWaiting(props.change))
const deviation = computed(() => deviationText(props.change))
const notes = computed(() => numNotes(props.change))

/** Слово вида: план — «прицепка по плану», факт — «прицеплен». */
const kind = computed(() => {
  if (isSeq(props.change)) {
    const what = t(seqNumKey(props.change)).toLowerCase()
    return waiting.value ? t('{what} по плану', { what }) : what
  }
  const attach = isAttach(props.change)
  if (waiting.value) return attach ? t('прицепка по плану') : t('отцепка по плану')
  return attach ? t('прицеплен') : t('отцеплен')
})

/** После слова вида: «: Астана, 30.10 11:00, №7», у просроченного плана — «• просрочен». */
const text = computed(() => {
  const c = props.change
  const where = dictManager.getValue('Station', c.station)
  const time = formatDateTime(c.dt)
  const num = isAttach(c) && c.num !== null ? `, №${c.num}` : ''
  const overdue = waiting.value && c.overdue ? ` • ${t('просрочен')}` : ''
  return `: ${where}, ${time}${num}${overdue}`
})

const actions = computed(() =>
  changeActions(props.change, props.facts, {
    mark: (c) => emit('mark', c),
    cancel: (c) => emit('cancel', c),
    undo: (c) => emit('undo', c),
  }),
)
</script>

<style scoped lang="scss">
.change-line {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 0.5rem;
  color: $zs-text-muted;
  font-size: 0.8rem;
}

.change-line__overdue {
  color: $zs-error-fg;
}

.change-line__muted {
  color: $zs-text-faint;
}
</style>
