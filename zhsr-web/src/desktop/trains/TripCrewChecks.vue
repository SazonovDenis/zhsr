<template>
  <div v-if="items.length" class="trip-crew-checks">
    <GroupTitle>
      <span>{{ t('Проверки бригады') }}</span>
      <SoftLink text="Просмотреть" @click="openAll" />
    </GroupTitle>
    <!-- члены бригады одним списком, после ФИО — ссылки проверок: была — «Медосмотр» («Инструктаж») — просмотр
         последнего чек-листа; не было — «Провести …» — новая проверка с рейсом и сотрудником -->
    <div class="trip-crew-checks__list">
      <template v-for="m in members" :key="m.usr.id">
        <UserName :user="m.usr" />
        <span class="row q-gutter-x-md">
          <SoftLink
            v-for="item in items"
            :key="item.code"
            :text="m.checkLists[item.code] ? item.view : item.create"
            :disabled="!m.checkLists[item.code] && !!createReason(item.code)"
            :title="(!m.checkLists[item.code] && createReason(item.code)) || undefined"
            @click="openCheck(item.code, m.usr.id, m.checkLists[item.code])"
          />
        </span>
      </template>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useRouter } from 'vue-router'

import { CheckObject, CheckTemplateCode } from '@/api/checks'
import type { CrewMember } from '@/api/trips'
import { t } from '@/boot/i18n'
import { checkReason } from '@/shared/checks/rights'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import SoftLink from '@/shared/components/form/SoftLink.vue'
import UserName from '@/shared/components/UserName.vue'
import { CrewDuty, TripStatus } from '@/shared/constants/systemDicts'
import { dictManager } from '@/shared/dict/DictManager'
import { crewCheckCodes } from '@/shared/trips/crewCheckCodes'
import { currentUser } from '@/shared/user'

/**
 * Проверки бригады для всего рейса — в панели рейса. У заголовка «Просмотреть» — список всех проверок рейса. Ниже —
 * члены бригады (ЛНП, ПЭМ, проводники) одним списком, после ФИО — ссылки по каждой пометке шаблона (медосмотр,
 * инструктаж): «Медосмотр» («Инструктаж») — просмотр последнего чек-листа, не было — «Провести …» — новая проверка (только
 * в рейсе в статусе «План» и «Выполняется»).
 * Бригады нет — блока нет. Медик видит только медосмотр, инструктор — только инструктаж (crewCheckCodes).
 */
const props = defineProps<{
  tripId: number
  /** проверки бригады по пометке шаблона (пометки нет — бригады нет) */
  crewNotChecked: Record<string, string[]>
  /** бригада рейса */
  crew: CrewMember[]
  /** статус рейса — константы TripStatus */
  tripStatusType: number
}>()
const router = useRouter()

/** Ссылка члена бригады по пометке: проверка была — просмотр (view), не было — проведение (create). */
const CHECKS = [
  { code: CheckTemplateCode.MEDICAL, view: 'Медосмотр', create: 'Провести медосмотр' },
  { code: CheckTemplateCode.BRIEFING, view: 'Инструктаж', create: 'Провести инструктаж' },
]

const items = computed(() =>
  CHECKS.filter((c) => crewCheckCodes(currentUser.value).codes.includes(c.code) && props.crewNotChecked[c.code]),
)

// члены бригады: ЛНП, ПЭМ, затем проводники; сотрудник с несколькими должностями — один раз
const DUTY_ORDER: number[] = [CrewDuty.LNP, CrewDuty.PEM, CrewDuty.CONDUCTOR]
const members = computed(() =>
  [...props.crew]
    .sort((a, b) => DUTY_ORDER.indexOf(a.crewDutyType) - DUTY_ORDER.indexOf(b.crewDutyType))
    .filter((m, i, all) => all.findIndex((o) => o.usr.id === m.usr.id) === i),
)

/** Почему не провести проверку члена бригады: нет прав или рейс не в статусе «План» и «Выполняется»; пусто — можно. */
function createReason(code: string): string {
  const reason = checkReason(CheckObject.USR, code)
  if (reason) return reason
  if (props.tripStatusType === TripStatus.PLANNED || props.tripStatusType === TripStatus.IN_PROGRESS) return ''
  return t('Недоступно в статусе «{status}»', { status: dictManager.getValue('TripState', props.tripStatusType) })
}

// все проверки рейса, без периода
function openAll() {
  void router.push({ name: 'checks', query: { trip: String(props.tripId) } })
}

/**
 * Проверка члена бригады: есть чек-лист — список проверок с выделенным чек-листом (фильтры — его чек-лист, сотрудник и
 * день); нет — новая проверка.
 */
function openCheck(code: string, usr: number, checkList: number | undefined) {
  if (checkList) void router.push({ name: 'checks', query: { check: String(checkList) } })
  else void router.push({ name: 'check-new', query: { code, trip: String(props.tripId), usr: String(usr) } })
}
</script>

<style scoped lang="scss">
// промежуток между подписью и списком — свой, без q-gutter: владелец (панель рейса) задаёт блоку и свой gap, и
// отступы не складываются
.trip-crew-checks {
  display: flex;
  flex-direction: column;
  gap: 0.5rem;
}

// ФИО — каждое своей строкой, ссылки — вровень, с переносом
.trip-crew-checks__list {
  display: grid;
  grid-template-columns: max-content minmax(0, 1fr);
  gap: 0.2rem 1.2rem;
  font-size: 0.8rem;
}
</style>
