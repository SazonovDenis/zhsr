import { computed } from 'vue'

import { t } from '@/boot/i18n'
import { RoleType } from '@/shared/constants/systemDicts'
import { currentUser, hasRole } from '@/shared/user'

/**
 * Правка справочников администрирования: просматривают все сотрудники, меняет только ADMIN. reason — почему правка
 * недоступна (уже переведённый текст для title и пункта меню); пусто — доступна.
 */
export function useAdminEdit() {
  const reason = computed(() =>
    hasRole(currentUser.value, RoleType.ADMIN) ? '' : t('Менять справочники может только администратор'),
  )
  return { reason }
}
