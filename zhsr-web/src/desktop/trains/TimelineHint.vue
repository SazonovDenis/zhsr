<template>
  <div>
    <!-- маршрут рейса: номер и название; отправление и прибытие — строками, план и факт — колонками, без линий -->
    <template v-if="hint.trip">
      <div class="text-weight-bold">{{ hint.trip.title }}</div>
      <table class="timeline-hint__table q-mt-xs">
        <thead>
          <tr>
            <th />
            <th class="q-pl-md text-left">{{ t('План') }}</th>
            <th class="q-pl-md text-left">{{ t('Факт') }}</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="(row, i) in hint.trip.rows" :key="i">
            <td><PhraseView :phrase="row.label" /></td>
            <td class="q-pl-md">
              <b>{{ row.plan }}</b>
            </td>
            <td class="q-pl-md">
              <b v-if="row.fact">{{ row.fact }}</b
              ><span v-else class="zs-hint">{{ t('не отмечено') }}</span>
            </td>
          </tr>
        </tbody>
      </table>
    </template>
    <!-- события участка и сам участок -->
    <div v-for="(line, i) in hint.lines" :key="i" :class="{ 'q-mt-xs': i > 0 || !!hint.trip }">
      <PhraseView :phrase="line" />
    </div>
    <!-- где вагон на участке — отдельно, с отступом сверху -->
    <div v-if="hint.stay" :class="hint.trip || hint.lines.length > 0 ? 'q-mt-sm' : ''">
      <PhraseView :phrase="hint.stay" />
    </div>
  </div>
</template>

<script setup lang="ts">
import { t } from '@/boot/i18n'
import PhraseView from '@/shared/trains/PhraseView.vue'
import type { Phrase } from '@/shared/trains/phrase'

/** Подсказка участка таймлайна: маршрут рейса (план и факт отправления и прибытия) и строки — события и участок. */
export interface SegmentHint {
  trip: { title: string; rows: { label: Phrase; plan: string; fact: string | null }[] } | null
  lines: Phrase[]
  /** где вагон на участке, с какого и до какого времени; у нашего маршрута рейса отдельной строкой — null */
  stay: Phrase | null
}

defineProps<{ hint: SegmentHint }>()
</script>

<style scoped lang="scss">
.timeline-hint__table {
  border-collapse: collapse;

  th {
    font-weight: 400;
    color: $zs-text-muted;
  }

  td,
  th {
    padding-top: 0.1rem;
    padding-bottom: 0.1rem;
    vertical-align: top;
  }
}
</style>
