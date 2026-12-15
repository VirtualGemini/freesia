import request from '@/utils/http'

export type LogPage<T> = Api.Common.PaginatedResponse<T> & { nextCursor?: string }
export type LogKind = 'login' | 'operation' | 'api'
export type LogResult = 0 | 1

export interface BaseLogQuery {
  current?: number
  size?: number
  cursor?: string
  sessionId?: string
  username?: string
  accountId?: string
  result?: LogResult
  clientIp?: string
  traceId?: string
  createTimeStart?: string
  createTimeEnd?: string
}

export interface LoginLogQuery extends BaseLogQuery {
  eventType?: string
  loginMethod?: string
  stage?: string
  outcomeCode?: string
  eventTimeStart?: string
  eventTimeEnd?: string
}

export interface OperationLogQuery extends BaseLogQuery {
  moduleName?: string
  operationType?: string
  outcomeCode?: string
  targetType?: string
  targetId?: string
  operationTimeStart?: string
  operationTimeEnd?: string
}

export interface ApiLogQuery extends BaseLogQuery {
  requestMethod?: string
  requestUri?: string
  httpStatus?: number
  apiTimeStart?: string
  apiTimeEnd?: string
}

export interface LogRecord {
  id: string
  createTime?: string
  sessionId?: string
  organizationId?: string
  accountId?: string
  username?: string
  result?: LogResult
  traceId?: string
  clientIp?: string
  countryCode?: string
  countryName?: string
  provinceName?: string
  cityName?: string
  isp?: string
  browser?: string
  os?: string
  deviceType?: string
  [key: string]: unknown
}

export type LogDetail<T extends LogRecord = LogRecord> = T & { userAgent: string | null }

export type LoginLogRecord = LogRecord & {
  eventType?: string
  loginMethod?: string
  stage?: string
  outcomeCode?: string
  eventTime?: string
}

export type OperationLogRecord = LogRecord & {
  moduleName?: string
  actionName?: string
  operationType?: string
  targetType?: string
  targetId?: string
  outcomeCode?: string
  correlationId?: string
  costTimeMs?: number | null
  operationTime?: string
}

export type ApiLogRecord = LogRecord & {
  requestMethod?: string
  requestUri?: string
  httpStatus?: number
  businessCode?: number
  requestSize?: number
  responseSize?: number
  costTimeMs?: number
  apiTime?: string
}

export function fetchLoginLogList(params: LoginLogQuery) {
  return request.get<LogPage<LoginLogRecord>>({
    url: '/api/log/login/list',
    params
  })
}

export function fetchLoginLogDetail(id: string) {
  return request.get<LogDetail<LoginLogRecord>>({ url: `/api/log/login/${id}` })
}

export function fetchDeleteLoginLogs(ids: string[]) {
  return request.del<number>({
    url: '/api/log/login/delete-batch',
    params: { ids },
    paramsSerializer: { indexes: null }
  })
}

export function fetchCleanLoginLogs() {
  return request.del<number>({ url: '/api/log/login/clean', params: { confirm: true } })
}

export function fetchOperationLogList(params: OperationLogQuery) {
  return request.get<LogPage<OperationLogRecord>>({
    url: '/api/log/operation/list',
    params
  })
}

export function fetchOperationLogDetail(id: string) {
  return request.get<LogDetail<OperationLogRecord>>({ url: `/api/log/operation/${id}` })
}

export function fetchDeleteOperationLogs(ids: string[]) {
  return request.del<number>({
    url: '/api/log/operation/delete-batch',
    params: { ids },
    paramsSerializer: { indexes: null }
  })
}

export function fetchCleanOperationLogs() {
  return request.del<number>({ url: '/api/log/operation/clean', params: { confirm: true } })
}

export function fetchApiLogList(params: ApiLogQuery) {
  return request.get<LogPage<ApiLogRecord>>({
    url: '/api/log/api/list',
    params
  })
}

export function fetchApiLogDetail(id: string) {
  return request.get<LogDetail<ApiLogRecord>>({ url: `/api/log/api/${id}` })
}

export function fetchDeleteApiLogs(ids: string[]) {
  return request.del<number>({
    url: '/api/log/api/delete-batch',
    params: { ids },
    paramsSerializer: { indexes: null }
  })
}

export function fetchCleanApiLogs() {
  return request.del<number>({ url: '/api/log/api/clean', params: { confirm: true } })
}

export interface LogOptions {
  stages: string[]
  modules: string[]
  outcomeCodes: string[]
}

export function fetchLogOptions(kind: 'login' | 'operation') {
  return request.get<LogOptions>({ url: `/api/log/${kind}/filter-options` })
}

export function fetchApiLogHttpStatuses() {
  return request.get<number[]>({ url: '/api/log/api/http-statuses' })
}

export async function canClearLog(kind: LogKind) {
  const profile = await request.get<{ use: Record<string, { all: boolean }> }>({
    url: '/api/iam/permission-profile'
  })
  return profile.use[`system:log:${kind}:clean`]?.all === true
}
