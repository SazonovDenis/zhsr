<template>
  <FormDialog
    v-model:show="show"
    min-height="sm"
    :title="tripRoute === null ? 'Возврат рейса' : 'Возврат маршрута рейса'"
    :ok-text="tripRoute === null ? 'Вернуть рейс' : 'Вернуть маршрут'"
    :running="running"
    :error="error"
    @ok="save"
  >
    <template v-if="preview && preview.problems.length > 0" #warnings>
      <WagonProblemList :rows="preview.problems" title="После возврата будут проблемы:" strip />
    </template>

    <div>
      {{
        tripRoute === null
          ? t('Рейс {trip} снова перейдёт в статус «План».', { trip: tripName })
          : t('Маршрут {trip} снова перейдёт в статус «План».', { trip: tripName })
      }}
    </div>

    <template v-if="preview">
      <div v-if="filled.length === 0" class="q-mt-md">{{ t('Планов, отменённых вместе с маршрутом, нет') }}</div>
      <template v-for="r in filled" :key="r.tripRoute.id">
        <div v-if="r.returned > 0" class="q-mt-md">
          <div class="trip-restore__title">
            {{ t('Вернутся планы маршрута {number}:', { number: r.tripRoute.routeNumber }) }}
          </div>
          <ul v-if="r.changes.length > 0" class="q-my-xs q-pl-lg">
            <li v-for="c in r.changes" :key="changeKey(c.change)">
              <ChangeTitle :change="c.change" />{{ ' • ' + formatDateTime(c.change.dt) }}
              <div v-for="(w, i) in c.warnings" :key="i" class="trip-restore__warning">
                <PhraseView :phrase="msgPhrase(w)" />
              </div>
            </li>
          </ul>
          <template v-if="r.responsibles.length > 0">
            <div class="q-mt-sm">{{ t('Ответственные за вагоны') }}</div>
            <ul class="q-my-xs q-pl-lg">
              <li v-for="p in r.responsibles" :key="p.plan.id">
                {{ responsiblePlanText(p.plan) }}
                <div v-if="p.dropped.length > 0" class="trip-restore__warning">
                  {{ t('уже нельзя назначить: {names}', { names: p.dropped.map((u) => u.name).join(', ') }) }}
                </div>
              </li>
            </ul>
          </template>
        </div>

        <InfoPanel v-if="r.refused > 0" kind="warning" class="q-mt-md">
          <div class="trip-restore__title">
            {{ t('Не вернутся планы маршрута {number}:', { number: r.tripRoute.routeNumber }) }}
          </div>
          <ul class="q-my-xs q-pl-lg">
            <li v-for="c in r.refusedChanges" :key="changeKey(c.change)">
              <ChangeTitle :change="c.change" />{{ ' • ' + formatDateTime(c.change.dt) }}
              <div><PhraseView :phrase="msgPhrase(c.blocker!)" /></div>
            </li>
            <li v-for="p in r.refusedResponsibles" :key="`r${p.plan.id}`">
              {{ responsiblePlanText(p.plan) }}
              <div><PhraseView :phrase="msgPhrase(p.blocker!)" /></div>
            </li>
          </ul>
        </InfoPanel>
      </template>
    </template>
  </FormDialog>
</template>

<script setup lang="ts">
import { computed, ref, shallowRef } from 'vue'

import type { TripRestorePreview } from '@/api/trips'
import { previewTripRestore, previewTripRouteRestore, restoreTrip, restoreTripRoute } from '@/api/trips'
import { t } from '@/boot/i18n'
import { provideBusy } from '@/shared/busy'
import FormDialog from '@/shared/components/dialog/FormDialog.vue'
import InfoPanel from '@/shared/components/InfoPanel.vue'
import { dictManager } from '@/shared/dict/DictManager'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import { formatDateTime } from '@/shared/format'
import ChangeTitle from '@/shared/trains/ChangeTitle.vue'
import { msgPhrase } from '@/shared/trains/msgPhrase'
import PhraseView from '@/shared/trains/PhraseView.vue'
import { changeKey } from '@/shared/trains/trainJournal'
import WagonProblemList from '@/shared/trains/WagonProblemList.vue'
import { responsiblePlanText } from './responsiblePlanText'

/**
 * Подтверждение возврата отменённого рейса или одного его маршрута (задан tripRoute, Ф-РЕЙ-05): какие планы состава и
 * ответственных вернутся, какие нет и почему, и проблемы планов вагонов после возврата. Проверяет сервер. Пока перечень
 * не загружен, возврата нет: основная кнопка загружает его снова. Возврат отклонён — перечень загружается заново,
 * ошибка остаётся. Открывается через openDialog, результат — true.
 */
const props = withDefaults(defineProps<{ tripId: number; tripRoute?: number | null; tripName: string }>(), {
  tripRoute: null,
})

const show = defineModel<boolean>('show', { default: false })
const emit = defineEmits<{ done: [restored: boolean] }>()

const busy = provideBusy()
const running = ref(false)
const error = ref<ShownError | null>(null)

/** Что вернётся; null — не загружено. */
const preview = shallowRef<TripRestorePreview | null>(null)

/** Маршруты рейса, у которых есть отменённые планы: что вернётся и что нет. */
const filled = computed(() =>
  (preview.value?.tripRoutes ?? [])
    .map((r) => {
      const changes = r.changes.filter((c) => !c.blocker)
      const responsibles = r.responsibles.filter((p) => !p.blocker)
      const refusedChanges = r.changes.filter((c) => c.blocker)
      const refusedResponsibles = r.responsibles.filter((p) => p.blocker)
      return {
        tripRoute: r.tripRoute,
        changes,
        responsibles,
        returned: changes.length + responsibles.length,
        refusedChanges,
        refusedResponsibles,
        refused: refusedChanges.length + refusedResponsibles.length,
      }
    })
    .filter((r) => r.returned + r.refused > 0),
)

async function load() {
  error.value = null
  preview.value = null
  try {
    preview.value = await busy.run(async () => {
      const [res] = await Promise.all([
        props.tripRoute === null ? previewTripRestore(props.tripId) : previewTripRouteRestore(props.tripRoute),
        dictManager.prepareDicts('Station', 'Depot', 'Yard', 'LocationKind'),
      ])
      return res
    })
  } catch (e) {
    error.value = shownError(e)
  }
}
void load()

async function save() {
  if (busy.active.value) return
  if (!preview.value) {
    await load()
    return
  }
  error.value = null
  running.value = true
  const body = {
    changes: filled.value.flatMap((r) => r.changes.map((c) => c.change.id)),
    responsibles: filled.value.flatMap((r) => r.responsibles.map((p) => p.plan.id)),
  }
  try {
    if (props.tripRoute === null) await restoreTrip(props.tripId, body)
    else await restoreTripRoute(props.tripRoute, body)
    emit('done', true)
  } catch (e) {
    const refused = shownError(e)
    await load()
    error.value = refused
  } finally {
    running.value = false
  }
}
</script>

<style scoped lang="scss">
.trip-restore__title {
  font-weight: 600;
}

.trip-restore__warning {
  color: $zs-text-muted;
}
</style>
