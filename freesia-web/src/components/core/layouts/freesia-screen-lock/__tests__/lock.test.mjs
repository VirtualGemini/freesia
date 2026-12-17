import assert from 'node:assert/strict'
import { resolveObjectURL } from 'node:buffer'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { compileFunction } from 'node:vm'

const require = createRequire(import.meta.url)
const { JSDOM } = require(process.env.MAIL_TEMPLATE_JSDOM || 'jsdom')
const { window } = new JSDOM('<main></main>', {
  pretendToBeVisual: true,
  url: 'https://app.invalid/'
})
for (const key of [
  'window',
  'document',
  'Node',
  'Element',
  'SVGElement',
  'HTMLElement',
  'HTMLInputElement',
  'FocusEvent',
  'getComputedStyle',
  'MutationObserver',
  'requestAnimationFrame'
]) {
  Object.defineProperty(globalThis, key, { configurable: true, value: window[key] })
}
const vue = require('vue')
const { parse, compileScript } = require('@vue/compiler-sfc')
const ts = require('typescript')
const { ElForm, ElFormItem, ElButton, ElInput, ElIcon, ElAvatar } = require('element-plus')

function loadLock(store, bus, messages, readAvatar) {
  const url = new URL('../index.vue', import.meta.url)
  const source = readFileSync(url, 'utf8')
  const { descriptor } = parse(source, { filename: url.pathname })
  const script = compileScript(descriptor, {
    id: 'lock',
    inlineTemplate: true,
    templateOptions: { transformAssetUrls: false }
  }).content
  const transpile = (source) =>
    ts.transpileModule(source, {
      compilerOptions: {
        target: ts.ScriptTarget.ES2022,
        module: ts.ModuleKind.CommonJS,
        esModuleInterop: true
      }
    }).outputText
  const mocks = {
    '@/api/profile': { readAvatar },
    '@/utils/http/browser-session': { browserSessionId: vue.ref('session-a') },
    '@/utils/sys': { mittBus: bus },
    '@/store/modules/user': { useUserStore: () => store },
    '@/utils/sys/logger': { logger: { error: assert.fail } },
    'vue-i18n': { useI18n: () => ({ t: (key) => key }) }
  }
  const resolve = (key) => mocks[key] ?? require(key)
  const hook = new URL('../../../../../hooks/core/useAvatarImage.ts', import.meta.url)
  mocks['@/hooks/core/useAvatarImage'] = {}
  compileFunction(transpile(readFileSync(hook, 'utf8')), ['require', 'exports'])(
    resolve,
    mocks['@/hooks/core/useAvatarImage']
  )
  const exports = {}
  const auto = ['ref', 'reactive', 'computed', 'watch', 'onMounted', 'onUnmounted', 'nextTick']
  compileFunction(transpile(script), ['require', 'exports', 'storeToRefs', 'ElMessage', ...auto])(
    resolve,
    exports,
    vue.toRefs,
    { error: (message) => messages.push(message) },
    ...auto.map((key) => vue[key])
  )
  return exports.default
}

function mountLock(t, store, bus, messages, readAvatar) {
  const app = vue.createApp(loadLock(store, bus, messages, readAvatar))
  for (const component of [ElForm, ElFormItem, ElButton, ElInput, ElIcon, ElAvatar])
    app.component(component.name, component)
  app.component('ElDialog', ({ modelValue }, { slots }) => (modelValue ? slots.default() : null))
  app.directive('ripple', {})
  app.config.globalProperties.$t = (key) => key
  app.mount('main')
  t.after(() => app.unmount())
}

const avatarPath =
  '/api/account/avatar/019ba000-0000-7000-8000-000000000044/019ba000-0000-7000-8000-000000000047'
const flush = () => new Promise((resolve) => setImmediate(resolve))

test('a restored cover uses the current avatar or initials, never the previous image', async (t) => {
  const bus = require('mitt')()
  const store = vue.reactive({
    info: { userName: 'Example', nickname: '张三', avatar: avatarPath },
    isLock: true
  })
  mountLock(t, store, bus, [], async (source) => {
    if (source !== avatarPath) throw new Error('Not found')
    return new Blob(['restored image'], { type: 'image/png' })
  })
  await flush()
  const avatar = document.querySelector('.unlock-content .el-avatar')
  const src = avatar.querySelector('img').src
  assert.equal(await resolveObjectURL(src).text(), 'restored image')
  bus.emit('fileDeleted', avatarPath.split('/').at(-1))
  await vue.nextTick()
  assert.equal(avatar.querySelector('img'), null)
  assert.equal(avatar.textContent, '张')
  store.info = { userName: 'Other', avatar: avatarPath.replace(/47$/, '48') }
  await flush()
  assert.equal(avatar.querySelector('img'), null)
  assert.equal(avatar.textContent, 'O')
  store.info = { userName: 'New' }
  await vue.nextTick()
  assert.equal(avatar.textContent, 'N')
})

test('manual lock only covers the page and releases it on a matching local password', async (t) => {
  const { createScreenLock } = require('../../../../../store/modules/screen-lock.ts')
  const screen = createScreenLock(() => window.sessionStorage)
  screen.restore('session-a')
  let pending
  const store = vue.reactive({
    info: { userName: 'Example', avatar: avatarPath },
    isLock: screen.isLock,
    lockScreen: (password) => (pending = screen.lock(password)),
    unlockScreen: (password) => (pending = screen.unlock(password)),
    logOut: assert.fail
  })
  const messages = []
  const bus = require('mitt')()
  const onUnlock = t.mock.fn()
  bus.on('screenUnlocked', onUnlock)
  const read = t.mock.fn(async () => new Blob(['account image'], { type: 'image/png' }))
  mountLock(t, store, bus, messages, read)
  assert.equal(read.mock.callCount(), 0)
  async function submit(value) {
    const input = document.querySelector('input')
    input.value = value
    input.dispatchEvent(new window.Event('input', { bubbles: true }))
    await vue.nextTick()
    document.querySelector('form').dispatchEvent(new window.Event('submit', { cancelable: true }))
    await new Promise((resolve) => setImmediate(resolve))
    await pending
    await vue.nextTick()
  }
  bus.emit('openLockScreen')
  await flush()
  const src = document.querySelector('img').src
  assert.match(src, /^blob:/)
  assert.equal(await resolveObjectURL(src).text(), 'account image')
  assert.equal(read.mock.calls[0].arguments[0], avatarPath)
  await submit('local')
  assert.equal(document.querySelector('.unlock-content img').src, src)
  assert.equal(read.mock.callCount(), 1)
  assert.equal(store.isLock, true)
  for (const event of [
    ...['contextmenu', 'selectstart', 'dragstart'].map(
      (name) => new window.Event(name, { cancelable: true })
    ),
    ...[
      { key: 'F5' },
      { key: 'F12' },
      { key: 'r', ctrlKey: true },
      { key: 'i', ctrlKey: true, shiftKey: true },
      { key: '¬', altKey: true }
    ].map((init) => new window.KeyboardEvent('keydown', { ...init, cancelable: true }))
  ]) {
    assert.equal(document.dispatchEvent(event), true, event.key || event.type)
  }
  await submit('wrong')
  assert.deepEqual(messages, ['lockScreen.pwdError'])
  assert.equal(store.isLock, true)
  await submit('local')
  assert.equal(store.isLock, false)
  assert.equal(resolveObjectURL(src), undefined)
  // Synthetic events may exercise the UI but must not report real activity.
  assert.equal(onUnlock.mock.callCount(), 0)
  assert.equal(window.sessionStorage.length, 0)
  assert.equal(document.querySelector('form'), null)
})
