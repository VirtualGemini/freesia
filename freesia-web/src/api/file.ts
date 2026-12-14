import request from '@/utils/http'

export interface FileRecord {
  id: string
  configId: string
  name: string
  storage: number
  organizationId: string | null
  visibility: 'private' | 'public'
  state: 'READY' | 'DELETING' | 'DELETE_FAILED'
  url: string
  type: string
  size: number
  createBy: string
  uploadTime: string
}

export interface FileQuery {
  page: number
  size: number
  name?: string
  type?: string
  sizeMinBytes?: number
  sizeMaxBytes?: number
  uploadTimeStart?: string
  uploadTimeEnd?: string
}

export interface FilePageResult {
  records: FileRecord[]
  total: number
  page: number
  size: number
  pages: number
}

export interface FileConfig {
  id: string
  name: string
  storage: number
  config: {
    basePath?: string
    host?: string
    hostKey?: string
    port?: number
    mode?: string
    endpoint?: string
    bucket?: string
    region?: string
    enablePathStyleAccess?: boolean
  }
  master: boolean
  enabled: number
  remark: string | null
  createTime: string
  updateTime: string
}

export interface FileConfigQuery {
  page?: number
  size?: number
  name?: string
  storage?: number
  enabled?: number
  createTimeStart?: string
  createTimeEnd?: string
  updateTimeStart?: string
  updateTimeEnd?: string
}

export interface FileConfigPageResult {
  records: FileConfig[]
  total: number
  page: number
  size: number
  pages: number
}

export interface FileConfigSaveCommand {
  id?: string
  name: string
  storage: number
  config: string
  remark?: string
}

export function fetchFileUpload(file: File) {
  // Send the File itself: neither servlet multipart spooling nor a full-file array is required.
  return request.post<FileRecord>({
    url: `/api/file/upload?name=${encodeURIComponent(file.name)}`,
    showErrorMessage: false,
    data: file,
    timeout: 0,
    headers: { 'Content-Type': 'application/octet-stream' }
  })
}

export function directUploadAvailable() {
  return request.get<boolean>({ url: '/api/file/direct/available', showErrorMessage: false })
}

export function requestDirectUpload(file: File) {
  return request.post<{ id: string; url: string; expiresAt: string }>({
    url: '/api/file/direct',
    showErrorMessage: false,
    data: { name: file.name, size: file.size }
  })
}

export function completeDirectUpload(id: string) {
  return request.post<FileRecord>({
    showErrorMessage: false,
    url: `/api/file/direct/complete?id=${encodeURIComponent(id)}`,
    timeout: 0
  })
}

export function requestSignedDownload(id: string) {
  return request.post<{ url: string; expiresAt: string }>({
    url: `/api/file/signed-download?id=${encodeURIComponent(id)}`
  })
}

export function changeVisibility(id: string, visibility: FileRecord['visibility']) {
  return request.put<boolean>({ url: '/api/file/visibility', data: { id, visibility } })
}

export function fetchFileList(params: FileQuery) {
  return request.get<FilePageResult>({
    url: '/api/file/page',
    params
  })
}

export function fetchFileGet(id: string) {
  return request.get<FileRecord>({
    url: '/api/file/get',
    params: { id }
  })
}

export function fetchFileDeleteById(id: string) {
  return request.del<boolean>({
    url: '/api/file/delete',
    params: { id }
  })
}

export function fetchFileDeleteBatch(ids: string[]) {
  return request.del<{ id: string; deleted: boolean; code: number }[]>({
    url: '/api/file/delete-batch',
    params: { ids },
    paramsSerializer: { indexes: null }
  })
}

export function fetchFileTypes() {
  return request.get<string[]>({
    url: '/api/file/types'
  })
}

export async function fetchFileDownload(id: string, preview = false) {
  let disposition = ''
  const blob = await request.get<Blob>({
    url: '/api/file/download',
    params: { id, preview },
    responseType: 'blob',
    timeout: 0,
    transformResponse(data, headers) {
      // Keep error blobs intact for the shared HTTP/session handler.
      disposition = String(headers['content-disposition'] || '')
      return data
    }
  })
  return { blob, disposition }
}

export function fetchFileConfigList(params: FileConfigQuery) {
  return request.get<FileConfigPageResult>({
    url: '/api/file-config/page',
    params
  })
}

export function fetchFileConfigGet(id: string) {
  return request.get<FileConfig>({
    url: '/api/file-config/get',
    params: { id }
  })
}

export function fetchFileConfigCreate(data: FileConfigSaveCommand) {
  return request.post<string>({
    url: '/api/file-config/create',
    data
  })
}

export function fetchFileConfigUpdate(data: FileConfigSaveCommand) {
  return request.put<boolean>({
    url: '/api/file-config/update',
    data
  })
}

export function fetchFileConfigDelete(id: string) {
  return request.del<boolean>({
    url: '/api/file-config/delete',
    params: { id }
  })
}

export function fetchFileConfigDeleteBatch(ids: string[]) {
  return request.del<boolean>({
    url: '/api/file-config/delete-batch',
    params: { ids },
    paramsSerializer: { indexes: null }
  })
}

export function fetchFileConfigSetMaster(id: string) {
  return request.put<boolean>({
    url: `/api/file-config/update-master?id=${encodeURIComponent(id)}`
  })
}

export function fetchFileConfigUpdateEnabled(id: string, enabled: number) {
  return request.put<boolean>({
    url: `/api/file-config/update-enabled?id=${encodeURIComponent(id)}&enabled=${enabled}`
  })
}

export function fetchFileConfigTest(id: string) {
  return request.post<boolean>({
    url: `/api/file-config/test?id=${encodeURIComponent(id)}`
  })
}

export function fetchSupportedFileStorages() {
  return request.get<number[]>({
    url: '/api/file-config/supported-storages'
  })
}
