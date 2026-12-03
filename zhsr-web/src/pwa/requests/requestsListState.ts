import { ref } from 'vue'

import type { RequestListId } from '@/shared/requests/requestLists'
import { onSessionReset } from '@/shared/sessionState'

/** Выбранный список заявок: один из общих списков или «не отправлено» — заявки, у которых что-то ждёт отправки. */
export type MobileList = RequestListId | 'unsent'

/**
 * Выбор и прокрутка списка заявок мобильной части — в памяти приложения, вне страницы: страница уничтожается при
 * переходе в заявку, а возвращаться надо к тому же виду. В хранилище не пишется: обновление страницы всё сбрасывает.
 */
export const listChoice = ref<MobileList>('todo')

/** Прокрутка списка, пикселей. */
export const listState = { scrollTop: 0 }

// выход: выбор и прокрутка — не для следующего пользователя
onSessionReset(() => {
  listChoice.value = 'todo'
  listState.scrollTop = 0
})
