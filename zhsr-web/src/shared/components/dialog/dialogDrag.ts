import { isMobile } from '@/shared/device'

/**
 * Перетаскивание диалогов за заголовок — общее для всех диалогов страницы: DialogFrame (заголовок DialogHeader, класс
 * zs-dialog-drag) и диалоги плагина Quasar Dialog.create (заголовок .q-dialog__title).
 *
 * - Двигается карточка диалога — прямой потомок .q-dialog__inner: сдвиг свойством translate, центрирование Quasar не
 *   трогается. Закрытый диалог Quasar удаляет из страницы, поэтому открытый заново стоит снова по центру.
 * - Развёрнутый на весь экран диалог (на телефоне) не двигается; на телефоне не двигается и не развёрнутый — палец на
 *   заголовке прокручивает и нажимает, а не тащит.
 * - Кнопки и поля в заголовке (крестик, действия) нажимаются как обычно: с них перетаскивание не начинается.
 * - Указатель, ушедший за край окна, считается стоящим на краю: заголовок не уходит за пределы окна.
 *
 * Подключается один раз — installDialogDrag в App.vue.
 */
const HANDLE_SELECTOR = '.zs-dialog-drag, .q-dialog__title'
const NO_DRAG_SELECTOR = 'button, a, input, textarea, select, .q-btn'

let installed = false

export function installDialogDrag() {
  if (installed) return
  installed = true
  document.addEventListener('pointerdown', onPointerDown)
}

function onPointerDown(e: PointerEvent) {
  if (e.button !== 0 || e.pointerType === 'touch' || isMobile.value) return
  if (!(e.target instanceof Element)) return
  const handle = e.target.closest<HTMLElement>(HANDLE_SELECTOR)
  if (!handle || e.target.closest(NO_DRAG_SELECTOR)) return
  const card = handle.closest<HTMLElement>('.q-dialog__inner > *')
  if (!card || card.parentElement?.classList.contains('q-dialog__inner--maximized')) return

  // без этого браузер начал бы выделять текст заголовка
  e.preventDefault()

  const [startX, startY] = parseTranslate(card.style.translate)
  const originX = e.clientX
  const originY = e.clientY
  const pointerId = e.pointerId
  handle.setPointerCapture(pointerId)

  function onMove(ev: PointerEvent) {
    if (ev.pointerId !== pointerId) return
    const x = clamp(ev.clientX, 0, window.innerWidth)
    const y = clamp(ev.clientY, 0, window.innerHeight)
    card!.style.translate = `${startX + x - originX}px ${startY + y - originY}px`
  }

  function onEnd(ev: PointerEvent) {
    if (ev.pointerId !== pointerId) return
    handle!.removeEventListener('pointermove', onMove)
    handle!.removeEventListener('pointerup', onEnd)
    handle!.removeEventListener('pointercancel', onEnd)
  }

  handle.addEventListener('pointermove', onMove)
  handle.addEventListener('pointerup', onEnd)
  handle.addEventListener('pointercancel', onEnd)
}

/** Сдвиг из свойства translate ("12px 34px"); не задан — нулевой. */
function parseTranslate(value: string): [number, number] {
  const [x, y] = value.split(' ').map((s) => parseFloat(s) || 0)
  return [x ?? 0, y ?? 0]
}

function clamp(value: number, min: number, max: number): number {
  return Math.min(Math.max(value, min), max)
}
