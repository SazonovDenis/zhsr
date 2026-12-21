import type { Msg, MsgParam } from '@/api/http'
import { formatDateTime, formatIsoDate } from '@/shared/format'
import type { Phrase } from '@/shared/trains/phrase'
import { tripRouteRefDatedText } from '@/shared/trips/tripRefText'

/**
 * Сообщение сервера фразой: ключ переводится, подстановки выделены — время, дата, станция, маршрут рейса (номером,
 * названием и плановым отправлением); вложенное сообщение — фразой со своими выделенными подстановками.
 */
export function msgPhrase(msg: Msg): Phrase {
  return {
    key: msg.message,
    params: Object.fromEntries(Object.entries(msg.params ?? {}).map(([name, value]) => [name, paramPhrase(value)])),
  }
}

function paramPhrase(value: MsgParam): Phrase {
  if (typeof value !== 'object') return { bold: String(value) }
  if ('dateTime' in value) return { bold: formatDateTime(value.dateTime) }
  if ('date' in value) return { bold: formatIsoDate(value.date) }
  if ('tripRoute' in value) return { bold: tripRouteRefDatedText(value.tripRoute) }
  return msgPhrase(value)
}
