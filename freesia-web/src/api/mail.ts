import request from '@/utils/http'
import type { MailLanguage, MailPage, MailResult } from './mailRecord'

export type MailFlag = 0 | 1
export type MailHealthStatus = 'NORMAL' | 'AVOIDED' | 'TRIAL'
export type AccountOperation = 'create' | 'update'

export interface MailAccount {
  id: string
  name: string
  groupId: string
  groupName: string
  username: string
  passwordSet: boolean
  fromAddress: string
  fromName: string | null
  replyTo: string | null
  host: string
  port: number
  sslEnabled: MailFlag
  starttls: MailFlag
  priority: number
  enabled: MailFlag
  healthStatus: MailHealthStatus
  failCount: number
  nextRetryTime: string | null
  remark: string | null
  createTime: string
  updateTime: string
}

export interface MailGroupQuery {
  page?: number
  size?: number
  name?: string
  createTimeStart?: string
  createTimeEnd?: string
  updateTimeStart?: string
  updateTimeEnd?: string
}

export interface MailAccountQuery extends MailGroupQuery {
  groupId?: string
  healthStatus?: MailHealthStatus
  enabled?: MailFlag
}

export interface MailAccountSaveCommand {
  name: string
  groupId: string
  username: string
  /** Write-only. Omit on update to preserve the current credential. */
  password?: string
  fromAddress: string
  fromName: string
  replyTo: string | null
  host: string
  port: number
  sslEnabled: MailFlag
  starttls: MailFlag
  priority: number
  remark: string | null
}

export interface MailProvider {
  domains: string[]
  host: string
  port: number
  sslEnabled: MailFlag
  starttls: MailFlag
}

export interface MailGroupOption {
  id: string
  name: string
  active: MailFlag
}

export interface MailGroup extends MailGroupOption {
  sort: number
  accountCount: number
  remark: string | null
  createTime: string
  updateTime: string
}

export interface MailGroupSaveCommand {
  name: string
  active: MailFlag
  sort: number
  remark: string | null
}

export function fetchMailAccountPage(params: MailAccountQuery) {
  return request.get<MailPage<MailAccount>>({ url: '/api/mail-account/page', params })
}

export function fetchMailAccountGet(id: string) {
  return request.get<MailAccount>({ url: '/api/mail-account/get', params: { id } })
}

export function fetchMailAccountProviders() {
  return request.get<MailProvider[]>({ url: '/api/mail-account/providers' })
}

export function fetchMailAccountCreate(data: MailAccountSaveCommand & { enabled: MailFlag }) {
  return request.post<string>({ url: '/api/mail-account/create', data })
}

export function fetchMailAccountUpdate(data: MailAccountSaveCommand & { id: string }) {
  return request.put<boolean>({ url: '/api/mail-account/update', data })
}

export function fetchMailAccountDelete(id: string) {
  return request.del<boolean>({ url: '/api/mail-account/delete', params: { id } })
}

export function fetchMailAccountDeleteBatch(ids: string[]) {
  return request.del<boolean>({
    url: '/api/mail-account/delete-batch',
    params: { ids },
    paramsSerializer: { indexes: null }
  })
}

export function fetchMailAccountUpdateEnabled(id: string, enabled: MailFlag) {
  return request.put<boolean>({
    url: `/api/mail-account/update-enabled?id=${encodeURIComponent(id)}&enabled=${enabled}`
  })
}

export function fetchMailAccountTest(id: string, toEmail: string, language: MailLanguage) {
  return request.post<MailResult>({
    url: '/api/mail-account/test',
    showErrorMessage: false,
    data: { id, toEmail, language },
    timeout: 60000
  })
}

export function fetchMailGroupPage(params: MailGroupQuery) {
  return request.get<MailPage<MailGroup>>({ url: '/api/mail-group/page', params })
}

export function fetchMailGroupList() {
  return request.get<MailGroup[]>({ url: '/api/mail-group/list' })
}

export function fetchMailGroupOptions(operation: AccountOperation) {
  return request.get<MailGroupOption[]>({ url: '/api/mail-group/options', params: { operation } })
}

export function fetchMailGroupCreate(data: MailGroupSaveCommand) {
  return request.post<string>({ url: '/api/mail-group/create', data })
}

export function fetchMailGroupUpdate(
  data: Omit<MailGroupSaveCommand, 'active'> & { id: string; active?: MailFlag }
) {
  return request.put<boolean>({ url: '/api/mail-group/update', data })
}

export function fetchMailGroupSetActive(id: string, active: MailFlag) {
  return request.put<boolean>({
    url: `/api/mail-group/update-enabled?id=${encodeURIComponent(id)}&active=${active}`
  })
}

export function fetchMailGroupDelete(id: string) {
  return request.del<boolean>({ url: '/api/mail-group/delete', params: { id } })
}

export function fetchMailGroupDeleteBatch(ids: string[]) {
  return request.del<boolean>({
    url: '/api/mail-group/delete-batch',
    params: { ids },
    paramsSerializer: { indexes: null }
  })
}
