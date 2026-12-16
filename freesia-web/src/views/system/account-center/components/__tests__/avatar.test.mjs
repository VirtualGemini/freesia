import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { compileFunction } from 'node:vm'

const require = createRequire(import.meta.url)
const { JSDOM } = require(process.env.MAIL_TEMPLATE_JSDOM || 'jsdom')
const win = new JSDOM('').window
for (const key of ['window', 'document', 'Node', 'Element', 'SVGElement', 'HTMLElement']) {
  Object.defineProperty(globalThis, key, { configurable: true, value: win[key] })
}
const vue = require('vue')
const { createApp, h, nextTick } = vue
const { parse, compileScript } = require('@vue/compiler-sfc')
const ts = require('typescript')
const flush = () => new Promise((resolve) => setImmediate(resolve))

function load(source, imports) {
  const { outputText } = ts.transpileModule(source, {
    compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS }
  })
  const exports = {}
  compileFunction(outputText, ['require', 'exports'])((key) => imports[key], exports)
  return exports
}

async function mountEditor(t, { props = {}, available = true, replies = [] } = {}) {
  const saved = [],
    messages = [],
    uploads = []
  const image = new Blob(['crop'], { type: 'image/png' })
  const imports = {
    vue,
    'vue-i18n': { useI18n: () => ({ t: (key) => key }) },
    '@vueuse/core': { useWindowSize: () => ({ width: vue.ref(900) }) },
    'element-plus': {
      ElMessage: { success: (s) => messages.push(s), error: (s) => messages.push(s) }
    },
    '@/utils/http/browser-session': { captureSession: () => ({}), isSameSession: () => true },
    '@/utils/sys/logger': { logger: { error() {} } },
    '@/utils/http': {
      default: {
        get: async () => available,
        post: async ({ data }) => {
          uploads.push(data)
          return replies.shift()
        }
      }
    },
    '@/components/core/media/freesia-cutter-img/index.vue': {
      default: (p) => h('button', { onClick: () => p.onCropped(image) }, 'crop')
    }
  }
  imports['@/api/profile'] = load(
    readFileSync(new URL('../../../../../api/profile.ts', import.meta.url), 'utf8'),
    imports
  )
  const url = new URL('../AvatarEditor.vue', import.meta.url)
  const { descriptor } = parse(readFileSync(url, 'utf8'), { filename: url.pathname })
  const script = compileScript(descriptor, { id: 'avatar', inlineTemplate: true }).content
  const app = createApp(load(script, imports).default, {
    ...props,
    onSaved: (value) => saved.push(value)
  })
  app.component('FreesiaSvgIcon', () => h('svg'))
  app.component('ElButton', (p, { slots }) =>
    h('button', { onClick: p.onClick, disabled: p.disabled }, slots.default())
  )
  app.component('ElDialog', (p, { slots }) => (p.modelValue ? h('aside', slots.default()) : null))
  const root = document.createElement('main')
  t.after(() => app.unmount())
  app.mount(root)
  await flush()
  return { root, image, messages, uploads, saved }
}

const id = '019ba000-0000-7000-8000-000000000047'

test('the avatar is an icon-only dialog trigger in both forms, never a separate text action', async (t) => {
  for (const props of [{}, { accountId: id }]) {
    const { root } = await mountEditor(t, { props })
    const trigger = root.querySelector('button')
    assert.equal(trigger.textContent.trim(), '')
    assert.equal(trigger.type, 'button')
    assert.equal(trigger.getAttribute('aria-haspopup'), 'dialog')
    assert.ok(trigger.getAttribute('aria-label'))
    trigger.click()
    await nextTick()
    assert.ok(root.querySelector('aside'))
  }
})

test('unavailable storage hides the trigger and pending edits prevent opening it', async (t) => {
  const unavailable = await mountEditor(t, { available: false })
  assert.equal(unavailable.root.querySelector('button'), null)
  const { root } = await mountEditor(t, { props: { accountId: id, disabled: true } })
  const trigger = root.querySelector('button')
  assert.equal(trigger.disabled, true)
  trigger.click()
  await nextTick()
  assert.equal(root.querySelector('aside'), null)
})

test('an unconfirmed avatar save keeps the crop until a retry returns a usable path', async (t) => {
  const path = `/api/account/avatar/${id}/${id}`
  const { root, image, messages, uploads, saved } = await mountEditor(t, {
    replies: [null, '/invalid', path]
  })
  root.querySelector('button').click()
  await nextTick()
  root.querySelector('aside button').click()
  for (let i = 1; i <= 2; i++) {
    await flush()
    assert.deepEqual(messages, Array(i).fill('httpMsg.saveUnknown'))
    assert.deepEqual(saved, [])
    const retry = root.querySelector('aside button:last-child')
    assert.equal(retry.textContent, 'pages.system.fileManage.retryAvatar')
    retry.click()
  }
  await flush()
  assert.deepEqual(saved, [path])
  assert.equal(messages.at(-1), 'pages.system.accountCenter.messages.avatarUploadSuccess')
  assert.equal(root.querySelector('aside'), null)
  assert.equal(uploads.length, 3)
  assert.ok(uploads.every((upload) => upload === image))
})

test('a target avatar response must match the account being edited', () => {
  const { isAvatarPath } = load(
    readFileSync(new URL('../../../../../api/profile.ts', import.meta.url), 'utf8'),
    {}
  )
  const account = '019ba000-0000-7000-8000-000000000047'
  const file = '019ba000-0000-7000-8000-000000000014'
  const path = `/api/account/avatar/${account}/${file}`
  assert.equal(isAvatarPath(path, account), true)
  assert.equal(isAvatarPath(path, file), false)
  assert.equal(isAvatarPath(`/api/account/avatar/${account}/image.png`, account), false)
})
