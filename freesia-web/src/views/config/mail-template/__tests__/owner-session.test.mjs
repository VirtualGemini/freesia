import assert from 'node:assert/strict'
import { test } from 'node:test'
import { createRequire } from 'node:module'
import { readFileSync } from 'node:fs'
import { compileFunction } from 'node:vm'

const require = createRequire(import.meta.url)
const { JSDOM } = require(process.env.MAIL_TEMPLATE_JSDOM || 'jsdom')
const win = new JSDOM('<main></main>', { url: 'https://app.invalid/' }).window
win.setTimeout = setTimeout
win.clearTimeout = clearTimeout
for (const name of [
  'window',
  'document',
  'Node',
  'SVGElement',
  'Element',
  'HTMLElement',
  'sessionStorage'
]) {
  Object.defineProperty(globalThis, name, {
    configurable: true,
    value: name === 'window' ? win : win[name]
  })
}
const { computed, createApp, h, nextTick, reactive, ref, watch } = require('vue')
const { parse, compileScript } = require('@vue/compiler-sfc')
const ts = require('typescript')
const account = reactive({ activeUserId: 'owner-a' })
const fenceKey = 'freesia-admin-logout-signal'
let fenceReads = 0
let logoutReply
let loginReply
let nextSession = 'session-a'
const getItem = win.localStorage.getItem.bind(win.localStorage)
Object.defineProperty(globalThis, 'localStorage', {
  configurable: true,
  value: {
    getItem(key) {
      if (key === fenceKey && ++fenceReads > 100) {
        throw new Error('Unbounded reactive session-fence reads')
      }
      return getItem(key)
    },
    setItem: win.localStorage.setItem.bind(win.localStorage)
  }
})
Object.defineProperty(globalThis, 'navigator', {
  configurable: true,
  value: { locks: { request: (_name, _options, callback) => callback() } }
})
Object.defineProperty(globalThis, 'BroadcastChannel', { configurable: true, value: undefined })
Object.defineProperty(globalThis, 'fetch', {
  configurable: true,
  value: async (url) => {
    if (url.pathname.endsWith('/logout')) return logoutReply
    if (loginReply) return loginReply
    return response({
      token: 'synthetic-memory-only-token',
      sessionId: nextSession,
      accessExpiresAt: '2099-01-01T00:00:00Z',
      sessionExpiresAt: '2099-01-02T00:00:00Z'
    })
  }
})
const response = (data) => ({
  ok: true,
  headers: { get: () => null },
  json: async () => ({ code: 200, msg: 'OK', data })
})
const external = {
  '@/locales': { __esModule: true, default: { global: { locale: 'zh' } }, $t: (key) => key },
  '@/utils/storage/storage-config': { StorageConfig: { LOGOUT_SIGNAL_KEY: fenceKey } },
  'vue-i18n': { useI18n: () => ({ t: (k) => k }) },
  '@/utils/sys/logger': { logger: { error() {} } },
  './error': {
    showError() {},
    HttpError: class extends Error {
      constructor(message, code, options) {
        super(message)
        Object.assign(this, { code }, options)
      }
    }
  },
  '@/store/modules/user': { useAccountStore: () => account }
}
function load(file) {
  const url = new URL(file, import.meta.url)
  const source = readFileSync(url, 'utf8').replace('import.meta.env.VITE_API_URL', 'undefined')
  const code = file.endsWith('.vue')
    ? compileScript(parse(source, { filename: url.pathname }).descriptor, {
        id: 'test-mail-owner',
        inlineTemplate: true
      }).content
    : source
  const { outputText } = ts.transpileModule(code, {
    compilerOptions: {
      target: ts.ScriptTarget.ES2022,
      module: ts.ModuleKind.CommonJS,
      esModuleInterop: true
    }
  })
  const exports = {}
  const localRequire = createRequire(url)
  compileFunction(outputText, ['require', 'exports'], { filename: url.pathname })(
    (key) => (key in external ? external[key] : localRequire(key)),
    exports
  )
  return exports
}
// Keep the real session module, including JSON fence synchronization and Vue refs.
const session = load('../../../../utils/http/browser-session.ts')
external['@/utils/http/browser-session'] = session
const drafts = load('../use-tab-drafts.ts')
external['./use-tab-drafts'] = drafts
const { useMailOwner, useTabDrafts } = drafts
const flush = async () => {
  await nextTick()
  await new Promise((resolve) => setTimeout(resolve, 0))
  await nextTick()
}

test('real session synchronization stays bounded across route and draft owner consumers', async () => {
  await session.loginBrowserSession('/api/auth/login', {})
  const root = document.createElement('div')
  document.body.append(root)
  const errors = []
  let owners
  let pageSetups = 0
  const Inner = {
    setup() {
      ++pageSetups
      const owner = (owners = useMailOwner())
      const store = useTabDrafts()
      const live = computed(() => store.live())
      const input = ref('private-input')
      watch(
        live,
        (value) => {
          if (!value) {
            store.close()
            input.value = ''
          }
        },
        { flush: 'sync' }
      )
      return () =>
        live.value
          ? h('textarea', {
              'data-owner': owner.value.session,
              value: input.value,
              onInput: (event) => {
                input.value = event.target.value
              }
            })
          : null
    }
  }
  external['./MailTemplatePage.vue'] = { __esModule: true, default: Inner }
  const app = createApp(load('../index.vue').default)
  app.config.errorHandler = (error) => errors.push(String(error))
  app.config.warnHandler = () => {}
  try {
    app.mount(root)
    await flush()
    assert.deepEqual(errors, [])
    assert.ok(fenceReads < 30, `Unexpected session-fence reads: ${fenceReads}`)
    assert.equal(pageSetups, 1)
    const input = root.querySelector('textarea')
    assert.equal(input?.dataset.owner, 'session-a')
    input.value = 'unsaved-private-input'
    input.dispatchEvent(new win.Event('input', { bubbles: true }))
    await flush()
    const beforeLogout = session.captureSession()
    assert.ok(beforeLogout)
    let rejectLogout
    logoutReply = new Promise((_resolve, reject) => {
      rejectLogout = reject
    })
    const failedLogout = session.logoutBrowserSession()
    await flush()
    assert.equal(session.captureSession(), null)
    assert.throws(() => session.assertSessionNotLoggingOut())
    assert.equal(root.querySelector('textarea'), input)
    assert.equal(input.style.display, 'none')
    rejectLogout(new Error('controlled network failure'))
    await assert.rejects(failedLogout)
    await flush()
    assert.equal(root.querySelector('textarea'), input)
    assert.equal(input.style.display, '')
    assert.equal(input.value, 'unsaved-private-input')
    assert.equal(pageSetups, 1)
    assert.equal(owners.value.session, 'session-a')
    const resumed = session.captureSession()
    assert.ok(resumed)
    assert.notEqual(resumed.epoch, beforeLogout.epoch)
    assert.equal(session.isSameSession(beforeLogout), false)
    let rejectLogin
    loginReply = new Promise((_resolve, reject) => {
      rejectLogin = reject
    })
    const uncertainLogin = session.loginBrowserSession('/api/auth/login', {})
    await flush()
    assert.equal(session.captureSession(), null)
    assert.equal(owners.value.session, '')
    assert.equal(root.querySelector('textarea'), null)
    rejectLogin(new Error('controlled unknown login outcome'))
    await assert.rejects(uncertainLogin)
    await flush()
    assert.equal(session.captureSession(), null)
    assert.equal(owners.value.session, '')
    assert.equal(root.querySelector('textarea'), null)
    loginReply = undefined
    nextSession = 'session-b'
    // The synthetic server intentionally keeps the same token and account.
    await session.loginBrowserSession('/api/auth/login', {})
    await flush()
    assert.equal(owners.value.session, 'session-b')
    assert.equal(root.querySelector('textarea')?.dataset.owner, 'session-b')
    assert.notEqual(root.querySelector('textarea'), input)
    assert.equal(pageSetups, 2)
    session.clearBrowserSession()
    account.activeUserId = ''
    await flush()
    assert.equal(root.querySelector('textarea'), null)
    nextSession = 'session-c'
    await session.loginBrowserSession('/api/auth/login', {})
    account.activeUserId = 'owner-b'
    await flush()
    assert.equal(root.querySelector('textarea')?.dataset.owner, 'session-c')
    assert.notEqual(root.querySelector('textarea'), input)
    assert.equal(pageSetups, 3)
    assert.deepEqual(errors, [])
    assert.ok(fenceReads < 100)
  } finally {
    app.unmount()
    root.remove()
  }
})
