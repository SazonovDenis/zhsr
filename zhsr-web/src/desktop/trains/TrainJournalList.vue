<template>
  <section class="train-journal">
    <!-- подпись — как подпись состава справа -->
    <GroupTitle>{{ t('Журнал отцепок и прицепок') }}</GroupTitle>

    <div class="train-journal__box">
      <!-- заголовки колонок — как у таблиц; колонки — как у записи журнала -->
      <div class="train-journal__cols q-py-sm q-pl-md q-pr-xs" role="row">
        <span role="columnheader">{{ t('Время') }}</span>
        <span role="columnheader">{{ t('Событие') }}</span>
      </div>

      <div ref="scrollEl" class="train-journal__list" @keydown="onArrow">
        <div v-if="rows.length === 0" class="train-journal__empty q-px-md q-py-sm">{{ t('Записей нет') }}</div>
        <!-- записи журнала, отметки маршрутов рейса и «Текущее состояние» — одной шкалой по времени -->
        <template v-for="(row, i) in rows" :key="row.key">
          <JournalItem
            v-if="row.now"
            class="train-journal__now"
            :change="null"
            :selected="nowSelected"
            @select="emit('select-now')"
          />
          <JournalMark
            v-else-if="row.mark"
            :mark="row.mark"
            :selected="isMarkSelected(row.mark)"
            @select="emit('select-mark', row.mark)"
          />
          <!-- план, отменённый вместе с маршрутом рейса: без действий, щелчок выбирает маршрут рейса -->
          <JournalItem
            v-else-if="row.change && row.cancelled"
            :change="row.change"
            :hide-time="i > 0 && rows[i - 1]!.dt === row.dt"
            :selected="false"
            cancelled
            @select="row.change.tripRoute && emit('pick-route', row.change.tripRoute.id)"
            @trip="emit('pick-route', $event)"
          />
          <JournalItem
            v-else-if="row.change"
            :change="row.change"
            :hide-time="i > 0 && rows[i - 1]!.dt === row.dt"
            :selected="selected === changeKey(row.change)"
            :has-menu="actionsOf(row.change).length > 0"
            @select="emit('select', changeKey(row.change!))"
            @menu="openMenu($event, row.change!)"
            @trip="emit('pick-route', $event)"
          />
        </template>
      </div>
    </div>
    <RowMenu ref="menuEl" />
  </section>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, useTemplateRef } from 'vue'

import type { TripComposition, CompositionChange } from '@/api/composition'
import { t } from '@/boot/i18n'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import RowMenu from '@/shared/components/table/RowMenu.vue'
import { arrowTarget } from '@/shared/composables/listArrows'
import type { JournalMark as Mark } from '@/shared/trains/trainJournal'
import { nowMinute } from '@/shared/since'
import { changeActions, changeKey, journalOf, tripRouteMarks } from '@/shared/trains/trainJournal'
import JournalItem from './TrainJournalItem.vue'
import JournalMark from './TrainJournalMark.vue'

/**
 * Журнал состава рейса (Ф-ПОЕ-02): подпись «Журнал отцепок и прицепок», в рамке — заголовки колонок «Время» и «Событие»
 * и одной шкалой по времени записи всех маршрутов рейса (факты и ожидающие планы), отметки отправления и прибытия
 * каждого неотменённого маршрута рейса (TrainJournalMark: фактические, иначе плановые) и строка «Текущее состояние» на
 * своём месте по времени. Время, равное времени записи выше, не повторяется. Выбор записи — момент, на который справа
 * показан состав: у факта — по факту, у плана — ожидаемый; «Текущее состояние» — текущий состав; отметка — состав
 * маршрута рейса на её момент. У записи — меню действий: «Отметить выполнение» и «Отменить план» у плана, «Удалить
 * факт» у факта; недоступные — с причиной. Планы, отменённые вместе с маршрутом рейса, — с пометкой «отменён», без
 * действий. Номер маршрута записи — мягкая ссылка: выбрать этот маршрут рейса (событие
 * pick-route). Список прокручен к строке «Текущее состояние».
 *
 * @prop card        состав рейса
 * @prop selected    выбранная запись (changeKey); null — не выбрана
 * @prop selectedMark выбранная отметка (JournalMark.key); null — не выбрана
 * @prop tripRoute   выбранный маршрут рейса: без выбора записи и отметки выделена его отметка отправления
 * @prop nowSelected выбрана строка «Текущее состояние»
 */
const props = withDefaults(
  defineProps<{
    card: TripComposition
    selected: string | null
    disable?: boolean
    selectedMark?: string | null
    tripRoute?: number | null
    nowSelected?: boolean
  }>(),
  { disable: false, selectedMark: null, tripRoute: null, nowSelected: false },
)

const emit = defineEmits<{
  select: [key: string | null]
  'select-mark': [mark: Mark]
  'select-now': []
  'pick-route': [tripRoute: number]
  mark: [change: CompositionChange]
  cancel: [change: CompositionChange]
  undo: [change: CompositionChange]
  edit: [change: CompositionChange]
}>()

/** Выделена ли отметка: выбрана; без выбора — отметка отправления выбранного маршрута рейса. */
function isMarkSelected(m: Mark): boolean {
  if (props.selectedMark !== null) return props.selectedMark === m.key
  return props.selected === null && !props.nowSelected && props.tripRoute === m.tripRoute.id && m.kind === 'departure'
}

/** Стрелки вверх и вниз — выбор соседней строки журнала. */
function onArrow(e: KeyboardEvent) {
  const el = arrowTarget(e, '.journal-item, .journal-mark', '.journal-item--selected, .journal-mark--selected')
  el?.focus()
  el?.click()
}

/** Строка журнала: запись, отметка маршрута рейса или «Текущее состояние». */
interface JournalRow {
  key: string
  dt: string
  change: CompositionChange | null
  mark: Mark | null
  now: boolean
  /** план отменён вместе с маршрутом рейса */
  cancelled?: boolean
}

/**
 * Записи, отметки и «Текущее состояние» одной шкалой по времени. В один момент с отправлением записи — перед
 * отправлением: это прицепки и отцепки на станции отправления, без отметки которых маршрут рейса не отправляется; в
 * один момент с прибытием записи — после прибытия.
 */
const rows = computed<JournalRow[]>(() => {
  const { facts, plans } = journalOf(props.card)
  const list: JournalRow[] = [
    ...tripRouteMarks(props.card).map((m) => ({ key: `m${m.key}`, dt: m.dt, change: null, mark: m, now: false })),
    ...[...facts, ...plans].map((c) => ({ key: `c${changeKey(c)}`, dt: c.dt, change: c, mark: null, now: false })),
    ...props.card.cancelled.map((c) => ({
      key: `x${changeKey(c)}`,
      dt: c.dt,
      change: c,
      mark: null,
      now: false,
      cancelled: true,
    })),
    { key: 'now', dt: new Date(nowMinute.value).toISOString(), change: null, mark: null, now: true },
  ]
  return list.sort((a, b) => new Date(a.dt).getTime() - new Date(b.dt).getTime() || sameTimeOrder(a) - sameTimeOrder(b))
})

/** Порядок строк одного момента: прибытие, затем записи, затем отправление. */
function sameTimeOrder(row: JournalRow): number {
  if (!row.mark) return 0
  return row.mark.kind === 'departure' ? 1 : -1
}

const scrollEl = useTemplateRef<HTMLElement>('scrollEl')
const menuEl = useTemplateRef<InstanceType<typeof RowMenu>>('menuEl')

const actionsOf = (c: CompositionChange) =>
  changeActions(c, props.card.changes, {
    mark: (x) => emit('mark', x),
    cancel: (x) => emit('cancel', x),
    undo: (x) => emit('undo', x),
    edit: (x) => emit('edit', x),
  })

function openMenu(e: MouseEvent, c: CompositionChange) {
  const items = actionsOf(c).map((a) => ({
    label: a.label,
    reason: a.reason || (props.disable ? t('Идёт другое действие') : ''),
    separator: false,
    run: a.run,
  }))
  void menuEl.value?.show(items, e.clientX, e.clientY, true)
}

/** К строке «Текущее состояние»: она — в середине списка. */
async function scrollToNow() {
  await nextTick()
  const list = scrollEl.value
  const now = list?.querySelector<HTMLElement>('.train-journal__now')
  if (list && now) list.scrollTop = Math.max(0, now.offsetTop - list.clientHeight / 2)
}
onMounted(scrollToNow)
</script>

<style scoped lang="scss">
.train-journal {
  display: flex;
  flex-direction: column;
  gap: 0.6rem;
  min-height: 0;
}

.train-journal__modes {
  display: flex;
  flex: none;
  flex-wrap: wrap;
  align-items: center;
  gap: 0.6rem;
}

.train-journal__box {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
  overflow: hidden;
  border: $zs-gray-border;
  border-radius: 0.3rem;
  background: #fff;
}

// заголовки колонок — как у DataTable; колонки и отступы — как у записи (TrainJournalItem, с полосой выбора слева)
.train-journal__cols {
  display: grid;
  flex: none;
  grid-template-columns: 2.8rem minmax(0, 1fr) 1.2rem;
  gap: 0.6rem;
  border-left: 0.2rem solid transparent;
  background: $zs-table-head-bg;
  box-shadow: inset 0 -0.0625rem 0 $zs-table-head-border;
  color: $zs-table-head-fg;
  font-size: 0.8rem;
  font-weight: 600;
  white-space: nowrap;
}

.train-journal__list {
  position: relative;
  flex: 1;
  min-height: 0;
  overflow-y: auto;
}

.train-journal__empty {
  color: $zs-text-faint;
  font-size: 0.8rem;
}
</style>
