import { ref } from 'vue'

// Account preferences are hydrated from PostgreSQL and never restored from browser snapshots.
const accountTimeZone = ref<string | null>(null)
const accountLanguage = ref('zh')

export function deviceTimeZone(): string {
  return Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC'
}

export function displayTimeZone(): string {
  return accountTimeZone.value || deviceTimeZone()
}

export function applyDisplayPreferences(timeZone: string | null, language: string): void {
  accountTimeZone.value = timeZone
  accountLanguage.value = language
}

export function timeZoneOptions(selected: string | null = null): string[] {
  return [
    ...new Set([
      'UTC',
      deviceTimeZone(),
      ...(selected ? [selected] : []),
      ...(typeof Intl.supportedValuesOf === 'function' ? Intl.supportedValuesOf('timeZone') : [])
    ])
  ].sort()
}

/** Convert an instant for display only. Never write the displayed value back to an API. */
export function formatDisplayTime(
  value: string | number | Date | null | undefined,
  options: Intl.DateTimeFormatOptions = {}
): string {
  if (value === null || value === undefined || (typeof value === 'string' && !value.trim()))
    return ''
  const instant = value instanceof Date ? value : new Date(value)
  if (Number.isNaN(instant.getTime())) return ''
  const defaults: Intl.DateTimeFormatOptions =
    options.dateStyle || options.timeStyle
      ? {}
      : {
          year: 'numeric',
          month: '2-digit',
          day: '2-digit',
          hour: '2-digit',
          minute: '2-digit',
          second: '2-digit',
          hourCycle: 'h23'
        }
  return new Intl.DateTimeFormat(accountLanguage.value === 'en' ? 'en-US' : 'zh-CN', {
    ...defaults,
    ...options,
    timeZone: displayTimeZone()
  }).format(instant)
}

/** Calendar fields for pickers whose values represent account-local wall times, not instants. */
export function displayCalendarDate(now = new Date()): string {
  return new Intl.DateTimeFormat('sv-SE', {
    timeZone: displayTimeZone(),
    year: 'numeric',
    month: '2-digit',
    day: '2-digit'
  }).format(now)
}

export function previousDisplayMonth(now = new Date()): [string, string] {
  const [year, month] = displayCalendarDate(now).split('-').map(Number)
  // Only calendar arithmetic: do not apply the browser's offset to the selected dates.
  const last = new Date(Date.UTC(year, month - 1, 0)).toISOString().slice(0, 10)
  return [`${last.slice(0, 7)}-01T00:00:00`, `${last}T23:59:59`]
}

/** Date-picker epoch milliseconds to an API instant, without treating local wall time as UTC. */
export function pickerInstant(value?: string | number): string | undefined {
  if (value == null || value === '') return undefined
  const date = new Date(Number(value))
  return Number.isFinite(date.valueOf()) ? date.toISOString() : undefined
}
