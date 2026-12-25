import request from '@/utils/http'
import type { LogKind, LogPage } from './log'

export interface LogPolicy {
  retentionDays: number
  cleanupDays: number
  cleanupEnabled: boolean
  autoArchive: boolean
  configId: string | null
  lastRun?: string
}
export type PolicySection = 'retention' | 'cleanup' | 'archive'
interface Destination {
  id: string
  name: string
}
export function fetchLogSettings() {
  return request.get<{ policy: LogPolicy; destinations: Destination[]; nextCleanupAt: string }>({
    url: '/api/settings/log'
  })
}
export function saveLogSettings(section: PolicySection, policy: LogPolicy) {
  const { retentionDays, cleanupDays, cleanupEnabled, autoArchive, configId } = policy
  const data = {
    retention: { retentionDays },
    cleanup: { cleanupDays, cleanupEnabled },
    archive: { autoArchive, configId: configId || null }
  }
  return request.put<boolean>({ url: `/api/settings/log/${section}`, data: data[section] })
}
const base = '/api/log/archives'
export interface ArchivePreview {
  destination?: Destination
  configured: boolean
  count: number
  busy: boolean
}
interface Period {
  kind: LogKind
  from: string
  to: string
  deviceTimeZone: string
}
export function previewArchive(params: Period) {
  return request.get<ArchivePreview>({ url: `${base}/preview`, params })
}
export function createArchive(data: Period & { configId: string }) {
  return request.post<string>({ url: base, data })
}
export interface ArchiveJob {
  id: string
  kind: LogKind
  startAt: string
  endAt: string
  configName: string
  actorId?: string
  username?: string
  state: 'QUEUED' | 'RUNNING' | 'DONE' | 'FAILED'
  expected: number
  processed: number
  sizeBytes: number
  createdAt: string
  startedAt?: string | null
  retryAt?: string | null
  retryCount: number
  finishedAt?: string
  failure?: string
}
export interface ArchiveDetail {
  job: ArchiveJob
  volumes: { part: number; records: number; sizeBytes: number; valid: boolean; sha256: string }[]
}
export interface ArchiveFilter {
  current?: number
  size?: number
  id?: string
  kind?: LogKind
  mode?: string
  state?: string
  start?: string
  end?: string
  createdStart?: string
  createdEnd?: string
}
export function fetchArchives(params: ArchiveFilter) {
  return request.get<LogPage<ArchiveJob>>({ url: base, params })
}
export function fetchArchive(id: string) {
  return request.get<ArchiveDetail>({ url: `${base}/${id}` })
}
export function retryArchive(id: string) {
  return request.post<boolean>({ url: `${base}/${id}/retry` })
}
export function downloadArchive(id: string, part: number) {
  return request.get<Blob>({
    url: `${base}/${id}/download`,
    params: { part },
    responseType: 'blob',
    timeout: 0
  })
}
