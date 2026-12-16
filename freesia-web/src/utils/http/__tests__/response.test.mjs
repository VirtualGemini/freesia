import assert from 'node:assert/strict'
import { test } from 'node:test'
import { createRequire } from 'node:module'
import { readFileSync } from 'node:fs'
import { compileFunction } from 'node:vm'
import { errorEnvelope, unknownResult } from '../response.ts'

const trace = 'test-trace-1234'
const value = (code, msg) => ({ code, msg, data: null })
test('only an application rejection can supply a business message or authorize the 10002 retry', () => {
  for (const [status, code] of [
    [400, 400],
    [400, 12006],
    [401, 10002],
    [401, 10003],
    [409, 13017],
    [403, 10112],
    [503, 10113],
    [400, 10114],
    [503, 10115],
    [410, 13016],
    [503, 12010]
  ]) {
    const body = value(code, 'Please check the settings.')
    assert.equal(errorEnvelope(body, status, trace)?.code, code)
    assert.equal(errorEnvelope(body, status, trace)?.msg, body.msg)
  }
  for (const [status, body, id] of [
    [200, value(10002, 'error'), trace],
    [401, value(10002, 'error')],
    [401, value(10002, 'error'), 'wrong trace'],
    [503, value(10002, 'error'), trace],
    [500, value(99999, 'error'), trace],
    [401, { ...value(10002, 'error'), extra: true }, trace],
    [400, value(400, 'unexpected\nresponse'), trace],
    [400, { code: 400, msg: 'raw' }, trace]
  ]) {
    assert.equal(errorEnvelope(body, status, id), undefined)
  }
})

test('an unconfirmed write, deletion, code or login is not a failed read', () => {
  for (const [method, url, key] of [
    ['POST', '/api/account/deletion-preview', 'networkError'],
    ['GET', '/api/file/get', 'networkError'],
    ['PUT', '/api/account/language', 'saveUnknown'],
    ['DELETE', '/api/mail-template/delete-batch?ids=example', 'deleteUnknown'],
    ['POST', '/api/auth/login-code/send', 'codeUnknown'],
    ['POST', '/api/auth/forgot-password/code', 'codeUnknown'],
    ['POST', '/api/auth/forgot-password/reset', 'recoveryUnknown'],
    ['POST', '/api/auth/login', 'loginBusy'],
    ['POST', '/api/mail-template/preview', 'networkError'],
    ['POST', '/api/account/security/email/rebind/send-code', 'codeUnknown']
  ]) {
    assert.equal(unknownResult(method, url), key)
  }
})

test('proxy text and URL parameters stay out of prompts and logs; session logging does not duplicate a later toast', () => {
  const url = new URL('../error.ts', import.meta.url)
  const require = createRequire(url)
  const ts = require('typescript')
  const { outputText } = ts.transpileModule(readFileSync(url, 'utf8'), {
    compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS }
  })
  const logs = [],
    notices = []
  const external = {
    '@/locales': { $t: (key) => key },
    '@/utils/sys/logger': {
      reportFields: (fields) => fields,
      logger: { error: (...args) => logs.push(args), warn: (...args) => logs.push(args) }
    }
  }
  const api = {}
  compileFunction(outputText, ['require', 'exports', 'ElMessage'])(
    (key) => external[key] ?? require(key),
    api,
    { error: (s) => notices.push(s) }
  )
  const bad = api.responseError(
    { msg: 'internal text' },
    502,
    trace,
    'PUT',
    '/api/account/profile?name=private'
  )
  api.showError(bad, false)
  api.showError(bad)
  assert.deepEqual(notices, ['httpMsg.saveUnknown'])
  assert.equal(logs.length, 1)
  assert.doesNotMatch(JSON.stringify(logs), /internal text|private/)
  const denied = api.responseError(value(403, 'internal text'), 403, trace, 'GET', '/api/file/get')
  assert.equal(denied.message, 'httpMsg.forbidden')
  for (const message of ['权限不足，请联系管理员。', '授予权限超出自身可授予范围。']) {
    const scope = api.responseError(
      value(10011, message),
      403,
      trace,
      'PUT',
      '/api/account/1/roles'
    )
    api.showError(scope)
    assert.equal(notices.at(-1), message)
    assert.equal(logs.at(-1)[0], 'roleScopeDenied')
    assert.equal(logs.at(-1)[1].traceId, trace)
    assert.doesNotMatch(JSON.stringify(logs), /权限不足|授予权限/)
  }
  for (const status of [404, 405, 406, 409, 413, 415, 429, 500, 502, 503, 504]) {
    assert.notEqual(
      api.responseError(value(status, 'internal text'), status, trace, 'GET', '/api/file/get')
        .message,
      'internal text'
    )
  }
  assert.equal(
    api.responseError(
      value(12006, 'Enter a subject.'),
      400,
      trace,
      'PUT',
      '/api/mail-template/update'
    ).message,
    'Enter a subject.'
  )
})
