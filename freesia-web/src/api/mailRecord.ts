import request from '@/utils/http'

/** Mail management endpoints use `page` on the wire, not `current`. */
export interface MailPage<T> extends Omit<Api.Common.PaginatedResponse<T>, 'current'> {
  page: number
  pages: number
}

export const mailPurposes = [
  'LOGIN_CODE',
  'LOGIN_MFA_CODE',
  'REGISTER_CODE',
  'PASSWORD_RESET_CODE',
  'BIND_EMAIL_CODE',
  'REBIND_EMAIL_CODE',
  'EMAIL_LOGIN_ENABLE_CODE',
  'SENSITIVE_OPERATION_CODE',
  'EMAIL_CHANGED_NOTICE',
  'PASSWORD_CHANGED_NOTICE',
  'NOTIFICATION',
  'ACCOUNT_TEST'
] as const

export const mailResults = [
  'SMTP_ACCEPTED',
  'NOT_ACCEPTED_TEMPORARY',
  'NOT_ACCEPTED_PERMANENT',
  'PARTIALLY_ACCEPTED',
  'ACCEPTANCE_UNKNOWN',
  'NOT_ATTEMPTED',
  'EXECUTION_UNCONFIRMED',
  'INTERRUPTED',
  'QUEUED'
] as const

export type MailPurpose = (typeof mailPurposes)[number]
export type MailExecutionResult = (typeof mailResults)[number]
export type MailLanguage = 'zh' | 'en'
export type MailAcceptance = 'ACCEPTED' | 'NOT_ACCEPTED'

export interface MailResult {
  id: string
  acceptance: MailAcceptance
  result: MailExecutionResult
  recordConfirmed: boolean
  auditConfirmed: boolean | null
  attemptCount: number | null
}

export interface MailTarget {
  code: string
  role: 'TO' | 'CC' | 'BCC'
  /** Masked by the record API; never an SMTP envelope address. */
  address: string
  result:
    | 'SMTP_ACCEPTED'
    | 'NOT_ACCEPTED'
    | 'RCPT_GRANTED'
    | 'RCPT_REJECTED'
    | 'NOT_ATTEMPTED'
    | 'ACCEPTANCE_UNKNOWN'
}

export interface MailRecord extends Omit<MailResult, 'auditConfirmed'> {
  purpose: MailPurpose
  language: MailLanguage
  createdAt: string
  finishedAt: string | null
  accountId: string | null
  accountName: string | null
  targets: MailTarget[]
}

export interface MailAttempt {
  accountId: string | null
  accountName: string | null
  startedAt: string | null
  finishedAt: string | null
  result: MailExecutionResult
  safeReason: string | null
  targets: MailTarget[]
}

export interface MailRecordDetail extends MailRecord {
  attempts: MailAttempt[]
}

export interface MailRecordQuery {
  cursor?: string
  page?: number
  size?: number
  from?: string
  to?: string
  purpose?: MailPurpose
  accountId?: string
  result?: MailExecutionResult
}

export function fetchMailRecordPage(params: MailRecordQuery) {
  return request.get<MailPage<MailRecord> & { nextCursor?: string | null }>({
    url: '/api/mail-record/page',
    params
  })
}

export function fetchMailRecordGet(id: string) {
  return request.get<MailRecordDetail>({ url: '/api/mail-record/get', params: { id } })
}
