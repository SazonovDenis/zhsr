<template>
  <div class="mrows">
    <template v-for="(row, index) in rows" :key="`${row.trip}-${row.seq}`">
      <div v-if="startsDay(index)" class="mrows__day">{{ fmtDate(row.forecast) }}</div>
      <div
        class="mrow"
        :class="{
          'mrow--cancel': row.state === BoardState.CANCELLED,
          [isLate(row.delayMin) ? 'mrow--late' : 'mrow--ok']: row.state !== BoardState.CANCELLED,
        }"
        @click="emit('pick', row)"
      >
        <div class="mrow__time">
          <b v-if="showsPlan(row)" class="mrow__plan">{{ fmtTime(row.planned) }}</b>
          <b>{{ fmtTime(showsPlan(row) || row.state !== BoardState.CANCELLED ? row.forecast : row.planned) }}</b>
          <!-- «Вовремя» не пишем: время без пометок и есть «вовремя» -->
          <div v-if="rowWord(row).tone !== 'ok'" class="mrow__word" :class="`mrow__word--${rowWord(row).tone}`">
            {{ rowWord(row).text }}
          </div>
        </div>
        <div class="mrow__dir">
          <div class="mrow__line">
            <b class="mrow__city">{{ row.city }}</b>
            <span v-if="badge(row)" class="mrow__badge" :class="`mrow__badge--${badge(row)!.tone}`">{{
              badge(row)!.text
            }}</span>
            <span v-else class="mrow__when" :class="{ 'mrow__when--late': isLate(row.delayMin) }">{{
              when(row)[0]
            }}</span>
          </div>
          <div class="mrow__line mrow__line--low">
            <small class="mrow__number">
              <span class="mrow__nn">№ {{ row.trainNumber }}</span
              ><span v-if="where(row)" class="mrow__where"> • {{ where(row) }}</span>
            </small>
            <span class="mrow__when" :class="{ 'mrow__when--late': isLate(row.delayMin) }">{{ whenLine(row) }}</span>
          </div>
        </div>
      </div>
    </template>
    <div v-if="rows.length === 0" class="mrows__day">{{ t('Поездов в ближайшие сутки нет') }}</div>
  </div>
</template>

<script setup lang="ts">
import type { BoardRow } from '@/api/board'
import { BoardState } from '@/api/board'
import { t } from '@/boot/i18n'
import { dayKey, fmtDate, fmtTime, isLate, rowBadge, rowWhen, rowWord } from './boardText'

/**
 * Строки табло на телефоне: время (при опоздании расписание зачёркнуто) и под ним состояние; справа — город и плашка
 * события, ниже номер поезда, где он и «когда». «Вовремя» не пишется. Нажатие на строку — событие pick.
 */
const props = defineProps<{
  rows: BoardRow[]
  /** табло: BoardKind */
  kind: number
  /** момент показа, мс */
  now: number
}>()

const emit = defineEmits<{ pick: [row: BoardRow] }>()

function startsDay(index: number): boolean {
  const before = index === 0 ? dayKey(props.now) : dayKey(props.rows[index - 1]!.forecast)
  return dayKey(props.rows[index]!.forecast) !== before
}

function showsPlan(row: BoardRow): boolean {
  return row.state !== BoardState.CANCELLED && row.state !== BoardState.DONE && isLate(row.delayMin)
}

/** Где поезд коротко, чтобы строка не переносилась: «стоит, 12 км»; в пути — ничего. */
function where(row: BoardRow): string {
  if (row.state === BoardState.CANCELLED || row.state === BoardState.DONE || row.state === BoardState.PRESENT) return ''
  if (row.distanceKm == null || !row.standsAt) return ''
  return t('стоит, {km} км', { km: row.distanceKm })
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
.mrows__day {
  padding: 0.8rem 1.1rem 0.3rem;
  color: var(--board-blue);
  font-size: 0.8rem;
  font-weight: 700;
  text-transform: uppercase;
}

.mrow {
  display: grid;
  grid-template-columns: 5.6rem minmax(0, 1fr);
  gap: 0.6rem;
  align-items: baseline;
  padding: 0.8rem;
  border-bottom: 0.1rem solid var(--board-line);
  background: #fff;
  cursor: pointer;

  &:active {
    background: var(--board-soft);
  }
}

.mrow__time b {
  display: block;
  font-size: 1.6rem;
  font-weight: 800;
  line-height: 1.1;
}

.mrow__plan {
  color: var(--board-muted);
  text-decoration: line-through;
}

// время — цветом только по опозданию: с опозданием или нет
.mrow--late .mrow__time b:not(.mrow__plan) {
  color: var(--board-amber);
}

.mrow--ok .mrow__time b:not(.mrow__plan) {
  color: var(--board-green);
}

.mrow--cancel .mrow__time b,
.mrow--cancel .mrow__city {
  color: var(--board-muted);
  text-decoration: line-through;
}

.mrow__word {
  margin-top: 0.1rem;
  font-size: 0.95rem;
  line-height: 1.15;
  white-space: pre-line;

  &--late {
    color: var(--board-amber);
  }

  &--cancel {
    color: var(--board-red);
    font-weight: 700;
  }
}

.mrow__dir {
  min-width: 0;
}

.mrow__line {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 0.6rem;
  min-width: 0;

  &--low {
    margin-top: 0.1rem;
  }
}

.mrow__city {
  min-width: 0;
  font-size: 1.2rem;
  line-height: 1.1;
}

.mrow__number {
  flex: 1 1 auto;
  min-width: 0;
  font-size: 0.95rem;
}

// номер не обрезается, обрезается «где поезд»
.mrow__nn,
.mrow__where {
  display: inline-block;
  white-space: nowrap;
}

.mrow__when {
  white-space: pre-line;
  flex: none;
  max-width: 12rem;
  color: var(--board-green);
  font-size: 0.95rem;
  font-weight: 500;
  line-height: 1.2;
  text-align: right;

  &--late {
    color: var(--board-amber);
  }
}

.mrow--cancel .mrow__when {
  color: var(--board-muted);
}

.mrow__badge {
  flex: none;
  padding: 0.2rem 0.6rem;
  border-radius: 0.4rem;
  font-size: 0.95rem;
  font-weight: 800;

  &--boarding {
    background: var(--board-blue);
    color: #fff;
  }

  &--arrived {
    background: var(--board-blue-soft);
    color: var(--board-blue);
    font-weight: 700;
  }

  &--arriving,
  &--wait,
  &--gone {
    background: #e4e7ec;
    color: var(--board-fg2);
    font-weight: 700;
  }
}
</style>
