<template>
  <div class="board-rows">
    <!-- заголовки столбцов: остаются на месте при прокрутке -->
    <div class="board-rows__cols q-px-lg q-py-sm">
      <div>{{ kind === BoardKind.DEPARTURE ? t('Время отправления') : t('Время прибытия') }}</div>
      <div class="board-rows__cols-dir">
        <span>{{ t('Поезд') }}</span>
        <span>{{ t('Где поезд и статус') }}</span>
      </div>
    </div>
    <template v-for="(row, index) in rows" :key="`${row.trip}-${row.seq}`">
      <div v-if="startsDay(index)" class="board-rows__day q-px-lg q-pt-md q-pb-xs">{{ fmtDate(row.forecast) }}</div>
      <div
        class="board-row q-px-lg q-py-sm"
        :class="{
          'board-row--selected': selected === row.trip,
          'board-row--cancel': row.state === BoardState.CANCELLED,
          [isLate(row.delayMin) ? 'board-row--late' : 'board-row--ok']: row.state !== BoardState.CANCELLED,
        }"
        @click="emit('pick', row)"
      >
        <div class="board-row__time">
          <!-- опаздывает: расписание зачёркнуто, под ним новое время -->
          <b v-if="showsPlan(row)" class="board-row__plan">{{ fmtTime(row.planned) }}</b>
          <b>{{ fmtTime(row.state === BoardState.CANCELLED || !showsPlan(row) ? row.planned : row.forecast) }}</b>
          <div class="board-row__word" :class="`board-row__word--${rowWord(row).tone}`">{{ rowWord(row).text }}</div>
        </div>
        <div class="board-row__dir">
          <div class="board-row__city">{{ row.city }}</div>
          <div class="board-row__number">
            № {{ row.trainNumber }}
            <template v-if="row.via.length > 0">
              • {{ t('через {stations}', { stations: row.via.join(', ') }) }}</template
            >
            <template v-else> • {{ t('без остановок') }}</template>
          </div>
          <span v-if="rowWhere(row)" class="board-row__where">{{ rowWhere(row) }}</span>
          <!-- плашка события и «когда» — один блок справа -->
          <div class="board-row__side">
            <span v-if="badge(row)" class="board-row__badge" :class="`board-row__badge--${badge(row)!.tone}`">{{
              badge(row)!.text
            }}</span>
            <span v-else class="board-row__when" :class="{ 'board-row__when--late': isLate(row.delayMin) }">{{
              when(row)[0]
            }}</span>
            <span class="board-row__when" :class="{ 'board-row__when--late': isLate(row.delayMin) }">{{
              whenLine(row)
            }}</span>
          </div>
        </div>
      </div>
    </template>
    <div v-if="rows.length === 0" class="board-rows__empty q-pa-lg">{{ t('Поездов в ближайшие сутки нет') }}</div>
  </div>
</template>

<script setup lang="ts">
import type { BoardRow } from '@/api/board'
import { BoardKind, BoardState } from '@/api/board'
import { t } from '@/boot/i18n'
import { dayKey, fmtDate, fmtTime, isLate, rowBadge, rowWhen, rowWhere, rowWord } from './boardText'

/**
 * Строки табло станции: время (при опоздании расписание зачёркнуто), состояние под ним, станция назначения или
 * отправления, номер поезда и остановки, справа плашка события и «когда», под городом — где поезд. Нажатие на
 * строку — событие pick. Ушедшие и прибывшие поезда сервер оставляет на табло 10 минут.
 */
const props = defineProps<{
  rows: BoardRow[]
  /** табло: BoardKind */
  kind: number
  /** рейс, открытый в карточке */
  selected: number | null
  /** момент показа, мс */
  now: number
}>()

const emit = defineEmits<{ pick: [row: BoardRow] }>()

/** Начинается ли с этой строки новый день: заголовок с датой стоит перед первой строкой не сегодняшнего дня. */
function startsDay(index: number): boolean {
  const key = dayKey(props.rows[index]!.forecast)
  const before = index === 0 ? dayKey(props.now) : dayKey(props.rows[index - 1]!.forecast)
  return key !== before
}

function showsPlan(row: BoardRow): boolean {
  return row.state !== BoardState.CANCELLED && isLate(row.delayMin) && row.state !== BoardState.DONE
}

const badge = (row: BoardRow) => rowBadge(row, props.kind)
const when = (row: BoardRow) => rowWhen(row, props.kind, props.now)
// «когда» вторым словом: «через 12 мин»; рядом с плашкой события («Посадка») впереди остаётся что — «отправление через
// 12 мин»; у «Прибывает» оно было бы повтором
function whenLine(row: BoardRow): string {
  const [what, how] = when(row)
  return badge(row) && what && badge(row)!.tone !== 'arriving' ? `${what} ${how}` : how
}
</script>

<style scoped lang="scss">
.board-rows__cols {
  position: sticky;
  top: 0;
  z-index: 1;
  display: grid;
  grid-template-columns: 7.5rem minmax(0, 1fr);
  // «Время отправления» в две строки: остальные заголовки — по её середине
  align-items: center;
  gap: 1.4rem;
  border-bottom: 0.1rem solid $zs-border-row;
  background: #fff;
  color: $zs-text-muted;
  font-size: 0.75rem;
  font-weight: 700;
  letter-spacing: 0.06em;
  line-height: 1.3;
  text-transform: uppercase;
}

.board-rows__cols-dir {
  display: flex;
  justify-content: space-between;
  white-space: nowrap;
}

.board-rows__day {
  border-bottom: 0.1rem solid $zs-border-row;
  color: $zs-text-muted;
  font-size: 0.8rem;
  font-weight: 700;
  text-transform: uppercase;
}

.board-rows__empty {
  color: $zs-text-muted;
}

.board-row {
  display: grid;
  grid-template-columns: 7.5rem minmax(0, 1fr);
  gap: 1.4rem;
  align-items: baseline;
  border-bottom: 0.1rem solid $zs-border-row;
  cursor: pointer;

  &:hover {
    background: $zs-bg-hover;
  }

  &--selected {
    background: $zs-selected-bg;
    box-shadow: inset 0.3rem 0 0 $primary;
  }
}

.board-row__time b {
  display: block;
  font-size: 1.4rem;
  font-weight: 800;
  line-height: 1.1;
}

.board-row__plan {
  color: $zs-text-muted;
  text-decoration: line-through;
}

// время — цветом только при опоздании; вовремя — обычным цветом
.board-row--late .board-row__time b:not(.board-row__plan) {
  color: var(--board-late);
}

.board-row--cancel .board-row__time b,
.board-row--cancel .board-row__city {
  color: $zs-text-muted;
  text-decoration: line-through;
}

.board-row__word {
  font-size: 0.95rem;
  white-space: pre-line;

  &--late {
    color: var(--board-late);
  }

  &--cancel {
    color: $zs-danger;
    font-weight: 700;
  }
}

.board-row__dir {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  column-gap: 1.4rem;
  row-gap: 0.2rem;
  align-items: baseline;
  min-width: 0;
}

.board-row__city {
  grid-column: 1;
  overflow: hidden;
  font-size: 1.4rem;
  font-weight: 800;
  line-height: 1.1;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.board-row__number {
  grid-column: 1;
  min-width: 0;
  color: $zs-text-muted;
  font-size: 0.95rem;
}

.board-row__side {
  display: flex;
  flex-direction: column;
  grid-column: 2;
  grid-row: 1 / span 3;
  align-items: flex-end;
  align-self: start;
  white-space: nowrap;
}

.board-row__where,
.board-row__when {
  font-size: 0.95rem;
  white-space: pre-line;
}

.board-row__when {
  text-align: right;
}

.board-row__when {
  color: $zs-ok-fg;

  &--late {
    color: var(--board-late);
  }
}

.board-row__where {
  grid-column: 1;
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.board-row__badge {
  padding: 0.1rem 0.6rem;
  border-radius: 0.4rem;
  font-size: 0.95rem;
  font-weight: 700;

  &--boarding {
    background: $primary;
    color: #fff;
  }

  &--arrived {
    background: $zs-selected-bg;
    color: $primary;
  }

  &--arriving,
  &--wait,
  &--gone {
    background: #e4e7ec;
    color: $zs-text;
  }
}
</style>
