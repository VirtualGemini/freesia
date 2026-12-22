import request from '@/utils/http'

export type MailLanguage = 'zh' | 'en'
export type MailTemplateKind = 'SYSTEM' | 'CUSTOM'

export interface MailTemplatePreviewSample {
  username: string
  code: string
  appName: string
  validityMinutes: number
}

export interface MailTemplate {
  id: string
  name: string
  /** 兼容旧字段：等同 sendType */
  type: string
  language: MailLanguage
  /** Stable sending purpose from metadata. */
  sendType: string
  /** 模板类型：SYSTEM / CUSTOM */
  templateType: MailTemplateKind
  subject: string
  /** 仅详情(get)返回 */
  content?: string
  enabled: number
  sort: number
  remark: string | null
  createTime: string | null
  updateTime: string | null
}

export interface MailTemplateQuery {
  page?: number
  size?: number
  name?: string
  language?: MailLanguage
  sendType?: string
  templateType?: MailTemplateKind
  enabled?: number
  remark?: string
  createTimeStart?: string
  createTimeEnd?: string
  updateTimeStart?: string
  updateTimeEnd?: string
}

export interface MailTemplatePageResult {
  records: MailTemplate[]
  total: number
  page: number
  size: number
  pages: number
}

export interface MailTemplateMetadata {
  sendTypes: string[]
  templateTypes: MailTemplateKind[]
  variables: string[]
  languages: MailLanguage[]
  previewSample: MailTemplatePreviewSample
}

export interface MailTemplateSaveCommand {
  id?: string
  name: string
  language: MailLanguage
  /** Both purpose and language are immutable on existing custom templates. */
  sendType: string
  templateType?: 'CUSTOM'
  subject?: string
  copyFromId?: string
  enabled?: number
  sort?: number
  remark?: string
}

export function fetchMailTemplatePage(params: MailTemplateQuery) {
  return request.get<MailTemplatePageResult>({
    url: '/api/mail-template/page',
    params
  })
}

export function fetchMailTemplateMetadata() {
  return request.get<MailTemplateMetadata>({
    url: '/api/mail-template/metadata'
  })
}

export function fetchMailTemplateGet(id: string) {
  return request.get<MailTemplate & { content: string }>({
    url: '/api/mail-template/get',
    params: { id }
  })
}

export function fetchMailTemplateCreate(data: MailTemplateSaveCommand) {
  return request.post<string>({
    url: '/api/mail-template/create',
    data
  })
}

export function fetchMailTemplateUpdate(data: MailTemplateSaveCommand) {
  return request.put<boolean>({
    url: '/api/mail-template/update',
    data
  })
}

export function fetchMailTemplateUpdateContent(data: { id: string; content: string }) {
  return request.put<boolean>({
    url: '/api/mail-template/update-content',
    data
  })
}

export function fetchMailTemplateDelete(id: string) {
  return request.del<boolean>({
    url: '/api/mail-template/delete',
    params: { id }
  })
}

export function fetchMailTemplateDeleteBatch(ids: string[]) {
  return request.del<boolean>({
    url: '/api/mail-template/delete-batch',
    params: { ids },
    paramsSerializer: { indexes: null }
  })
}

export function fetchMailTemplateUpdateEnabled(id: string, enabled: number) {
  return request.put<boolean>({
    url: `/api/mail-template/update-enabled?id=${encodeURIComponent(id)}&enabled=${enabled}`
  })
}

export type MailTemplateExample = Pick<MailTemplate, 'sendType' | 'language' | 'subject'> & {
  content: string
}
export interface RenderedMailExample {
  subject: string
  html: string
  text: string
}

export function fetchBuiltinTemplate(sendType: string, language: MailLanguage) {
  return request.get<MailTemplate & { content: string }>({
    url: '/api/mail-template/builtin',
    params: { sendType, language }
  })
}
export function previewMailTemplate(data: MailTemplateExample) {
  return request.post<RenderedMailExample>({ url: '/api/mail-template/preview', data })
}
