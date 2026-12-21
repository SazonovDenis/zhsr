import { t } from '@/boot/i18n'

/**
 * Фраза с жирными частями и ссылками на рейс: одно описание — для разметки (PhraseView) и для простого текста
 * (phraseText). Ключ — русский текст с подстановками, переводится целиком; подстановки — такие же части.
 */
export type Phrase =
  | string
  | { bold: string }
  /** ссылка на маршрут рейса: trip — рейс, tripRoute — маршрут рейса, text — текст ссылки */
  | { trip: number; tripRoute: number; text: string }
  /** мягкая ссылка-действие: text — текст ссылки, action — что сделать по щелчку */
  | { action: () => void; text: string }
  | { key: string; params: Record<string, Phrase> }

/** Текст с большой буквы: причины и проблемы в списках начинаются с большой буквы. */
export function upperFirst(text: string): string {
  return text.charAt(0).toLocaleUpperCase() + text.slice(1)
}

/** Фраза простым текстом — те же ключи через t(). */
export function phraseText(phrase: Phrase): string {
  if (typeof phrase === 'string') return phrase
  if ('bold' in phrase) return phrase.bold
  if ('trip' in phrase || 'action' in phrase) return phrase.text
  const params = Object.fromEntries(Object.entries(phrase.params).map(([name, part]) => [name, phraseText(part)]))
  return t(phrase.key, params)
}
