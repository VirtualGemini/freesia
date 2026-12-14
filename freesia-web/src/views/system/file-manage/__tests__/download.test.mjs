import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { test } from 'node:test'
import { compileFunction } from 'node:vm'
import ts from 'typescript'

const id = '019ba000-0000-7000-8000-000000000047'
const { outputText } = ts.transpileModule(
  readFileSync(new URL('../download.ts', import.meta.url), 'utf8'),
  {
    compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS }
  }
)

function browser() {
  const window = { setTimeout: (fn) => fn() }
  window.top = window.self = window
  const session = { user: 'first' }
  const requests = [],
    saved = []
  const document = {
    body: { appendChild() {} },
    createElement: () => ({
      click() {
        saved.push(this.download)
      },
      remove() {}
    })
  }
  const file = {
    blob: new Blob(['test']),
    disposition: `attachment; filename*=UTF-8''${encodeURIComponent('合同.txt')}`
  }
  const imports = {
    '@/utils/http/browser-session': {
      captureSession: () => session.user,
      isSameSession: (user) => user === session.user
    },
    '@/api/file': {
      async fetchFileDownload(key) {
        requests.push(key)
        if (file.denied) throw new Error('Denied')
        return file
      }
    }
  }
  const api = {}
  compileFunction(outputText, ['require', 'exports', 'window', 'document'])(
    (key) => imports[key],
    api,
    window,
    document
  )
  return { open: api.downloadLinkedFile, window, session, requests, saved, file }
}

test('only a file id in a signed-in top-level window starts a download', async () => {
  const b = browser()
  for (const value of [null, [id], 'https://example.invalid/', `${id}?extra`]) await b.open(value)
  b.window.top = {}
  await b.open(id)
  b.window.top = b.window
  b.session.user = null
  await b.open(id)
  assert.deepEqual(b.requests, [])
})

test('a refusal or a change of account before the response cannot save a file', async () => {
  const b = browser()
  b.file.denied = true
  await b.open(id)
  b.file.denied = false
  const pending = b.open(id)
  b.session.user = 'second'
  await pending
  assert.deepEqual(b.requests, [id, id])
  assert.deepEqual(b.saved, [])
})

test('the stable address preserves the original file name without a separate detail request', async () => {
  const b = browser()
  await b.open(id)
  for (const unsafe of ['..%2Fname', 'a%5Cb', '%00', '%zz']) {
    b.file.disposition = `attachment; filename*=UTF-8''${unsafe}`
    await b.open(id)
  }
  assert.deepEqual(b.saved, ['合同.txt', id, id, id, id])
})
