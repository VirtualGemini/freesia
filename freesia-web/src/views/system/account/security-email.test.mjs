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
const { createApp, h, ref, nextTick } = vue
const { parse, compileScript } = require('@vue/compiler-sfc')
const ts = require('typescript')
const flush = () => new Promise((resolve) => setImmediate(resolve))
const source = (file) => readFileSync(new URL(file, import.meta.url), 'utf8')

async function mountDrawer(t, { email = null, allowed = true, protectedAccount = false } = {}) {
  const calls = [],
    confirmations = [],
    errors = []
  const security = {
    securityEmail: email,
    emailVerifiedAt: email && '2026-01-01',
    securityVersion: 7,
    emailMfaEnabled: !!email,
    totpMfaEnabled: true
  }
  const account = {
    accountId: 'target',
    username: 'target',
    status: '1',
    organizationId: null,
    roles: [],
    roleCodes: protectedAccount ? ['R_SUPER'] : []
  }
  const detail = { account, header: { ...account }, security, profile: { tags: [] } }
  const permissions = ['system:account:update']
  if (allowed) permissions.push('system:account:manage-security-email')
  const imports = {
    vue,
    'vue-i18n': { useI18n: () => ({ t: (key) => key, locale: ref('zh') }) },
    '@vueuse/core': { useWindowSize: () => ({ width: ref(1280) }) },
    'element-plus': {
      ElMessage: { error: (s) => errors.push(s), success() {}, warning() {} },
      ElMessageBox: {
        async confirm() {
          if (!confirmations.shift()) throw new Error('cancel')
          return 'confirm'
        }
      }
    },
    '@/hooks/core/useAuth': {
      useAuth: () => ({ hasAuth: (permission) => permissions.includes(permission) })
    },
    '@/store/modules/user': { useAccountStore: () => ({ activeUserId: 'editor' }) },
    '@/hooks': { useHorizontalDragScroll: () => ({ isDragging: ref(false) }) },
    '@/utils/http/error': { HttpError: Error },
    '@/api/system-manage': {
      async fetchAdminSetSecurityEmail(id, change) {
        calls.push([id, change])
        return {
          changed: true,
          securityVersion: change.securityVersion + 1,
          notification: 'NOT_REQUIRED'
        }
      },
      async fetchUpdateAccountProfile(id, patch) {
        calls.push([id, patch])
        return true
      }
    }
  }
  function load(text) {
    const { outputText } = ts.transpileModule(text, {
      compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS }
    })
    const exports = {}
    compileFunction(outputText, ['require', 'exports'])(
      (key) => imports[key] ?? { default: () => null },
      exports
    )
    return exports
  }
  imports['../profile-fields'] = imports['../../profile-fields'] = load(
    source('../profile-fields.ts')
  )
  imports['../account-profile'] = load(source('./account-profile.ts'))
  const filename = './modules/account-edit-drawer.vue'
  const script = compileScript(parse(source(filename), { filename }).descriptor, {
    id: 'drawer',
    inlineTemplate: true
  }).content
  const app = createApp(load(script).default, { visible: true, detail })
  const box = (_, { slots }) => h('section', [slots.default?.(), slots.footer?.()])
  for (const name of ['ElTabs', 'ElDrawer', 'ElFormItem', 'ElTabPane', 'ElTag'])
    app.component(name, box)
  for (const name of ['ElAlert', 'ElDialog', 'ElCheckbox', 'ElSwitch', 'ElSelect', 'ElOption'])
    app.component(name, () => null)
  app.component('ElForm', {
    setup: (_, { slots, expose }) => {
      expose({
        clearValidate() {},
        async validate() {
          return true
        }
      })
      return () => h('section', slots.default())
    }
  })
  app.component('ElInput', (p) =>
    h('input', {
      value: p.modelValue,
      placeholder: p.placeholder,
      readOnly: p.readonly !== undefined && p.readonly !== false,
      onInput: (e) => p['onUpdate:modelValue']?.(e.target.value)
    })
  )
  app.component('ElButton', (p, { slots }) =>
    h(
      'button',
      { type: p['native-type'] ?? 'button', disabled: p.disabled, onClick: p.onClick },
      slots.default?.()
    )
  )
  const root = document.createElement('main')
  document.body.append(root)
  t.after(() => {
    app.unmount()
    root.remove()
  })
  app.mount(root)
  await flush()
  const button = (key) =>
    [...root.querySelectorAll('button')].find((b) => b.textContent.endsWith('.' + key))
  const input = root.querySelector('input[placeholder*="security.email."]')
  const type = async (field, value) => {
    field.value = value
    field.dispatchEvent(new win.Event('input'))
    await nextTick()
  }
  return {
    input,
    nickname: root.querySelector('input'),
    button,
    security,
    calls,
    errors,
    confirmations,
    type
  }
}

test('inline save never submits a profile draft and the footer never submits an email draft', async (t) => {
  const { input, nickname, button, security, calls, errors, type } = await mountDrawer(t)
  assert.equal(input.readOnly, false)
  assert.match(input.placeholder, /email.placeholder$/)
  assert.equal(button('email.clear').disabled, true)
  await type(input, 'x')
  await type(input, '')
  assert.match(input.placeholder, /email.prompt$/)
  await type(input, 'invalid')
  button('email.save').click()
  await flush()
  assert.equal(errors.length, 1)
  assert.equal(calls.length, 0)
  await type(nickname, 'Draft')
  await type(input, ' New@Example.test ')
  button('email.save').click()
  await flush()
  assert.deepEqual(calls, [['target', { email: 'new@example.test', securityVersion: 7 }]])
  assert.equal(nickname.value, 'Draft')
  assert.equal(input.value, 'new@example.test')
  assert.equal(security.emailVerifiedAt, null)
  assert.equal(security.totpMfaEnabled, true)
  await type(input, 'different@example.test')
  button('editDrawer.save').click()
  await flush()
  assert.deepEqual(calls.slice(1), [['target', { nickname: 'Draft' }]])
  assert.equal(input.value, 'different@example.test')
})

test('empty Save and Clear both require confirmation; a cancelled draft is preserved', async (t) => {
  for (const action of ['email.save', 'email.clear']) {
    const { input, button, security, calls, confirmations, type } = await mountDrawer(t, {
      email: 'old@example.test'
    })
    await type(input, ' OLD@Example.test ')
    assert.equal(button('email.save').disabled, true)
    const draft = action === 'email.save' ? '' : 'unsaved@example.test'
    await type(input, draft)
    button(action).click()
    await flush()
    assert.equal(input.value, draft)
    assert.equal(security.emailMfaEnabled, true)
    assert.equal(calls.length, 0)
    confirmations.push(true)
    button(action).click()
    await flush()
    assert.deepEqual(calls, [['target', { email: null, securityVersion: 7 }]])
    assert.equal(input.value, '')
    assert.match(input.placeholder, /email.placeholder$/)
    assert.equal(security.emailMfaEnabled, false)
    assert.equal(security.totpMfaEnabled, true)
    assert.equal(button('email.clear').disabled, true)
  }
})

test('profile editing alone and protected accounts cannot change the security email', async (t) => {
  for (const options of [{ allowed: false }, { protectedAccount: true }]) {
    const { input, button } = await mountDrawer(t, options)
    assert.equal(input.readOnly, true)
    assert.equal(button('email.clear'), undefined)
    assert.equal(button('email.save'), undefined)
  }
})
