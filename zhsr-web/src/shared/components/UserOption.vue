<template>
  <span class="user-option" :class="{ 'user-option--compact': compact }">
    <span class="user-option__main">
      <!-- ФИО и плашка «вы» не переносятся: строка целиком (white-space: nowrap) -->
      <span class="user-option__name"
        >{{ name
        }}<template v-if="me"
          >&nbsp;<InlineBadge>{{ t('вы') }}</InlineBadge></template
        ></span
      >
      <span v-if="!plain && !noDuty" class="user-option__duty" :class="{ 'user-option__match': dutyMatch && !!duty }">
        {{ duty || '—' }}
      </span>
    </span>
    <span
      v-if="!plain && parts.length > 0"
      class="user-option__place"
      :class="{ 'user-option__place--lines': placeLines }"
    >
      <template v-for="(p, i) in parts" :key="i">
        <template v-if="i > 0 && !placeLines">, </template>
        <span :class="{ 'user-option__match': p.match, 'user-option__line': placeLines }">
          <template v-if="p.segments">
            <span v-for="(seg, j) in p.segments" :key="j" :class="{ 'user-option__bold': seg.bold }">{{
              seg.text
            }}</span>
          </template>
          <template v-else>{{ p.text }}</template>
        </span>
      </template>
    </span>
  </span>
</template>

<script setup lang="ts">
import { computed } from 'vue'

import { t } from '@/boot/i18n'
import InlineBadge from './InlineBadge.vue'

/** Часть места сотрудника: текст; match — совпадает с тем, для чего выбирают (жирным). */
export interface UserPlacePart {
  text: string
  match?: boolean
  /** часть из кусков: жирными (только насыщенность, цвет прежний) bold; text тогда не показывается */
  segments?: { text: string; bold?: boolean }[]
}

/**
 * «Список ФИО» — строка выбора сотрудника, одна на всё приложение: в выпадающих списках, окнах и листах выбора на
 * десктопе и телефоне.
 *
 * - Слева: ФИО (me — текущий пользователь: серая инлайн-плашка «вы»), под ФИО — должность или служба (нет — тире).
 * - Справа: где сотрудник — строкой («рейс 002», «депо станции») или частями через запятую («ваг. 12, ваг. 13»).
 * - Совпадения с тем, для чего выбирают, — жирным: dutyMatch — должность, match у части места — эта часть.
 * - placeLines — части места по строкам, а не через запятую.
 * - noDuty — строки должности нет совсем (вместо тире), например в CbUser.
 * - plain — строка не сотрудника («Не назначен»): только текст. compact — для поля с выбранным: строки плотнее, чтобы
 *   уместились в высоту поля.
 *
 *   <UserOption :name="u.name" :me="isMe(u)" duty="Проводник" place="рейс 002" />
 */
const props = withDefaults(
  defineProps<{
    name: string
    me?: boolean
    duty?: string
    dutyMatch?: boolean
    place?: string | UserPlacePart[]
    plain?: boolean
    compact?: boolean
    /** без строки должности под ФИО: должности нет, и тире под ФИО лишнее */
    noDuty?: boolean
    /** части места — каждая отдельной строкой, а не через запятую */
    placeLines?: boolean
  }>(),
  { me: false, duty: '', dutyMatch: false, place: '', plain: false, compact: false, noDuty: false, placeLines: false },
)

const parts = computed<UserPlacePart[]>(() =>
  typeof props.place === 'string' ? (props.place ? [{ text: props.place }] : []) : props.place,
)
</script>

<style scoped lang="scss">
.user-option {
  display: flex;
  flex: 1;
  align-items: flex-start;
  gap: 0.5rem;
  // во всю ширину строки и там, где родитель — не flex: расположение прижато к правому краю
  width: 100%;
  min-width: 0;
}

.user-option__main {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-width: 0;
}

// ФИО не разрывается переносом
.user-option__name {
  white-space: nowrap;
}

.user-option__duty {
  color: $zs-text-muted;
  font-size: 0.8rem;
}

.user-option__place {
  flex: none;
  max-width: 50%;
  color: $zs-text-muted;
  font-size: 0.8rem;
  text-align: right;
}

.user-option__line {
  display: block;
  white-space: nowrap;
}

// части по строкам: строка не переносится, ширину колонке не ограничивают
.user-option__place--lines {
  max-width: none;
}

// части по строкам: роли слева не сжимаются и не переносятся, список расширяется под обе колонки
.user-option:has(.user-option__place--lines) {
  gap: 1.5rem;

  .user-option__main {
    flex: 1 0 auto;
  }

  .user-option__duty {
    white-space: nowrap;
  }
}

.user-option__bold {
  font-weight: 700;
}

.user-option__match {
  color: $zs-text;
  font-weight: 700;
}

// поле с выбранным: строки плотнее, чтобы уместились в высоту поля
.user-option--compact {
  align-items: center;

  .user-option__duty {
    overflow: hidden;
    white-space: nowrap;
    text-overflow: ellipsis;
    line-height: 1.1;
  }

  .user-option__place {
    font-size: 0.7rem;
    white-space: nowrap;
  }
}
</style>
