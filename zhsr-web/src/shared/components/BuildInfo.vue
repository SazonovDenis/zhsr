<template>
  <div class="build-info" :title="details">
    <div>{{ t('Сервер') }}: {{ backendBrief }}</div>
    <div>{{ t('Клиент') }}: {{ brief(frontendBuild) }}</div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, shallowRef } from 'vue'

import type { BuildInfo } from '@/api/buildInfo'
import { t } from '@/boot/i18n'
import { backendBuild, frontendBuild } from '@/shared/buildInfo'
import { formatDateTime } from '@/shared/format'

/**
 * Две метки сборки — сервера и клиента: id коммита и время сборки. Полные сведения (ветка, время коммита) — во
 * всплывающей подсказке. Сведения о сервере читаются при показе: пока не прочитались — «...», не прочитались вовсе —
 * «недоступен» (ошибку осознанно не показываем: метка справочная). Цвет — от родителя.
 */

type Build = Pick<BuildInfo, 'branch' | 'buildDate' | 'commitId' | 'commitDate'>

const backend = shallowRef<BuildInfo | null>(null)
const backendError = ref(false)

onMounted(async () => {
  try {
    backend.value = await backendBuild()
  } catch (e) {
    console.error(e)
    backendError.value = true
  }
})

function brief(info: Build): string {
  return `${info.commitId} ${formatDateTime(info.buildDate)}`
}

const backendBrief = computed(() => {
  if (backend.value) return brief(backend.value)
  return backendError.value ? t('недоступен') : '...'
})

function full(title: string, info: Build): string {
  return (
    `${title}: ${info.branch} ${info.commitId}\n` +
    `  ${t('сборка')}: ${formatDateTime(info.buildDate)}\n` +
    `  ${t('коммит')}: ${formatDateTime(info.commitDate)}`
  )
}

const details = computed(() =>
  [backend.value ? full(t('Сервер'), backend.value) : null, full(t('Клиент'), frontendBuild)]
    .filter((s) => s !== null)
    .join('\n'),
)
</script>

<style scoped lang="scss">
.build-info {
  font-size: 0.7rem;
  line-height: 1.3;
  white-space: nowrap;
  cursor: default;
}
</style>
