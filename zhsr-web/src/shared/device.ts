import { ref } from 'vue'

// Мобильный режим включается по одному из двух признаков:
// 1) у устройства есть сенсорный экран и нет точного указателя (мыши, тачпада).
//    Условие наведения (hover) не участвует: телефоны Samsung с поддержкой стилуса сообщают hover: hover.
//    Ноутбук с сенсорным экраном и мышью мобильным не считается, даже если браузер объявляет основным указателем сенсор;
// 2) браузер сам объявляет себя мобильным (userAgentData.mobile, а без него - User-Agent телефона).
//    Признак нужен для старых браузеров без медиазапросов any-pointer и для телефонов, ошибочно сообщающих точный указатель.
// Медиазапросы меняются на лету, поэтому приложение перестраивается при включении и выключении эмуляции в DevTools без перезагрузки.
const coarseQuery = window.matchMedia('(any-pointer: coarse)')
const fineQuery = window.matchMedia('(any-pointer: fine)')

function isMobileBrowser(): boolean {
  const uaData = (navigator as Navigator & { userAgentData?: { mobile?: boolean } }).userAgentData
  if (typeof uaData?.mobile === 'boolean') return uaData.mobile
  return /Android.*Mobile|iPhone|iPod/i.test(navigator.userAgent)
}

function detect(): boolean {
  const touchOnly = coarseQuery.matches && !fineQuery.matches
  return touchOnly || isMobileBrowser()
}

export const isMobile = ref(detect())

function update() {
  isMobile.value = detect()
}

coarseQuery.addEventListener('change', update)
fineQuery.addEventListener('change', update)
