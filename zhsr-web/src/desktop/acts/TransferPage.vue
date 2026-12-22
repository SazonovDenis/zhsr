<template>
  <DesktopFrame :back="back">
    <template #header>
      <h1 class="desktop-frame__title">
        {{ view?.title.head
        }}<template v-if="view?.title.kinds"
          >:
          <span class="transfer__kinds"
            >{{ view.title.kinds[0] }} <q-icon name="arrow_forward" /> {{ view.title.kinds[1] }}</span
          ></template
        >
      </h1>
    </template>

    <TransferView :id="id" ref="view" :params="route.query" @back="back" />
  </DesktopFrame>
</template>

<script setup lang="ts">
import { useTemplateRef } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import DesktopFrame from '../frame/DesktopFrame.vue'
import TransferView from './TransferView.vue'

/**
 * Страница передачи вагонов (Ф-АКТ-02): заголовок и возврат к списку актов; содержимое — TransferView. Маршрут
 * acts/new — оформление, отметка и исправление плана (параметры — в запросе), acts/:id — акт из списка.
 */
const route = useRoute()
const router = useRouter()

// маршрут при уходе со страницы меняется раньше, чем она закрывается: акт — с которым она открыта
const id = route.params.id ? Number(route.params.id) : null
const view = useTemplateRef<InstanceType<typeof TransferView>>('view')

const back = () => void router.push({ name: 'acts' })
</script>

<style scoped lang="scss">
// стрелка в заголовке — по центру высоты строки, а не на базовой линии
.transfer__kinds {
  display: inline-flex;
  align-items: center;
  gap: 0.3em;
}
</style>
