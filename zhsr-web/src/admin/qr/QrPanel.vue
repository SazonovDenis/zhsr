<template>
  <div class="qr-panel">
    <!-- у кода со своим полным адресом (бот Telegram) базового адреса нет -->
    <div v-if="!first?.url" class="column q-gutter-y-xs">
      <FieldLabel>{{ t('Базовый адрес') }}</FieldLabel>
      <TextInput v-model="base" mono />
    </div>
    <div class="column q-gutter-y-xs">
      <FieldLabel>{{ t('Текст сверху') }}</FieldLabel>
      <TextInput v-model="topText" />
    </div>
    <div class="column q-gutter-y-xs">
      <FieldLabel>{{ t('Текст снизу') }}</FieldLabel>
      <TextInput v-model="bottomText" />
    </div>

    <!-- прокручивается только просмотр кодов; параметры сверху и формат с «Скачать» снизу стоят на месте -->
    <div class="qr-panel__view">
      <template v-if="first && items.length === 1">
        <div class="row no-wrap items-baseline q-gutter-x-sm">
          <span class="qr-panel__url zs-mono">{{ urlOf(first) }}</span>
          <SoftLink text="Открыть" @click="openUrl" />
        </div>
        <img class="qr-panel__image" :src="preview" :alt="first.caption" :title="urlOf(first)" @click="openUrl" />
      </template>
      <!-- несколько объектов: миниатюры сеткой — 2×2 до четырёх, затем 3×3 и дальше по три в ряд -->
      <div
        v-else-if="items.length > 1"
        class="qr-panel__grid"
        :style="{ gridTemplateColumns: `repeat(${columns}, 1fr)` }"
      >
        <img
          v-for="thumb in thumbs"
          :key="thumb.key"
          class="qr-panel__image"
          :src="thumb.src"
          :alt="thumb.title"
          :title="thumb.url"
          loading="lazy"
          @click="openAddress(thumb.url)"
        />
      </div>
      <div v-else-if="!first" class="qr-panel__hint">{{ t('Выберите вагон или станцию в списке') }}</div>
    </div>

    <!-- формат и «Скачать» — только когда отмечен хотя бы один объект -->
    <div v-if="first" class="qr-panel__bottom">
      <CbSegment v-model="format" label="Формат:" single required :values="FORMATS" />
      <CbSegment v-if="format === 'png'" v-model="pngSize" label="Размер, px:" single required :values="SIZES" />

      <ErrorBox v-if="error" :error="error" closable @close="error = null" />
      <!-- имя файла и «Скачать» — в одной строке; переносятся только когда не помещаются -->
      <div class="qr-panel__download">
        <span class="qr-panel__file">{{ fileName }}</span>
        <q-btn unelevated no-caps color="primary" :loading="saving" @click="download">
          {{ t('Скачать') }}
        </q-btn>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'

import { t } from '@/boot/i18n'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import CbSegment from '@/shared/components/choice/CbSegment.vue'
import FieldLabel from '@/shared/components/form/FieldLabel.vue'
import SoftLink from '@/shared/components/form/SoftLink.vue'
import TextInput from '@/shared/components/form/TextInput.vue'
import type { ShownError } from '@/shared/errors'
import { shownError } from '@/shared/errors'
import type { QrFormat, QrItem, QrOptions } from './qrCode'
import {
  buildQrFile,
  buildQrSvg,
  downloadBlob,
  loadQrFont,
  QR_PNG_SIZES,
  qrFileName,
  qrFont,
  qrUrl,
  svgDataUrl,
} from './qrCode'
import { buildZip } from './zip'

/**
 * Панель QR-кодов справа от списка: показывается всегда; формат файла и «Скачать» — только когда в списке отмечен хотя бы один объект.
 * Параметры: базовый адрес, тексты над кодом и под ним, формат файла (для PNG — и размер) — общие для всех отмеченных
 * объектов и остаются при смене отметок. Первый отмеченный объект — готовый адрес с ссылкой «Открыть» (новое окно,
 * для проверки) и картинка. Над «Скачать» — имя файла обычным шрифтом. Отмечено несколько объектов — коды не показываются, вместо них миниатюры сеткой (2×2, затем 3×3 и 3×N) и имя архива; «Скачать» отдаёт zip с кодом каждого объекта. Базовый адрес по умолчанию — адрес, с которого открыто приложение.
 */
// defaultTopText — текст сверху для вида кодов: меняется вместе с видом
const props = defineProps<{ items: QrItem[]; defaultTopText: string }>()

const FORMATS = [
  { id: 'svg', text: 'SVG' },
  { id: 'png', text: 'PNG' },
]
const SIZES = QR_PNG_SIZES.map((size) => ({ id: size, text: String(size) }))
/** Ширина миниатюры в сетке, пикселей картинки. */
const THUMB_WIDTH = 240
/** Размер картинки на странице: в SVG хватает любого, он масштабируется. */
const PREVIEW_WIDTH = 400

const base = ref(window.location.origin)
const topText = ref(props.defaultTopText)
watch(
  () => props.defaultTopText,
  (text) => (topText.value = text),
)
const bottomText = ref('')
const format = ref<QrFormat>('svg')
const pngSize = ref(1024)
const saving = ref(false)
const error = ref<ShownError | null>(null)

const first = computed(() => props.items[0] ?? null)
function urlOf(item: QrItem): string {
  return item.url ?? qrUrl(base.value, item.path)
}
function optionsOf(item: QrItem): QrOptions {
  return {
    url: urlOf(item),
    plateText: item.plateText,
    topText: topText.value.trim(),
    bottomText: bottomText.value.trim(),
  }
}

// шрифт надписей загружается при открытии панели; пока их нет, коды не рисуются
loadQrFont().catch((e: unknown) => (error.value = shownError(e)))

const preview = computed(() =>
  first.value && qrFont.value ? svgDataUrl(buildQrSvg(optionsOf(first.value), PREVIEW_WIDTH, qrFont.value)) : '',
)
/** Столбцов сетки миниатюр: до четырёх кодов — два (2×2), больше — три (3×3 и 3×N). */
const columns = computed(() => (props.items.length <= 4 ? 2 : 3))
const thumbs = computed(() =>
  props.items.length > 1 && qrFont.value
    ? props.items.map((item) => ({
        key: `${item.kind}-${item.path}`,
        title: item.caption,
        url: urlOf(item),
        src: svgDataUrl(buildQrSvg(optionsOf(item), THUMB_WIDTH, qrFont.value!)),
      }))
    : [],
)
/** Имя файла: у одного объекта — файл кода, у нескольких — архив (вид объектов — в имени). */
const fileName = computed(() => {
  if (!first.value) return ''
  if (props.items.length === 1) return qrFileName(first.value, format.value)
  return `qr-${first.value.kind}s.zip`
})

function openAddress(url: string) {
  window.open(url, '_blank', 'noopener')
}

function openUrl() {
  if (first.value) openAddress(urlOf(first.value))
}

/** Уникальные имена файлов архива: повтор получает номер (qr-station-sary-shagan-2.svg). */
function uniqueNames(items: QrItem[]): string[] {
  const used = new Map<string, number>()
  return items.map((item) => {
    const name = qrFileName(item, format.value)
    const count = (used.get(name) ?? 0) + 1
    used.set(name, count)
    if (count === 1) return name
    const dot = name.lastIndexOf('.')
    return `${name.slice(0, dot)}-${count}${name.slice(dot)}`
  })
}

async function download() {
  if (!first.value) return
  saving.value = true
  error.value = null
  try {
    if (props.items.length === 1) {
      downloadBlob(await buildQrFile(optionsOf(first.value), format.value, pngSize.value), fileName.value)
      return
    }
    const names = uniqueNames(props.items)
    const files = await Promise.all(
      props.items.map(async (item, i) => ({
        name: names[i]!,
        data: new Uint8Array(await (await buildQrFile(optionsOf(item), format.value, pngSize.value)).arrayBuffer()),
      })),
    )
    downloadBlob(buildZip(files), fileName.value)
  } catch (e) {
    error.value = shownError(e)
  } finally {
    saving.value = false
  }
}
</script>

<style scoped lang="scss">
.qr-panel {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 0.6rem;
  min-height: 0;
  // без заголовка: свои поля вместо полей SidePanel; по бокам уже прежних (1.5rem), сверху и снизу — прежние (1rem)
  padding: 1rem 0.8rem;
}

.qr-panel__view {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 0.6rem;
  min-height: 0;
  overflow-y: auto;
}

.qr-panel__bottom {
  display: flex;
  flex: none;
  flex-direction: column;
  gap: 0.6rem;
}

.qr-panel__url {
  min-width: 0;
  font-size: 0.8rem;
  overflow-wrap: anywhere;
}

.qr-panel__image {
  width: 100%;
  cursor: pointer;
  border: 0.0625rem solid $zs-border;
  border-radius: 0.3rem;
}

.qr-panel__grid {
  display: grid;
  gap: 0.5rem;
}

.qr-panel__hint {
  color: $zs-text-muted;
  font-size: 0.8rem;
}

.qr-panel__download {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 0.5rem 0.8rem;
}

.qr-panel__file {
  min-width: 0;
  overflow-wrap: anywhere;
}
</style>
