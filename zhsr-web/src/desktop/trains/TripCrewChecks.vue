<template>
  <div v-if="items.length" class="column q-gutter-y-sm">
    <GroupTitle>{{ t('Проверки бригады') }}</GroupTitle>
    <div v-for="item in items" :key="item.code">
      <ReadinessChip
        :level="item.names.length ? ReadinessLevel.PROBLEM : ReadinessLevel.OK"
        :icon="item.icon"
        :svg="item.svg"
      >
        {{ item.names.length ? t(item.notDone, { n: item.names.length }) : t(item.done) }}
      </ReadinessChip>
      <span v-if="item.names.length" class="trip-crew-checks__line q-ml-xs">{{ item.names.join(', ') }}</span>
      <SoftLink :text="t('Просмотреть')" class="q-ml-xs" @click="open(item.code)" />
      <span v-if="item.dt" class="trip-crew-checks__line q-ml-xs">
        {{ t('от {date}', { date: formatDateTime(item.dt) }) }}
      </span>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useRouter } from 'vue-router'

import { CheckTemplateCode } from '@/api/checks'
import { t } from '@/boot/i18n'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import SoftLink from '@/shared/components/form/SoftLink.vue'
import ReadinessChip from '@/shared/components/ReadinessChip.vue'
import { ReadinessLevel } from '@/shared/constants/ReadinessLevel'
import type { IconName } from '@/shared/icons/icons'
import { ReadinessSvg } from '@/shared/trips/readinessIcons'
import { formatDateTime } from '@/shared/format'

/**
 * Проверки бригады для всего рейса — в панели рейса и в панели экрана поезда при выбранном рейсе: у каждой пометки шаблона (медосмотр,
 * инструктаж) плашка «пройден» или «не пройден: N» с ФИО членов бригады без проверки и ссылка «Просмотреть» - список
 * проверок этого вида по этому рейсу. Бригады нет — блока нет.
 */
const props = defineProps<{
  tripId: number
  crewNotChecked: Record<string, string[]>
  /** время последнего чек-листа по пометке, ISO */
  crewCheckedDt: Record<string, string>
}>()
const router = useRouter()

const CHECKS: {
  code: string
  notDone: string
  done: string
  icon?: string
  svg?: IconName
}[] = [
  {
    code: CheckTemplateCode.MEDICAL,
    notDone: 'Медосмотр не пройден: {n}',
    done: 'Медосмотр пройден',
    svg: ReadinessSvg.MEDICAL,
  },
  {
    code: CheckTemplateCode.BRIEFING,
    notDone: 'Инструктаж не пройден: {n}',
    done: 'Инструктаж пройден',
    icon: 'record_voice_over',
  },
]

const items = computed(() =>
  CHECKS.flatMap((c) => {
    const names = props.crewNotChecked[c.code]
    const dt = props.crewCheckedDt[c.code]
    return names ? [{ ...c, names, dt }] : []
  }),
)

// список проверок этого вида по рейсу, без периода
function open(code: string) {
  void router.push({ name: 'checks', query: { trip: String(props.tripId), code } })
}
</script>

<style scoped lang="scss">
.trip-crew-checks__line {
  color: $zs-text-muted;
  font-size: 0.8rem;
}
</style>
