import { t } from '@/boot/i18n'

/**
 * Пункт готовности «незакрытые заявки»: «Не закрыто: 3 заявки, из них 2 критические» или «Незакрытых заявок нет».
 * open — незакрытых заявок, critical — из них критических.
 */
export function openRequestsText(open: number, critical: number): string {
  if (open === 0) return t('Незакрытых заявок нет')
  const text = `${t('Не закрыто:')} ${t('{n} заявок', open)}`
  return critical ? `${text}, ${t('из них {n} критических', critical)}` : text
}
