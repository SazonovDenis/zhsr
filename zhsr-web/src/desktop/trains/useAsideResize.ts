import type { Ref } from 'vue'
import { ref } from 'vue'

/**
 * Ширина правой панели экрана операции с вагонами (прицепка, отцепка, передача): меняется разделителем слева от неё.
 *
 * @param main  строка, в которой стоит панель: от её ширины считаются проценты
 * @param aside сама панель; не уже своего min-width (CSS)
 * @param initial начальная ширина, %
 * @param max     наибольшая ширина, %
 * @returns asideWidth - ширина панели, % ширины main; startResize - обработчик pointerdown разделителя
 */
export function useAsideResize(
  main: Readonly<Ref<HTMLElement | null>>,
  aside: Readonly<Ref<HTMLElement | null>>,
  { initial = 40, max = 65 }: { initial?: number; max?: number } = {},
) {
  const asideWidth = ref(initial)

  /** Разделитель тянут: правый край панели на месте, левый идёт за указателем. */
  function startResize(e: PointerEvent) {
    if (e.button !== 0 || !main.value || !aside.value) return
    // без этого браузер начал бы выделять текст
    e.preventDefault()
    const splitter = e.currentTarget as HTMLElement
    const total = main.value.clientWidth
    const startWidth = aside.value.offsetWidth
    const minWidth = parseFloat(getComputedStyle(aside.value).minWidth) || 0
    const startX = e.clientX
    splitter.setPointerCapture(e.pointerId)

    function onMove(ev: PointerEvent) {
      const width = Math.max(startWidth + startX - ev.clientX, minWidth)
      asideWidth.value = Math.min((width / total) * 100, max)
    }
    function onEnd() {
      splitter.removeEventListener('pointermove', onMove)
      splitter.removeEventListener('lostpointercapture', onEnd)
    }
    splitter.addEventListener('pointermove', onMove)
    // захват снимается и при отпускании, и при отмене
    splitter.addEventListener('lostpointercapture', onEnd)
  }

  return { asideWidth, startResize }
}
