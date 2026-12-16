<template>
  <div ref="scrollEl" class="data-table" tabindex="0" @keydown="onKeydown">
    <div class="data-table__inner">
      <!-- шапка: в том же контейнере прокрутки, что и строки, поэтому колонки не съезжают из-за полосы прокрутки -->
      <div class="data-table__head data-table__grid" :style="gridStyle" role="row">
        <div
          v-for="col in columns"
          :key="col.field"
          class="data-table__head-cell q-py-sm"
          :class="[alignClass(col), paddingClass(col), { 'data-table__head-cell--sortable': col.sortable }]"
          role="columnheader"
          :aria-sort="ariaSort(col)"
          :title="col.sortable ? t('Сортировать') : undefined"
          @click="onHeaderClick(col)"
        >
          <component :is="col.header" v-if="col.header" :column="col" />
          <template v-else>{{ headerText(col) }}</template>
          <q-icon
            v-if="col.sortable"
            :name="sortIcon(col)"
            size="0.9rem"
            class="data-table__sort-icon"
            :class="{ 'data-table__sort-icon--active': sortedBy(col) }"
          />
        </div>
      </div>

      <!-- строки рендерятся по мере прокрутки: в DOM только видимые -->
      <q-virtual-scroll
        v-if="scrollEl && rows.length > 0"
        ref="virtualScroll"
        :scroll-target="scrollEl"
        :items="rows"
        role="rowgroup"
      >
        <template #default="{ item, index }: { item: Row; index: number }">
          <div
            :key="keyOf(item)"
            class="data-table__row"
            :class="{
              'data-table__row--selected': isSelected(item),
              'data-table__row--struck': struck?.(item),
              'data-table__row--muted': muted?.(item),
            }"
            role="row"
            @click.capture="onRowCapture(item)"
            @click="onRowClick($event, item)"
            @dblclick="emit('row-dblclick', item)"
            @contextmenu="onContextMenu($event, item)"
          >
            <slot name="row" :row="item" :index="index" :grid-style="gridStyle">
              <div class="data-table__grid" :style="gridStyle">
                <div
                  v-for="col in columns"
                  :key="col.field"
                  class="data-table__cell q-py-sm"
                  :class="[alignClass(col), paddingClass(col), col.cellClass]"
                  role="cell"
                >
                  <component :is="col.cell ?? CellText" :row="item" :value="item[col.field]" :column="col" />
                </div>
              </div>
            </slot>
            <!-- меню строки: три точки в конце строки, полупрозрачные; то же меню — по правой кнопке -->
            <button
              v-if="hasMenu(item)"
              type="button"
              class="data-table__menu-btn q-pa-none"
              :title="t('Действия')"
              :aria-label="t('Действия')"
              @click.stop="onMenuButton($event, item)"
              @dblclick.stop
            >
              <q-icon name="more_vert" size="1.2rem" />
            </button>
          </div>
        </template>
      </q-virtual-scroll>

      <!-- строк ещё нет и идёт загрузка — спиннер на месте строк: у пустой таблицы высота — только шапка -->
      <LoadSpinner v-if="loading && rows.length === 0" />
      <!-- ошибка загрузки — на месте строк, а не «нет данных» -->
      <ErrorBox v-else-if="error && !loading" :error="error" :retry="retry" class="data-table__error q-ma-md" />
      <div v-else-if="rows.length === 0 && !loading" class="data-table__empty zs-hint q-pa-lg">{{ emptyText }}</div>

      <!-- подвал по колонкам: есть, если подвал задан хотя бы у одной колонки -->
      <div v-if="hasColumnFooter" class="data-table__foot data-table__grid" :style="gridStyle" role="row">
        <div
          v-for="col in columns"
          :key="col.field"
          class="data-table__foot-cell q-py-sm"
          :class="[alignClass(col), paddingClass(col)]"
        >
          <template v-if="typeof col.footer === 'string'">{{ col.footer }}</template>
          <component :is="col.footer" v-else-if="col.footer" :rows="rows" :column="col" />
        </div>
      </div>
    </div>

    <!-- свободный подвал под таблицей -->
    <div v-if="$slots.footer" class="data-table__footer q-py-sm q-px-md">
      <slot name="footer" :rows="rows" />
    </div>

    <RowMenu ref="rowMenuEl" />

    <!-- строки уже есть, идёт новая загрузка — спиннер поверх строк, без плавного появления -->
    <q-inner-loading :showing="loading && rows.length > 0" :transition-duration="0">
      <q-spinner color="primary" size="2.5rem" />
    </q-inner-loading>
  </div>
</template>

<script setup lang="ts" generic="Row extends object">
import type { QVirtualScroll } from 'quasar'
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'

import { t } from '@/boot/i18n'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import LoadSpinner from '@/shared/components/LoadSpinner.vue'
import type { ShownError } from '@/shared/errors'
import CellText from './CellText.vue'
import RowMenu from './RowMenu.vue'
import type { Column, RowKey, RowMenuItem, TableSort } from './types'

/**
 * Таблица из колонок-описаний (см. Column в types.ts).
 *
 * - Раскладка на CSS grid: ширина колонки — дорожка grid, поэтому ширина в символах ('10ch') соблюдается точно.
 * - Ячейка — компонент из column.cell, по умолчанию CellText. Строку целиком можно заменить слотом row.
 * - Шапка и подвал по колонкам закреплены сверху и снизу при прокрутке, строки рендерятся виртуально.
 * - Сортировка — только по колонкам с sortable. Таблица сама не сортирует: клик по заголовку
 *   отправляет событие sort с полным запросом, а владелец загружает данные заново. Клики по одной колонке идут по
 *   кругу: по возрастанию → по убыванию → без сортировки (null, порядок сервера). Клик по другой колонке —
 *   сортировка по ней по возрастанию.
 * - Выбранная строка (v-model:selected) подсвечивается, а при смене выбора прокручивается в видимую область.
 * - Таблица получает фокус (щелчок, Tab, focus()); стрелки вверх и вниз переводят выбор на соседнюю строку.
 * - Строка может быть бледной (muted).
 * - Строка может быть зачёркнута (struck): значения перечёркнуты, например у отключённой записи.
 * - Подвал: строка по колонкам (column.footer) и свободный слот footer под таблицей.
 * - Меню строки (rowMenu): в конце строки — полупрозрачные три точки, по ним и по правой кнопке мыши открывается меню
 *   действий. Пункты задаёт страница; у пункта — видимость и причина недоступности для строки. Открытие меню выбирает
 *   строку. Если видимых пунктов нет — нет ни точек, ни меню (по правой кнопке — обычное меню браузера).
 */
const props = withDefaults(
  defineProps<{
    columns: Column<Row>[]
    rows: Row[]
    /** поле строки с ключом или функция, вычисляющая ключ */
    // eslint-disable-next-line @typescript-eslint/no-redundant-type-constituents -- ложное срабатывание на generic компонента
    rowKey: (keyof Row & string) | ((row: Row) => RowKey)
    /** строка показывается зачёркнутой: например, отключённая запись; null — зачёркнутых строк нет */
    struck?: ((row: Row) => boolean) | null
    /** строка показывается бледной: например, вагон, которого нет в составе; null — бледных строк нет */
    muted?: ((row: Row) => boolean) | null
    sort?: TableSort | null
    loading?: boolean
    /** текст на русском, когда строк нет; переводится при показе */
    empty?: string
    /** ошибка загрузки строк: показывается вместо строк; null — ошибки нет */
    error?: ShownError | null
    /** повтор загрузки: клик по ошибке запускает его; null — повтора нет */
    retry?: (() => void) | null
    /** меню строки: пункты по порядку; null — меню нет */
    rowMenu?: RowMenuItem<Row>[] | null
    /** выбор строки снимают повторный щелчок по ней и Escape */
    deselect?: boolean
    /** строки с отметками: пробел на выделенной строке — то же, что щелчок по ней (row-click); щелчок по самой отметке выделяет строку */
    spacePick?: boolean
  }>(),
  {
    struck: null,
    muted: null,
    sort: null,
    loading: false,
    empty: 'Нет данных',
    error: null,
    retry: null,
    rowMenu: null,
    deselect: false,
    spacePick: false,
  },
)

/** ключ выбранной строки; владелец выбор не ведёт — его ведёт сама таблица */
const selected = defineModel<RowKey | null>('selected', { default: null })

const emit = defineEmits<{
  'row-click': [row: Row]
  'row-dblclick': [row: Row]
  sort: [sort: TableSort | null]
}>()

defineSlots<{
  row?: (props: { row: Row; index: number; gridStyle: Record<string, string> }) => unknown
  footer?: (props: { rows: Row[] }) => unknown
}>()

const scrollEl = ref<HTMLElement | null>(null)
const virtualScroll = ref<QVirtualScroll | null>(null)

const gridStyle = computed(() => ({
  gridTemplateColumns: props.columns.map((col) => col.width ?? 'minmax(min-content, 1fr)').join(' '),
}))

const hasColumnFooter = computed(() => props.columns.some((col) => col.footer !== undefined))

const emptyText = computed(() => t(props.empty))

function keyOf(row: Row): RowKey {
  const rowKey = props.rowKey
  if (typeof rowKey === 'function') return rowKey(row)
  const value: unknown = row[rowKey]
  return value as RowKey
}

function isSelected(row: Row): boolean {
  return selected.value !== null && keyOf(row) === selected.value
}

function alignClass(col: Column<Row>): string {
  return `data-table--align-${col.align ?? 'left'}`
}

function paddingClass(col: Column<Row>): string {
  if (props.rowMenu && col === props.columns.at(-1)) return 'q-pl-md data-table--menu-gap'
  return col.dense ? 'q-pl-md q-pr-xs' : 'q-px-md'
}

function headerText(col: Column<Row>): string {
  const title = t(col.title)
  return col.unit ? `${title}, ${t(col.unit)}` : title
}

function sortFieldOf(col: Column<Row>): string {
  return col.sortField ?? col.field
}

function sortedBy(col: Column<Row>): boolean {
  return !!col.sortable && props.sort?.field === sortFieldOf(col)
}

// стрелка вниз — по возрастанию (как читается список сверху вниз), вверх — по убыванию; не отсортирована — обе
function sortIcon(col: Column<Row>): string {
  if (!sortedBy(col)) return 'unfold_more'
  return props.sort?.desc ? 'arrow_upward' : 'arrow_downward'
}

function ariaSort(col: Column<Row>): 'ascending' | 'descending' | 'none' | undefined {
  if (!col.sortable) return undefined
  if (!sortedBy(col)) return 'none'
  return props.sort?.desc ? 'descending' : 'ascending'
}

function onHeaderClick(col: Column<Row>) {
  if (!col.sortable) return
  const field = sortFieldOf(col)
  if (props.sort?.field !== field) emit('sort', { field, desc: false })
  else if (!props.sort.desc) emit('sort', { field, desc: true })
  else emit('sort', null)
}

// --- меню строки

const rowMenuEl = ref<InstanceType<typeof RowMenu> | null>(null)

function menuItems(row: Row) {
  return (props.rowMenu ?? [])
    .filter((item) => item.visible?.(row) ?? true)
    .map((item) => ({
      label: item.label,
      reason: item.disabled?.(row) ?? '',
      separator: !!item.separator,
      run: () => item.run(row),
    }))
}

function hasMenu(row: Row): boolean {
  return !!props.rowMenu && props.rowMenu.some((item) => item.visible?.(row) ?? true)
}

function openMenu(row: Row, x: number, y: number, alignRight = false) {
  selected.value = keyOf(row)
  void rowMenuEl.value?.show(menuItems(row), x, y, alignRight)
}

// под тремя точками, правым краем к ним
function onMenuButton(e: MouseEvent, row: Row) {
  const rect = (e.currentTarget as HTMLElement).getBoundingClientRect()
  openMenu(row, rect.right, rect.bottom, true)
}

// у курсора; без пунктов — обычное меню браузера
function onContextMenu(e: MouseEvent, row: Row) {
  if (!hasMenu(row)) return
  e.preventDefault()
  openMenu(row, e.clientX, e.clientY)
}

// строка была выбрана до этого щелчка: перехват при space-pick выбирает строку раньше обработчика щелчка
let wasSelected = false
function onRowCapture(row: Row) {
  wasSelected = isSelected(row)
  if (props.spacePick) selected.value = keyOf(row)
}

function onRowClick(e: MouseEvent, row: Row) {
  // второй щелчок двойного (detail 2) выбор не снимает: двойной щелчок — действие с этой строкой
  // щелчок по кнопке, отметке или ячейке с data-keep-select строку выбирает, но выбор не снимает
  const control = !!(e.target as HTMLElement).closest('button, input, label, .q-checkbox, [data-keep-select]')
  const off = props.deselect && wasSelected && e.detail <= 1 && !control
  selected.value = off ? null : keyOf(row)
  emit('row-click', row)
}

function onKeydown(e: KeyboardEvent) {
  if (props.spacePick && e.key === ' ' && e.target === scrollEl.value) onSpace(e)
  else onArrow(e)
}

// фокус на самой таблице: у кнопок и отметок в ячейках пробел — свой
function onSpace(e: KeyboardEvent) {
  // таблица пробелом не прокручивается
  e.preventDefault()
  const row = props.rows.find(isSelected)
  if (row && !e.repeat) emit('row-click', row)
}

// стрелки — по строкам; выбора нет — первая строка (вниз) или последняя (вверх)
function onArrow(e: KeyboardEvent) {
  if (e.defaultPrevented || e.ctrlKey || e.altKey || e.metaKey || e.shiftKey) return
  if (e.key !== 'ArrowDown' && e.key !== 'ArrowUp') return
  // поле ввода в ячейке: стрелки — его; у отметки (checkbox) стрелки — по строкам
  if ((e.target as HTMLElement).closest('input:not([type=checkbox]), textarea, select, [contenteditable]')) return
  // страница списком не прокручивается: прокрутка идёт за выбором
  e.preventDefault()
  const down = e.key === 'ArrowDown'
  const last = props.rows.length - 1
  const at = props.rows.findIndex(isSelected)
  const next = at < 0 ? (down ? 0 : last) : Math.max(0, Math.min(last, at + (down ? 1 : -1)))
  // фокус — с отметки в ячейке на таблицу: пробел относится к выделенной строке
  scrollEl.value?.focus({ preventScroll: true })
  void selectRow(next)
}

async function selectRow(index: number) {
  const row = props.rows[index]
  if (!row) return
  selected.value = keyOf(row)
  await nextTick()
  const box = scrollEl.value
  const el = box?.querySelector<HTMLElement>('.data-table__row--selected')
  // строки нет в DOM — прокручивает виртуальный список
  if (!box || !el) {
    virtualScroll.value?.scrollTo(index, 'center')
    return
  }
  const head = box.querySelector('.data-table__head')?.getBoundingClientRect()
  const rect = el.getBoundingClientRect()
  const top = head ? head.bottom : box.getBoundingClientRect().top
  const bottom = box.getBoundingClientRect().top + box.clientHeight
  if (rect.top < top) box.scrollTop -= top - rect.top
  else if (rect.bottom > bottom) box.scrollTop += rect.bottom - bottom
}

/** Поставить фокус в таблицу; ничего не выбрано — выбирается первая строка. */
function focus() {
  scrollEl.value?.focus()
  if (!props.rows.some(isSelected)) void selectRow(0)
}

defineExpose({ focus })

// на document — раньше обработчиков Escape страницы (window: «назад», правая панель): пока строка выбрана, Escape только
// снимает выбор
function onEscape(e: KeyboardEvent) {
  if (e.key !== 'Escape' || !props.deselect || selected.value === null || e.defaultPrevented) return
  // открыто меню или диалог — Escape их
  if (document.querySelector('.q-dialog, .q-menu, .row-menu')) return
  e.preventDefault()
  selected.value = null
}

document.addEventListener('keydown', onEscape)
onBeforeUnmount(() => document.removeEventListener('keydown', onEscape))

// список перечитан, а выбранной строки в нём нет (её убрал фильтр, её удалили) — выбор снимается: правая панель не
// показывает запись, которой нет в списке
watch(
  () => props.rows,
  (rows) => {
    const key = selected.value
    if (key !== null && !rows.some((row) => keyOf(row) === key)) selected.value = null
  },
)

// выбранная строка могла оказаться за пределами видимой области (выбор пришёл снаружи) — прокручиваем к ней
async function scrollToSelected(key: RowKey | null) {
  if (key === null) return
  const index = props.rows.findIndex((row) => keyOf(row) === key)
  if (index < 0) return
  await nextTick()
  virtualScroll.value?.scrollTo(index)
}
watch(selected, scrollToSelected)
// выбор, заданный до показа таблицы (например, вагон при открытии окна), тоже виден сразу
onMounted(() => scrollToSelected(selected.value))
</script>

<style scoped lang="scss">
.data-table {
  position: relative;
  flex: 0 1 auto;
  min-height: 0;
  overflow: auto;
  border: 0.0625rem solid $zs-border;
  border-radius: 0.3rem;
  background: #fff;
  font-size: 0.8rem;
}

.data-table:focus {
  outline: none;
}

.data-table__inner {
  min-width: fit-content;
}

.data-table__grid {
  display: grid;
}

.data-table__head {
  position: sticky;
  top: 0;
  z-index: 1;
  background: $zs-table-head-bg;
  box-shadow: inset 0 -0.0625rem 0 $zs-table-head-border;
}

.data-table__head-cell {
  display: flex;
  align-items: center;
  gap: 0.3rem;
  color: $zs-table-head-fg;
  font-size: 0.8rem;
  font-weight: 600;
  white-space: nowrap;

  &--sortable {
    cursor: pointer;
    user-select: none;

    // под курсором подсвечиваются значки сортировки
    &:hover .data-table__sort-icon:not(.data-table__sort-icon--active) {
      color: $zs-table-head-icon-hover;
      opacity: 1;
    }
  }
}

.data-table__sort-icon {
  color: $zs-table-head-icon;
  opacity: 0.5;

  &--active {
    color: $zs-table-head-icon-active;
    opacity: 1;
  }
}

.data-table__row {
  position: relative;
  cursor: pointer;

  // три точки меню строки: поверх конца строки, полупрозрачные; ярче под курсором строки и самих точек
  &:hover .data-table__menu-btn {
    opacity: 0.8;
  }

  &:hover {
    background: $zs-row-hover-bg;
  }

  &--selected,
  &--selected:hover {
    background: $zs-row-selected-bg;
    box-shadow: inset 0.1rem 0 0 $zs-row-selected-bar;
  }
}

.data-table__menu-btn {
  position: absolute;
  top: 0.3rem;
  right: 0.3rem;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 1.6rem;
  height: 1.6rem;
  border: 0;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.7);
  color: $zs-text-muted;
  opacity: 0.4;
  cursor: pointer;

  &:hover,
  &:focus-visible {
    background: #fff;
    opacity: 1;
    outline: none;
  }
}

// у последней колонки таблицы с меню строки — место под три точки: ширина кнопки меню и её отступ от края
.data-table--menu-gap {
  padding-right: 2.2rem;
}

.data-table__cell {
  min-width: 0;
  border-bottom: 0.0625rem solid $zs-border-row;
}

.data-table__row--muted .data-table__cell {
  opacity: 0.55;
}

.data-table__row--struck .data-table__cell {
  text-decoration: line-through;
}

.data-table__foot {
  position: sticky;
  bottom: 0;
  z-index: 1;
  background: $zs-bg-header;
  box-shadow: inset 0 0.0625rem 0 $zs-border;
  font-weight: 600;
}

.data-table__footer {
  border-top: 0.0625rem solid $zs-border;
}

.data-table__empty {
  text-align: center;
}

.data-table--align-left {
  justify-content: flex-start;
  text-align: left;
}

.data-table--align-center {
  justify-content: center;
  text-align: center;
}

.data-table--align-right {
  justify-content: flex-end;
  text-align: right;
}
</style>
