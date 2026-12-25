import type { TagProps } from 'element-plus'
import type { LogRecord, LogResult } from '@/api/log'

export type LogTagType = TagProps['type']

export function formatFallback(value: unknown): string {
  if (value === null || value === undefined || (typeof value === 'string' && !value.trim()))
    return ''
  if (Array.isArray(value) && !value.some((entry) => formatFallback(entry))) return ''
  if (typeof value === 'object') return JSON.stringify(value, null, 2)
  return String(value)
}

export function formatClient(value: unknown) {
  const text = formatFallback(value).trim()
  return text.toLowerCase() === 'unknown' ? '' : text
}

export function formatLocation(country?: unknown, province?: unknown, city?: unknown) {
  return [country, province, city].map(formatClient).filter(Boolean).join(' / ')
}

export function logLocation(row: Partial<LogRecord> | undefined, locale: string) {
  const names = row?.locationI18n?.[locale]
  return names
    ? formatLocation(names.country, names.province, names.city)
    : formatLocation(row?.countryName, row?.provinceName, row?.cityName)
}

export function stageTagType(value: unknown): LogTagType {
  switch (value) {
    case 'password':
      return 'primary'
    case 'email_code':
      return 'success'
    case 'mfa':
      return 'warning'
    case 'logout':
      return 'info'
    default:
      return 'info'
  }
}

export function actionTagType(value: unknown, type?: unknown): LogTagType {
  switch (type) {
    case 'ARCHIVE':
      return 'primary'
    case 'DOWNLOAD':
      return 'success'
    case 'RETRY':
      return 'warning'
    case 'CLEAN':
      return 'danger'
  }
  const action = String(value ?? '').toUpperCase()
  if (action.includes('DELETE')) return 'danger'
  if (action.includes('CLEAN') || action.includes('FORCE')) return 'warning'
  if (action.includes('CREATE')) return 'success'
  if (action.includes('UPDATE')) return 'primary'
  return 'info'
}

export function formatCostTime(value?: number | null): string {
  if (value === null || value === undefined) return ''
  return `${value} ms`
}

export function formatBytes(value?: number): string {
  if (value === null || value === undefined) return ''
  if (value < 1024) return `${value} B`
  if (value < 1024 * 1024) return `${(value / 1024).toFixed(1)} KB`
  return `${(value / 1024 / 1024).toFixed(1)} MB`
}

export function getLogResultTagType(result?: LogResult): LogTagType {
  return result === 1 ? 'success' : 'danger'
}

export function getHttpStatusTagType(status?: number): LogTagType {
  if (!status) return 'info'
  if (status >= 500) return 'danger'
  if (status >= 400) return 'warning'
  return 'success'
}

export function getResultLabelKey(result?: LogResult): string {
  return result === 1
    ? 'pages.system.log.common.result.success'
    : 'pages.system.log.common.result.fail'
}
