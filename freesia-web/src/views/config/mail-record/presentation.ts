import { useI18n } from 'vue-i18n'
import type { MailExecutionResult, MailResult } from '@/api/mailRecord'
import type { HttpError } from '@/utils/http/error'
import { formatDisplayTime } from '@/utils/time'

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
export { pickerInstant as instant } from '@/utils/time'

export function resultTone(result: MailExecutionResult) {
  if (result === 'SMTP_ACCEPTED') return 'success'
  if (result === 'NOT_ACCEPTED_PERMANENT' || result === 'NOT_ACCEPTED_TEMPORARY') return 'danger'
  if (result === 'QUEUED' || result === 'NOT_ATTEMPTED') return 'info'
  return 'warning'
}

export function useMailLabels() {
  const { t, te } = useI18n()
  const time = (iso: string | null) =>
    iso && Number.isFinite(Date.parse(iso))
      ? formatDisplayTime(iso, { dateStyle: 'short', timeStyle: 'medium' })
      : ''
  // Unknown enum/reason values are not safe diagnostic text. Never echo a raw protocol response.
  const label = (group: string, code?: string | null) => {
    if (!code?.trim()) return ''
    const key = `mail.${group}.${code}`
    return typeof code === 'string' && /^[A-Z_]+$/.test(code) && te(key)
      ? t(key)
      : t('common.status.unknown')
  }
  const confirmation = (confirmed: boolean | null) =>
    confirmed == null ? '' : t(confirmed ? 'mail.confirmed' : 'mail.unconfirmed')
  // The send itself and the two history updates finish independently. Only mention a
  // missing update; never turn a known send into a failure or an invitation to resend.
  function testResult(facts: MailResult) {
    const record = facts.recordConfirmed === true
    const audit = facts.auditConfirmed === true
    if (facts.result === 'SMTP_ACCEPTED') {
      if (facts.acceptance === 'ACCEPTED' && record && audit) {
        return { success: true, message: t('pages.config.mailAccount.messages.testSuccess') }
      }
      if (!record && audit) return { success: false, message: t('mail.account.testSentRecord') }
    }
    let message: string
    if (facts.result === 'SMTP_ACCEPTED') message = t('mail.account.testSent')
    else if (facts.result === 'NOT_ACCEPTED_PERMANENT') message = t('mail.account.testRejected')
    else if (
      facts.result === 'NOT_ACCEPTED_TEMPORARY' ||
      facts.result === 'NOT_ATTEMPTED' ||
      (facts.result === 'INTERRUPTED' && facts.attemptCount === 0)
    ) {
      message = t('mail.account.testNotSent')
    } else if (facts.result === 'QUEUED') message = t('mail.account.testQueued')
    else if (facts.result === 'PARTIALLY_ACCEPTED') message = t('mail.account.testPartial')
    else message = t('mail.account.testUnconfirmed')

    if (!record || !audit) {
      const notice = !record && !audit ? 'testHistory' : !record ? 'testRecord' : 'testActivity'
      message = t('mail.account.' + notice, { message })
    }
    return { success: false, message }
  }
  function testFailure(failure: HttpError) {
    // Only for the test endpoint: 12010 stops delivery before it starts. A failed
    // update after sending is returned in MailResult, not as an HTTP error.
    if (failure.code === 12010) {
      return { type: 'error' as const, message: t('mail.account.testNotSent') }
    }
    const rejected = [12004, 12005, 12009].includes(failure.code)
    const status = failure.httpStatus ?? 0
    if (!rejected && (failure.isNetworkError || status === 408 || status >= 500)) {
      return { type: 'warning' as const, message: t('mail.account.testUnconfirmed') }
    }
    return { type: 'error' as const, message: failure.message }
  }
  return { time, label, confirmation, testResult, testFailure }
}
