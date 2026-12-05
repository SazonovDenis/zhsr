import { defineBoot } from '#q-app'

import { dictManager } from '@/shared/dict/DictManager'
import { startServerCheck } from '@/shared/user'

// сверка локальной БД при возврате связи и подписка DictManager на команды сервера
export default defineBoot(() => {
  startServerCheck()
  dictManager.start()
})
