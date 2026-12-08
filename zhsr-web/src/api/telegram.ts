import { http } from './http'

/**
 * API подписки вошедшего сотрудника на уведомления в Telegram: сервер zhsr-app, TelegramController. Подписка — ссылка
 * на бота с одноразовым токеном: сотрудник открывает её в Telegram на телефоне, бот привязывает чат к сотруднику.
 */

/** Подписка сотрудника. */
export interface TelegramState {
  /** имя бота без @ — для ссылок на бота, в том числе QR-кодов вагонов; null — бот не настроен, подписаться нельзя */
  bot: string | null
  /** сотрудник подписан: у него есть действующий чат */
  subscribed: boolean
}

/** Ссылка подписки. */
export interface TelegramLink {
  /** ссылка на бота с токеном: https://t.me/<бот>?start=<токен> */
  url: string
  /** до какого времени ссылка действует, ISO с часовым поясом */
  expireDt: string
}

/** Подписан ли вошедший сотрудник; имя бота. */
export async function fetchTelegramState(): Promise<TelegramState> {
  return (await http.get<TelegramState>('/telegram/state')).data
}

/** Новая ссылка подписки: прежние ссылки сотрудника перестают действовать. Бот не настроен — ошибка 409. */
export async function createTelegramLink(): Promise<TelegramLink> {
  return (await http.post<TelegramLink>('/telegram/link')).data
}

/** Отписаться: рабочие уведомления больше не приходят. */
export async function unsubscribeTelegram(): Promise<TelegramState> {
  return (await http.post<TelegramState>('/telegram/unsubscribe')).data
}

/** Ссылка на бота с табло: пассажир подписывается на выбранный рейс, вагон неизвестен. */
export function tripBotUrl(bot: string, trip: number): string {
  return `https://t.me/${bot}?start=t${trip}`
}

/** Ссылка на бота для QR-кода вагона: пассажир подписывается на рейс вагона. */
export function wagonBotUrl(bot: string, wagonNumber: string): string {
  return `https://t.me/${bot}?start=w${wagonNumber}`
}
