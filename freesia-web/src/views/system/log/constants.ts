import type { LogKind, LogResult } from '@/api/log'

export const logPermissions = {
  login: { query: 'system:log:login:query', archive: 'system:log:login:archive' },
  operation: { query: 'system:log:operation:query', archive: 'system:log:operation:archive' },
  api: { query: 'system:log:api:query', archive: 'system:log:api:archive' }
} satisfies Record<LogKind, { query: string; archive: string }>

export const LOG_RESULT_OPTIONS = [
  { label: 'pages.system.log.common.result.success', value: 1 },
  { label: 'pages.system.log.common.result.fail', value: 0 }
] satisfies Array<{ label: string; value: LogResult }>

export const LOGIN_EVENT_TYPE_OPTIONS = [
  { label: 'pages.system.log.login.eventTypes.LOGIN', value: 'LOGIN' },
  { label: 'pages.system.log.login.eventTypes.LOGOUT', value: 'LOGOUT' }
]

export const LOGIN_METHOD_OPTIONS = [
  'password',
  'email_code',
  'password_totp',
  'password_email',
  'password_recover',
  'password_mfa'
].map((value) => ({ label: `pages.system.log.login.methods.${value}`, value }))

export const OPERATION_TYPE_OPTIONS = [
  'QUERY',
  'CREATE',
  'UPDATE',
  'DELETE',
  'FORCE',
  'ARCHIVE',
  'DOWNLOAD',
  'RETRY',
  'CLEAN',
  'OTHER'
].map((value) => ({ label: `pages.system.log.operation.types.${value}`, value }))

export const HTTP_METHOD_OPTIONS = [
  'GET',
  'POST',
  'PUT',
  'DELETE',
  'PATCH',
  'HEAD',
  'TRACE',
  'OTHER'
].map((method) => ({
  label: method,
  value: method
}))
