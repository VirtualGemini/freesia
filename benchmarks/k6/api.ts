import http from 'k6/http'
import { type Template, validateHot } from './hot.ts'
import { type MailPage, validateMail } from './mail.ts'

type Entry = { id: string; httpStatus: number; businessCode: number; result: number }
type Page = { path: string; records: Entry[]; total?: number; current?: number }
type Input = {
  language: string
  owner?: string
  password: string
  writerPassword?: string
  archivePassword?: string
  archiveConfig?: string
  archive?: { period: object; marker: string }
  organization: string
  name: string
  marker: string
  clients: number
  transactions: number
} & (
  | { products?: undefined; mail: true; cases: Record<string, MailPage> }
  | { products?: undefined; mail?: false; cases: Record<string, Page> }
  | { products: Record<string, string>; cases: Record<string, { path: string; records: Template[] }> }
)

export const input: Input = JSON.parse(open('/tmp/input.json'))
export const createGroup = '/mail-group/create'
export const logs = '/log/api/'

export function request(method: string, path: string, token = '', body?: object, marker = 'Setup/1') {
  const headers: Record<string, string> = {
    'X-Freesia-CSRF': '1',
    'Accept-Language': input.language,
    'Content-Type': 'application/json',
    'User-Agent': marker
  }
  if (token) headers.Authorization = token
  return http.request(method, 'http://admin:8080/api' + path, body ? JSON.stringify(body) : null, {
    headers, redirects: 0, timeout: '150s'
  })
}

export function response(res: ReturnType<typeof request>, status = 200, code = status) {
  if (res.status !== status) throw new Error('Unexpected HTTP status: ' + res.status)
  const envelope = JSON.parse(String(res.body))
  if (envelope.code !== code || !envelope.msg || (code !== 200 && envelope.data != null)) {
    throw new Error('Invalid response envelope')
  }
  return envelope.data
}

export function login(userName = 'fixture-reader', password = input.password): string {
  const { token } = response(request('POST', '/auth/login', '', { userName, password }))
  if (!token || typeof token !== 'string') throw new Error('Missing session')
  return token
}

export function validate(res: ReturnType<typeof request>, name: string): string {
  const data = response(res)
  if (input.products) {
    validateHot(data, name, input.cases[name].records, input.products)
    return ''
  }
  if (input.mail) return validateMail(data, input.cases[name])
  const expected = input.cases[name]
  const rows = name === 'detail' ? [data] : data.records
  if (!Array.isArray(rows) || rows.length !== expected.records.length) throw new Error('Wrong page size')
  expected.records.forEach((entry, i) => {
    const row = rows[i]
    if (row.id !== entry.id || row.httpStatus !== entry.httpStatus ||
        row.businessCode !== entry.businessCode || row.result !== entry.result) {
      throw new Error('Wrong order or event')
    }
  })
  if (name === 'detail') return ''
  const more = data.current * 20 < data.total
  const cursor = data.nextCursor
  if (data.total !== expected.total || data.current !== expected.current || data.size !== 20 ||
      (more ? typeof cursor !== 'string' || !cursor : cursor != null)) {
    throw new Error('Wrong paging metadata')
  }
  return cursor || ''
}

export function target(token: string, name: string): string {
  if (input.products) return input.cases[name].path
  if (input.mail) {
    const { path, previous } = input.cases[name]
    if (!previous) return path
    const prior = request('GET', input.cases[previous].path, token)
    return path + '&cursor=' + encodeURIComponent(validate(prior, previous))
  }
  const path = logs + input.cases[name].path
  if (name !== 'cursor') return path
  const first = request('GET', logs + input.cases.latest.path, token)
  return path + '&cursor=' + encodeURIComponent(validate(first, 'latest'))
}
