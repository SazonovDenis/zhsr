<template>
  <div class="wagon-details column q-gutter-y-md">
    <div v-if="details.readiness" class="column q-gutter-y-sm">
      <GroupTitle>{{ details.readiness.title }}</GroupTitle>
      <!-- плашка, пояснение и ссылки — одним текстом: пояснение продолжает строку плашки -->
      <div v-for="(block, bi) in blocks" :key="bi" class="column q-gutter-y-xs">
        <div v-for="(e, i) in block.entries" :key="i">
          <ReadinessChip :level="e.level" :icon="e.icon" :svg="e.svg">{{ e.panelTitle ?? e.title }}</ReadinessChip>
          <span v-if="e.lines.length" class="wagon-details__line q-ml-xs">{{ e.lines.join('. ') }}</span>
          <template v-for="(link, li) in e.links" :key="link.text">
            <span v-if="li > 0 && e.linkJoin" class="wagon-details__line">,</span>
            <span v-if="li > 0 && e.linkJoin" class="wagon-details__line q-ml-xs">{{ e.linkJoin }}</span>
            <SoftLink
              :text="link.text"
              :disabled="!!link.disabled"
              :title="link.title || undefined"
              class="q-ml-xs"
              @click="link.run"
            />
            <span v-if="link.suffix" class="wagon-details__line q-ml-xs">{{ link.suffix }}</span>
          </template>
        </div>
        <div v-if="block.nav.length">
          <template v-for="(link, i) in block.nav" :key="i">
            <SoftLink :text="link.text" :title="link.title || undefined" @click="link.run" />
            <span v-if="link.suffix" class="wagon-details__line q-ml-xs q-mr-sm">{{ link.suffix }}</span>
          </template>
        </div>
      </div>
      <div v-if="details.readiness.entries.length === 0">
        <ReadinessChip
          v-for="r in details.readiness.ready"
          :key="r.text"
          :level="ReadinessLevel.OK"
          :icon="r.icon"
          :svg="r.svg"
        >
          {{ r.text }}
        </ReadinessChip>
      </div>
      <div v-for="link in details.readiness.links" :key="link.text">
        <ReadinessChip v-if="link.chip" :level="ReadinessLevel.OK" :svg="ReadinessSvg.CONDUCTORS">
          {{ link.chip }}
        </ReadinessChip>
        <span v-else class="wagon-details__line q-mr-xs">{{ t('Ответственные за вагон') }}</span>
        <SoftLink
          :text="link.text"
          :title="link.title || undefined"
          :class="{ 'q-ml-xs': link.chip }"
          @click="link.run"
        />
      </div>
    </div>

    <div v-if="details.plans.length" class="column q-gutter-y-sm">
      <GroupTitle>{{ t(details.plansTitle) }}</GroupTitle>
      <MomentPlanItem
        v-for="c in details.plans"
        :key="changeKey(c)"
        class="wagon-details__plan"
        :change="c"
        :selected="changeKey(c) === details.selectedPlan"
        :selected-trip="details.selectedTrip"
        with-comment
        @select="emit('select', changeKey(c))"
        @trip="emit('pick-trip', $event)"
      />
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'

import { t } from '@/boot/i18n'
import GroupTitle from '@/shared/components/form/GroupTitle.vue'
import SoftLink from '@/shared/components/form/SoftLink.vue'
import ReadinessChip from '@/shared/components/ReadinessChip.vue'
import { ReadinessLevel } from '@/shared/constants/ReadinessLevel'
import { ReadinessSvg } from '@/shared/trips/readinessIcons'
import { changeKey } from '@/shared/trains/trainJournal'
import MomentPlanItem from './MomentPlanItem.vue'
import type { MomentWagonDetails, ReadinessLink } from './tripMoment'

/**
 * Выделенный вагон состава подробно — в панели экрана поезда. Готовность (при выбранном рейсе): плашка неготовности, в
 * той же строке пояснение и действия мягкими ссылками; неготовностей нет — зелёная плашка «Вагон готов». Под ней планы
 * вагона с основаниями и примечаниями; планов нет — подраздела нет.
 */
const props = defineProps<{ details: MomentWagonDetails }>()

/**
 * Блоки готовности: каждая неготовность — отдельный блок; недостача и опись — один блок вместе со списком описей, по
 * которым сделано заключение.
 */
const blocks = computed(() => {
  const r = props.details.readiness
  if (!r) return []
  const list = [
    ...r.entries.filter((e) => !e.equip).map((e) => ({ entries: [e], nav: [] as ReadinessLink[] })),
    { entries: r.entries.filter((e) => e.equip), nav: r.nav },
  ]
  return list.filter((b) => b.entries.length || b.nav.length)
})
const emit = defineEmits<{ select: [key: string]; 'pick-trip': [id: number] }>()
</script>

<style scoped lang="scss">
.wagon-details__line {
  color: $zs-text-muted;
  font-size: 0.8rem;
}

.wagon-details__plan {
  font-size: 0.8rem;
}
</style>
