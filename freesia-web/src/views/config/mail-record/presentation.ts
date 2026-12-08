import { useI18n } from 'vue-i18n'
import type { MailExecutionResult, MailResult } from '@/api/mailRecord'

// FreesiaSearchBar serializes plain values. Epoch milliseconds avoid interpreting local
// clock text as UTC (including on DST boundaries).
export const mailTimeRange = {
  style: { width: '100%' },
  clearable: true,
  valueFormat: 'x',
  startPlaceholder: 'pages.config.mailAccount.search.placeholders.startTime',
  endPlaceholder: 'pages.config.mailAccount.search.placeholders.endTime',
  rangeSeparator: 'pages.config.mailAccount.search.rangeSeparator'
}
export function instant(value?: string | number): string | undefined {
  if (value == null || value === '') return undefined
  const date = new Date(Number(value))
  return Number.isFinite(date.valueOf()) ? date.toISOString() : undefined
}

export function resultTone(result: MailExecutionResult) {
  if (result === 'SMTP_ACCEPTED') return 'success'
  if (result === 'NOT_ACCEPTED_PERMANENT' || result === 'NOT_ACCEPTED_TEMPORARY') return 'danger'
  if (result === 'QUEUED' || result === 'NOT_ATTEMPTED') return 'info'
  return 'warning'
}

export function useMailLabels() {
  const { t, te, locale } = useI18n()
  const dateFormat = computed(
    () => new Intl.DateTimeFormat(locale.value, { dateStyle: 'short', timeStyle: 'medium' })
  )
  const time = (iso: string | null) =>
    iso && Number.isFinite(Date.parse(iso)) ? dateFormat.value.format(new Date(iso)) : '—'
  // Unknown enum/reason values are not safe diagnostic text. Never echo a raw protocol response.
  const label = (group: string, code?: string | null) => {
    const key = `mail.${group}.${code}`
    return typeof code === 'string' && /^[A-Z_]+$/.test(code) && te(key)
      ? t(key)
      : t('common.status.unknown')
  }
  const confirmation = (confirmed: boolean | null) =>
    t(confirmed === true ? 'mail.confirmed' : 'mail.unconfirmed')
  function testResult(facts: MailResult) {
    return t('mail.account.testOutcome', {
      acceptance: label('acceptance', facts.acceptance),
      result: label('result', facts.result),
      record: confirmation(facts.recordConfirmed),
      audit: confirmation(facts.auditConfirmed)
    })
  }
  return { time, label, confirmation, testResult }
}
