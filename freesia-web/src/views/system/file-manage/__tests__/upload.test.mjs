import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { compileFunction } from 'node:vm'

const require = createRequire(import.meta.url)
const { JSDOM } = require(process.env.MAIL_TEMPLATE_JSDOM || 'jsdom')
const win = new JSDOM('', { pretendToBeVisual: true }).window
for (const key of [
  'window',
  'document',
  'Node',
  'Element',
  'SVGElement',
  'HTMLElement',
  'File',
  'requestAnimationFrame',
  'cancelAnimationFrame'
]) {
  Object.defineProperty(globalThis, key, { configurable: true, value: win[key] })
}
const vue = require('vue')
const { ElIcon, ElUpload } = require('element-plus')
const { createApp, h, nextTick } = vue
const { parse, compileScript } = require('@vue/compiler-sfc')
const ts = require('typescript')
const zh = require('../../../../locales/langs/zh.json')
const url = new URL('../index.vue', import.meta.url)
const descriptor = parse(readFileSync(url, 'utf8'), { filename: url.pathname }).descriptor
const script = compileScript(descriptor, { id: 'files', inlineTemplate: true }).content
const { outputText } = ts.transpileModule(script, {
  compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS }
})
class HttpError extends Error {
  constructor(httpStatus, code, abnormal = false) {
    super('Not an upload message')
    Object.assign(this, { httpStatus, code, abnormal })
  }
  toLogData() {
    return { code: this.code }
  }
}
const flush = () => new Promise((resolve) => setImmediate(resolve))

// Use the real single-file picker so that replacing a selection exercises its limit handling.
async function open(t, replies, { putStatus = 200, direct = true } = {}) {
  const calls = [],
    sent = [],
    messages = [],
    logs = []
  const noop = () => {}
  const imports = {
    vue,
    'vue-i18n': { useI18n: () => ({ t: (key) => key.split('.').reduce((v, k) => v[k], zh) }) },
    '@vueuse/core': { useMediaQuery: noop },
    '@/hooks/core/useAuth': { useAuth: () => ({ hasAuth: (k) => k === 'system:file:upload' }) },
    '@/hooks/core/useSearchBarVisibility': { useSearchBarVisibility: () => vue.ref(false) },
    '@/hooks/core/useTable': { useTable: () => ({ cancelRequest: noop, clearData: noop }) },
    '@/utils/http/browser-session': { browserSessionId: vue.ref('demo') },
    '@/utils/http/error': { HttpError },
    '@/utils/sys/logger': { logger: { debug: noop, error: (key) => logs.push(key) } },
    'element-plus': {
      ElMessage: { success: (s) => messages.push(s), error: (s) => messages.push(s) },
      ElButton: ({ disabled }, { slots }) => h('button', { disabled }, slots.default()),
      ElIcon,
      ElUpload
    },
    '@element-plus/icons-vue': { Upload: noop },
    '@/api/file': {
      async fetchFileUpload(file) {
        sent.push(file.name)
        return replies.shift()
      },
      directUploadAvailable: async () => true,
      async requestDirectUpload() {
        calls.push('apply')
        return { id: `id${calls.length}`, url: 'storage' }
      },
      async completeDirectUpload(id) {
        calls.push(id)
        const result = replies.shift()
        if (result instanceof Error) throw result
        return result
      }
    }
  }
  const fetch = async (_, options) => {
    calls.push(options.method)
    sent.push(options.body.name)
    return { status: putStatus, ok: putStatus === 200 }
  }
  const exports = {}
  const auto = [
    'ref',
    'computed',
    'watch',
    'onMounted',
    'onBeforeUnmount',
    'onActivated',
    'onDeactivated',
    'h'
  ]
  compileFunction(outputText, ['require', 'exports', 'fetch', ...auto], { filename: url.pathname })(
    (key) => imports[key] ?? {},
    exports,
    fetch,
    ...auto.map((key) => vue[key])
  )
  const app = createApp(exports.default)
  const root = document.createElement('main')
  t.after(() => app.unmount())
  app.directive('ripple', {})
  for (const name of [
    'ElOption',
    'ElSelect',
    'FreesiaSearchBar',
    'FreesiaTable',
    'ElDescriptionsItem',
    'ElDescriptions'
  ])
    app.component(name, noop)
  const container = (_, { slots }) => h('div', slots.default?.() ?? slots.left?.())
  for (const name of ['ElCard', 'ElSpace', 'FreesiaTableHeader']) app.component(name, container)
  app.component('ElDialog', (p, { slots }) =>
    p.modelValue ? h('aside', [slots.default(), slots.footer()]) : null
  )
  app.component('ElCheckbox', (p) =>
    h('button', { onClick: () => p['onUpdate:modelValue'](true) }, 'S3')
  )
  app.mount(root)
  root.querySelector('button').click()
  await flush()
  if (direct) root.querySelector('aside button').click()
  const select = (name = 'x.txt') => {
    const input = root.querySelector('input[type=file]')
    Object.defineProperty(input, 'files', {
      configurable: true,
      value: [new win.File(['x'], name)]
    })
    input.dispatchEvent(new win.Event('change'))
  }
  select()
  await nextTick()
  const submit = () => root.querySelector('aside > button:last-child')
  return {
    calls,
    sent,
    messages,
    logs,
    select,
    submit,
    click: async () => {
      submit().click()
      await flush()
    }
  }
}

const unknown = '暂时无法确认是否上传成功，请重试。'
const success = { id: 'registered' }
test('a regular upload needs a file ID before it reports success and closes the dialog', async (t) => {
  const page = await open(t, [null, { id: '  ' }, { id: true }, success], { direct: false })
  for (let i = 1; i <= 3; i++) {
    await page.click()
    assert.deepEqual(page.messages, Array(i).fill(zh.httpMsg.saveUnknown))
    assert.equal(page.submit().textContent, '上传')
    assert.equal(page.sent.length, i)
  }
  await page.click()
  assert.equal(page.messages.at(-1), '上传成功。')
  assert.equal(page.submit(), null)
})

test('unconfirmed completion waits for the user and retries the same ticket without another PUT', async (t) => {
  const page = await open(t, [
    new HttpError(503, 13008),
    new HttpError(502, 13006),
    new HttpError(403, 403, true),
    null,
    success
  ])
  for (let i = 1; i <= 4; i++) {
    await page.click()
    assert.equal(page.submit().textContent, '重试')
    assert.deepEqual(page.messages, Array(i).fill(unknown))
    assert.deepEqual(page.calls, ['apply', 'PUT', ...Array(i).fill('id1')])
  }
  await page.click()
  assert.equal(page.submit(), null)
  assert.equal(page.messages.at(-1), '上传成功。')
  assert.deepEqual(page.calls, ['apply', 'PUT', ...Array(5).fill('id1')])
})

for (const [status, code] of [
  [409, 13017],
  [410, 13016],
  [404, 13002],
  [409, 13009],
  [503, 13004],
  [502, 13007],
  [403, 403]
]) {
  test(`a confirmed ${code} after a lost reply discards the ticket and permits a fresh upload`, async (t) => {
    const page = await open(t, [new Error('offline'), new HttpError(status, code), success])
    await page.click()
    await page.click()
    assert.deepEqual(page.messages, [
      unknown,
      status === 403 ? '权限不足，请联系管理员。' : '上传失败。'
    ])
    assert.equal(page.submit().textContent, '上传')
    if (code === 13017) assert.equal(page.logs.at(-1), 'uploadIncomplete')
    await page.click()
    assert.deepEqual(page.calls, ['apply', 'PUT', 'id1', 'id1', 'apply', 'PUT', 'id5'])
  })
}

test('pending completion keeps Upload disabled until the server replies', async (t) => {
  let finish
  const reply = new Promise((resolve) => (finish = resolve))
  const page = await open(t, [reply])
  await page.click()
  assert.equal(page.submit().textContent, '上传')
  assert.equal(page.submit().disabled, true)
  await page.click()
  assert.deepEqual(page.calls, ['apply', 'PUT', 'id1'])
  assert.deepEqual(page.messages, [])
  finish(success)
  await flush()
  assert.deepEqual(page.messages, ['上传成功。'])
})

test('a storage PUT rejection is not a user permission denial', async (t) => {
  const page = await open(t, [], { putStatus: 403 })
  await page.click()
  assert.deepEqual(page.messages, ['上传失败。'])
  assert.equal(page.submit().textContent, '上传')
  assert.deepEqual(page.calls, ['apply', 'PUT'])
})

test('selecting another file cancels the old retry', async (t) => {
  const page = await open(t, [new HttpError(503, 503), success])
  await page.click()
  assert.equal(page.submit().textContent, '重试')
  page.select('other.txt')
  await nextTick()
  assert.equal(page.submit().textContent, '上传')
  await page.click()
  assert.deepEqual(page.calls, ['apply', 'PUT', 'id1', 'apply', 'PUT', 'id4'])
  assert.deepEqual(page.sent, ['x.txt', 'other.txt'])
})
