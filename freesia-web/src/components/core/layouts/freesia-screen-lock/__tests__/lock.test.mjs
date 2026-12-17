import assert from 'node:assert/strict'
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
const { ElForm, ElFormItem, ElButton, ElInput, ElIcon } = require('element-plus')

function loadLock(store, bus, messages) {
  const url = new URL('../index.vue', import.meta.url)
  const source = readFileSync(url, 'utf8')
  const { descriptor } = parse(source, { filename: url.pathname })
  const script = compileScript(descriptor, {
    id: 'lock',
    inlineTemplate: true,
    templateOptions: { transformAssetUrls: false }
  }).content
  const { outputText } = ts.transpileModule(script, {
    compilerOptions: {
      target: ts.ScriptTarget.ES2022,
      module: ts.ModuleKind.CommonJS,
      esModuleInterop: true
    }
  })
  const mocks = {
    '@/utils/sys': { mittBus: bus },
    '@/store/modules/user': { useUserStore: () => store },
    '@/utils/sys/logger': { logger: { error: assert.fail } },
    'vue-i18n': { useI18n: () => ({ t: (key) => key }) }
  }
  const exports = {}
  const auto = ['ref', 'reactive', 'computed', 'watch', 'onMounted', 'onUnmounted', 'nextTick']
  compileFunction(outputText, ['require', 'exports', 'storeToRefs', 'ElMessage', ...auto])(
    (key) => mocks[key] ?? require(key),
    exports,
    vue.toRefs,
    { error: (message) => messages.push(message) },
    ...auto.map((key) => vue[key])
  )
  return exports.default
}

test('manual lock only covers the page and releases it on a matching local password', async (t) => {
  const { createScreenLock } = require('../../../../../store/modules/screen-lock.ts')
  const screen = createScreenLock(() => window.sessionStorage)
  screen.restore('session-a')
  let pending
  const store = vue.reactive({
    info: { userName: 'Example' },
    isLock: screen.isLock,
    lockScreen: (password) => (pending = screen.lock(password)),
    unlockScreen: (password) => (pending = screen.unlock(password)),
    logOut: assert.fail
  })
  const messages = []
  const bus = require('mitt')()
  const onUnlock = t.mock.fn()
  bus.on('screenUnlocked', onUnlock)
  const app = vue.createApp(loadLock(store, bus, messages))
  for (const component of [ElForm, ElFormItem, ElButton, ElInput, ElIcon])
    app.component(component.name, component)
  app.component('ElDialog', ({ modelValue }, { slots }) => (modelValue ? slots.default() : null))
  app.directive('ripple', {})
  app.config.globalProperties.$t = (key) => key
  app.mount('main')
  t.after(() => app.unmount())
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
  await vue.nextTick()
  await submit('local')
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
  // Synthetic events may exercise the UI but must not report real activity.
  assert.equal(onUnlock.mock.callCount(), 0)
  assert.equal(window.sessionStorage.length, 0)
  assert.equal(document.querySelector('form'), null)
})
