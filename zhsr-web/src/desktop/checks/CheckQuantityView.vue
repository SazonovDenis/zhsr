<template>
  <!-- обёртки по умолчанию не влияют на раскладку (display: contents); columns — карточка слева, позиции справа,
       над каждой подзаголовок -->
  <div class="quantity-view" :class="{ 'quantity-view--columns': columns }">
    <div class="quantity-view__col quantity-view__col--card">
      <GroupTitle v-if="columns">{{ t('Опись') }}</GroupTitle>
      <div class="quantity-view__card">
        <SidePanelFields>
          <!-- в две колонки заголовка с шаблоном и датой нет — они первыми полями -->
          <template v-if="columns">
            <span>{{ t('Шаблон описи') }}</span>
            <span>{{ textOf(detail.checkListTemplate) }}</span>
            <span>{{ t('Дата') }}</span>
            <span>{{ formatDateTime(detail.createdDt) }}</span>
          </template>
          <span>{{ t('Вагон') }}</span>
          <span>
            <!-- номер ссылкой: список вагонов с поиском по этому номеру -->
            <template v-if="detail.wagon">
              <SoftRouteLink
                text="{number}"
                :params="{ number: detail.wagon.number }"
                :to="{ name: 'wagons', query: { number: detail.wagon.number } }"
              />
              •
              {{ dictManager.getValue('WagonType', detail.wagon.wagonType) }}
            </template>
          </span>
          <span>{{ t('Маршрут рейса') }}</span>
          <span>{{ detail.tripRoute ? tripRouteRefDatedText(detail.tripRoute) : '—' }}</span>
          <span>{{ t('Составил') }}</span>
          <span><UserName :user="detail.createdByUsr" /></span>
          <!-- опись, обнулившая имущество при передаче без имущества: вместо нарушений и заявки — пояснение; «при
               передаче» — переход в акты передачи этого вагона за день описи -->
          <span v-if="detail.transferAct !== null" class="quantity-view__note">
            <i18n-t keypath="Обнуление остатков {link} без имущества" tag="span" scope="global">
              <template #link>
                <SoftRouteLink v-if="actsLink" text="при передаче" :to="actsLink" />
                <template v-else>{{ t('при передаче') }}</template>
              </template>
            </i18n-t>
          </span>
          <template v-else>
            <!-- подпись — по центру строки с кнопкой фильтра -->
            <span class="self-center">{{ t('Нарушений') }}</span>
            <!-- «Показать только нарушения» — в списке только позиции, которых не хватает, и сколько не хватает -->
            <span class="quantity-view__violations">
              <!-- нарушений нет — «нет» и без кнопки -->
              <span v-if="detail.violationCount > 0" class="quantity-view__bad-text">{{ detail.violationCount }}</span>
              <template v-else>{{ t('нет') }}</template>
              <CbButton v-if="detail.violationCount > 0" v-model="filter" :values="filterChoices" />
            </span>
            <span>{{ t('Заявка по недостаче') }}</span>
            <span>
              <SoftRouteLink
                v-if="detail.repairRequest"
                text="{number}"
                :params="{ number: detail.repairRequest.number }"
                :to="{
                  name: 'requests',
                  query: { request: String(detail.repairRequest.id), number: detail.repairRequest.number },
                }"
              />
              <template v-else>—</template>
            </span>
          </template>
        </SidePanelFields>

        <!-- между полями и позициями — действия владельца, например «Внести изменения» -->
        <slot />
      </div>
    </div>

    <div class="quantity-view__col quantity-view__col--items">
      <GroupTitle v-if="columns">{{ t('Имущество') }}</GroupTitle>
      <div class="quantity-view__items" :class="columns ? 'q-mt-none' : 'q-mt-md'">
        <div class="quantity-view__line quantity-view__head" :class="{ 'quantity-view__line--short': shortColumn }">
          <span>{{ t('Позиция') }}</span>
          <span>{{ t('Требуется') }}</span>
          <span>{{ t('Фактически') }}</span>
          <span v-if="shortColumn">{{ t('Не хватает') }}</span>
        </div>
        <template v-for="{ item, depth } in rows" :key="item.id">
          <div
            v-if="item.valueKind === null"
            class="quantity-view__section q-pt-sm"
            :style="{ paddingLeft: `${depth}rem` }"
          >
            {{ textOf(item) }}
          </div>
          <div v-else-if="valueOf(item.id)" class="quantity-view__pos q-py-xs" :style="{ paddingLeft: `${depth}rem` }">
            <div
              class="quantity-view__line quantity-view__line--plain"
              :class="{ 'quantity-view__line--short': shortColumn }"
            >
              <!-- нарушение — красное название, без нарушения по нормативу — зелёное -->
              <span :class="toneClass(valueOf(item.id)!)"
                >{{ textOf(item) }}<template v-if="item.unit">, {{ item.unit }}</template></span
              >
              <span>{{ numText(valueOf(item.id)!.numMin) || '—' }}</span>
              <span>{{ numText(valueOf(item.id)!.valueNumber) }}</span>
              <!-- хватает — «по норме»; требуемое не задано — пусто -->
              <span v-if="shortColumn" :class="{ 'quantity-view__bad-text': shortage(valueOf(item.id)!) > 0 }">
                {{ shortageText(valueOf(item.id)!) }}
              </span>
            </div>
            <!-- текст — v-text: переносы строк примечания видны (pre-wrap), а отступы разметки — нет -->
            <div
              v-if="valueOf(item.id)!.comment"
              class="quantity-view__comment q-mt-xs"
              v-text="valueOf(item.id)!.comment"
            />
            <PhotoStrip
              v-if="valueOf(item.id)!.photos.length > 0"
              :photos="photosOf(valueOf(item.id)!)"
              small
              class="q-mt-xs"
            />
          </div>
        </template>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'

import UserName from '@/shared/components/UserName.vue'
import type { CheckListDetail, CheckListValue } from '@/api/checks'
import { checkPhotoUrl } from '@/api/checks'
import type { RequestPhoto } from '@/api/requests'
import { t } from '@/boot/i18n'
import { numText, textOf } from '@/shared/checks/texts'
import { treeRows, treeRowsWhere } from '@/shared/checks/tree'
import { valueTone } from '@/shared/checks/valueView'
import type { ChoiceId, ChoiceItem } from '@/shared/components/choice/choice'
import CbButton from '@/shared/components/choice/CbButton.vue'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import SoftRouteLink from '@/shared/components/form/SoftRouteLink.vue'
import { dictManager } from '@/shared/dict/DictManager'
import { formatDateTime } from '@/shared/format'
import { date } from 'quasar'
import PhotoStrip from '@/shared/requests/PhotoStrip.vue'
import { tripRouteRefDatedText } from '@/shared/trips/tripRefText'
import SidePanelFields from '../frame/SidePanelFields.vue'

/**
 * Чек-лист с количествами — опись (Ф-ЧЕК-04): поля — вагон, рейс, составил, нарушения, заявка; позиции по разделам — требуемое и
 * фактическое количество, примечание, фото. «Недостача» у числа нарушений оставляет в списке только позиции, которых
 * меньше требуемого, и показывает, сколько не хватает. Справочник WagonType и текущего пользователя загружает владелец.
 * columns — в две колонки: слева поля описи (карточка, подзаголовок «Опись»), справа позиции (подзаголовок
 * «Имущество»); первые поля карточки — шаблон описи и дата; карточка и позиции прокручиваются по
 * отдельности, владелец даёт высоту (flex-контейнер столбиком). shortageAlways — колонка «Не хватает» видна
 * всегда, не только при фильтре недостачи; у позиции без недостачи в ней «по норме».
 */
const props = defineProps<{ detail: CheckListDetail; columns?: boolean; shortageAlways?: boolean }>()

const SHORT = 'short'

// фильтр списка: [SHORT] — только недостача; сбрасывается при смене описи
const filter = ref<ChoiceId[]>([])
watch(
  () => props.detail.id,
  () => (filter.value = []),
)
const shortOnly = computed(() => filter.value.includes(SHORT))
// колонка «Не хватает»: всегда (shortageAlways) или при фильтре недостачи
const shortColumn = computed(() => props.shortageAlways || shortOnly.value)

const values = computed(() => new Map(props.detail.values.map((v) => [v.checkListTemplateItem, v])))

/** Акты передачи вагона описи за день описи — переход из «при передаче»; вагона нет — null. */
const actsLink = computed(() => {
  const d = props.detail
  if (!d.wagon) return null
  const day = date.formatDate(d.createdDt, 'YYYY-MM-DD')
  return { name: 'acts', query: { query: d.wagon.number, from: day, to: day } }
})

/** Сколько не хватает до требуемого; 0 — хватает или требуемое не задано. */
function shortage(v: CheckListValue): number {
  return v.numMin !== null && v.valueNumber !== null && v.valueNumber < v.numMin ? v.numMin - v.valueNumber : 0
}

/** «Не хватает»: сколько не хватает; хватает — «по норме»; требуемое не задано — пусто. */
function shortageText(v: CheckListValue): string {
  if (v.numMin === null) return ''
  const n = shortage(v)
  return n > 0 ? numText(n) : t('по норме')
}

function valueOf(item: number): CheckListValue | undefined {
  return values.value.get(item)
}

const filterChoices: ChoiceItem[] = [{ id: SHORT, text: 'Показать только нарушения' }]

const rows = computed(() => {
  const all = treeRows(props.detail.items)
  if (!shortOnly.value) return all
  return treeRowsWhere(all, (item) => {
    const v = item.valueKind === null ? undefined : valueOf(item.id)
    return v !== undefined && shortage(v) > 0
  })
})

function toneClass(v: CheckListValue): string {
  const tone = valueTone(v.violation, v.checkListItemNorm, v.valueNumber !== null)
  return tone ? `quantity-view__name--${tone}` : ''
}

function photosOf(v: CheckListValue): RequestPhoto[] {
  return v.photos.map((p) => ({ id: String(p), url: checkPhotoUrl(p) }))
}
</script>

<style scoped lang="scss">
.quantity-view,
.quantity-view__col,
.quantity-view__card {
  display: contents;
}

.quantity-view--columns {
  display: flex;
  align-items: flex-start;
  gap: 1rem;

  // на всю высоту владельца: прокручиваются карточка и позиции по отдельности, а не страница
  flex: 1;
  min-height: 0;

  // колонка: подзаголовок и рамка под ним
  > .quantity-view__col {
    display: flex;
    flex-direction: column;
    gap: 0.5rem;
    min-width: 0;
    max-height: 100%;
  }

  // карточка и позиции растут вместе с окном в отношении 2 : 3; карточка не уже 24rem
  > .quantity-view__col--card {
    flex: 2 1 0;
    min-width: 24rem;
  }

  > .quantity-view__col--items {
    flex: 3 1 0;
    align-self: stretch;
  }

  .quantity-view__card {
    display: flex;
    flex-direction: column;
    gap: 1rem;
    min-height: 0;
    padding: 1rem;
    overflow-y: auto;
  }

  // позиции: сверху без отступа — заголовки колонок прилипают к самому краю рамки и сами дают отступ
  .quantity-view__items {
    flex: 1;
    min-height: 0;
    padding: 0 1rem 1rem;
    overflow-y: auto;
  }

  // карточка и позиции — в рамках, как группы в редакторе маршрута (RouteEditPage)
  .quantity-view__card,
  .quantity-view__items {
    border: 0.0625rem solid $zs-border;
    border-radius: 0.3rem;
    background: $zs-bg-panel;
  }

  // заголовки колонок при прокрутке позиций остаются наверху
  .quantity-view__head {
    position: sticky;
    top: 0;
    z-index: 1;
    padding-top: 1rem;
    background: $zs-bg-panel;
  }
}

// пояснение вместо нарушений и заявки — на обе колонки полей
.quantity-view__note {
  grid-column: 1 / -1;
}

.quantity-view__violations {
  display: flex;
  // число и кнопка — в одной строке
  flex-wrap: nowrap;
  align-items: center;
  gap: 0.5rem;
}

.quantity-view__items {
  display: flex;
  flex-direction: column;
  font-size: 0.8rem;
}

.quantity-view__section {
  font-weight: 600;
}

.quantity-view__head {
  color: $zs-text-muted;
}

.quantity-view__line {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 5rem 5rem;
  gap: 0.5rem;
  border-bottom: 0.0625rem solid $zs-border-row;

  > :not(:first-child) {
    text-align: right;
  }

  // строка позиции: линия снизу — у всей позиции с примечанием и фото
  &--plain {
    border-bottom: 0;
  }

  // недостача: ещё колонка — сколько не хватает
  &--short {
    grid-template-columns: minmax(0, 1fr) 5rem 5rem 5rem;
  }
}

.quantity-view__pos {
  border-bottom: 0.0625rem solid $zs-border-row;
}

.quantity-view__comment {
  white-space: pre-wrap;
}

.quantity-view__name--bad {
  color: $zs-error-fg;
}

.quantity-view__name--ok {
  color: $zs-ok-fg;
}

.quantity-view__bad-text {
  color: $zs-error-fg;
  font-weight: 600;
}
</style>
