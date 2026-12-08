import { ref } from 'vue'

// Мобильный режим определяется по порядку:
// 1) большая сторона экрана меньше MOBILE_SCREEN_MAX_EM - мобильный режим включается всегда;
//    большая сторона экрана не меньше DESKTOP_SCREEN_MIN_EM - десктопный режим включается всегда;
//    промежуточный размер решают следующие пункты;
// 2) браузер сообщает userAgentData.mobile - решает это значение. Указателям такой браузер не проверяет:
//    Edge в Windows бывает объявляет сенсорный экран без мыши при работающей мыши;
// 3) браузер без userAgentData (Safari, Firefox) - мобильный режим включается, если у устройства есть сенсорный экран
//    и нет точного указателя (мыши, тачпада), либо если User-Agent принадлежит телефону.
//    Условие наведения (hover) не участвует: телефоны Samsung с поддержкой стилуса сообщают hover: hover.
// Медиазапросы и размер окна меняются на лету, поэтому приложение перестраивается при включении и выключении эмуляции
// в DevTools без перезагрузки.
const MOBILE_SCREEN_MAX_EM = 60
const DESKTOP_SCREEN_MIN_EM = 80

const coarseQuery = window.matchMedia('(any-pointer: coarse)')
const fineQuery = window.matchMedia('(any-pointer: fine)')

function screenLongSideEm(): number {
  const emPx = parseFloat(getComputedStyle(document.documentElement).fontSize) || 16
  return Math.max(window.screen.width, window.screen.height) / emPx
}

function detect(): boolean {
  const longSide = screenLongSideEm()
  if (longSide < MOBILE_SCREEN_MAX_EM) return true
  if (longSide >= DESKTOP_SCREEN_MIN_EM) return false
  const uaData = (navigator as Navigator & { userAgentData?: { mobile?: boolean } }).userAgentData
  if (typeof uaData?.mobile === 'boolean') return uaData.mobile
  const touchOnly = coarseQuery.matches && !fineQuery.matches
  return touchOnly || /Android.*Mobile|iPhone|iPod/i.test(navigator.userAgent)
}

export const isMobile = ref(detect())

function update() {
  isMobile.value = detect()
}

coarseQuery.addEventListener('change', update)
fineQuery.addEventListener('change', update)
window.addEventListener('resize', update)
