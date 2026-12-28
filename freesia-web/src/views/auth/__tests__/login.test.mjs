import assert from 'node:assert/strict'
import { test } from 'node:test'
import { createRequire } from 'node:module'
import { readFileSync } from 'node:fs'
import { compileFunction } from 'node:vm'
import { installComponentDom } from '../../../../tests/component-dom.mjs'

const require = createRequire(import.meta.url)
const win = installComponentDom({
  visual: true,
  globals: ['HTMLInputElement', 'getComputedStyle', 'localStorage']
})
const vue = require('vue')
const { createApp, h, ref, nextTick } = vue
const { parse, compileScript } = require('@vue/compiler-sfc')
const ts = require('typescript')
const options = { config: ref(null), configFailed: ref(false) }
const api = {}
const messages = []
const replacements = []
const listeners = new Set()
class HttpError extends Error {
  constructor(code) {
    super('request failed')
    this.code = code
  }
}
const store = {
  setToken() {},
  setPostLoginNavigating() {},
  setLoginStatus() {},
  hydrateAccountInfo: async () => ({ userName: 'canonical-name' })
}
const locale = ref('zh')
const modules = {
  vue,
  'vue-i18n': { useI18n: () => ({ t: (key) => key, locale }) },
  'element-plus': { ElNotification() {} },
  '@/store/modules/user': { useUserStore: () => store },
  '@/store/modules/setting': { useSettingStore: () => ({ isDark: ref(false) }) },
  '@/utils/sys/logger': { logger: { error: assert.fail } },
  '@/utils/http/error': { HttpError, showError: (error) => messages.push(error.code) },
  '@/utils/http/browser-session': {
    captureSession: () => ({}),
    isSameSession: () => true,
    subscribeBrowserSession(listener) {
      listeners.add(listener)
      return () => listeners.delete(listener)
    }
  },
  '@/api/auth': api,
  '../shared/useAccessConfig': { useAccessConfig: () => options },
  '../shared/routeAccess': { grantAuthRouteAccess() {} }
}
const globals = {
  ...vue,
  __APP_VERSION__: 'test',
  ElMessage: {
    warning: (key) => messages.push(key),
    success: (key) => messages.push(key),
    info: (text) => messages.push(text)
  },
  useRouter: () => ({ push() {}, replace: (target) => replacements.push(target) }),
  useRoute: () => ({ query: { redirect: '/log/login' } }),
  storeToRefs: (store) => store
}
function load(path, overrides = {}) {
  const url = new URL(path, import.meta.url)
  let script = readFileSync(url, 'utf8')
  if (path.endsWith('.vue')) {
    const { descriptor } = parse(script, { filename: url.pathname })
    script = compileScript(descriptor, { id: path, inlineTemplate: true }).content
  }
  const { outputText } = ts.transpileModule(script, {
    compilerOptions: {
      target: ts.ScriptTarget.ES2022,
      module: ts.ModuleKind.CommonJS,
      esModuleInterop: true
    }
  })
  const exports = {}
  compileFunction(outputText, ['require', 'exports', ...Object.keys(globals)])(
    (key) => overrides[key] ?? modules[key] ?? require(key),
    exports,
    ...Object.values(globals)
  )
  return exports
}
modules['@/utils/storage/storage-config'] = load('../../../utils/storage/storage-config.ts')
modules['../shared/rememberedAccount'] = modules['./rememberedAccount'] = load(
  '../shared/rememberedAccount.ts'
)
modules['../shared/completeLogin'] = load('../shared/completeLogin.ts')
modules['../shared/pendingMfa'] = load('../shared/pendingMfa.ts')
const Login = load('../login/index.vue').default
const Recovery = load('../forget-password/index.vue').default
const Mfa = load('../mfa-challenge/index.vue').default
const CodeLogin = load('../code-login/index.vue').default
const slot = (_, { slots }) => h('div', slots.default?.())
function mount(component) {
  const root = document.createElement('main')
  const app = createApp(component)
  app.config.globalProperties.$t = (key) => key
  app.directive('ripple', {})
  app.component('ElAlert', (props) => h('aside', { onClick: props.onClose }, props.title))
  for (const name of ['BrandFooter', 'LoginLeftView', 'AuthTopBar', 'AuthLoggedInGuard'])
    app.component(name, slot)
  if (component === Mfa) {
    const element = require('element-plus')
    for (const name of ['ElForm', 'ElFormItem', 'ElInput', 'ElRadioGroup', 'ElRadioButton']) {
      app.component(name, element[name])
    }
  } else {
    app.component('ElFormItem', slot)
    app.component('ElForm', {
      methods: { validate: async () => true, validateField: async () => true, clearValidate() {} },
      render() {
        return h('div', this.$slots.default())
      }
    })
  }
  app.component('RouterLink', ({ to }, { slots }) =>
    h('a', { href: `${to.name}:${to.query?.redirect ?? ''}` }, slots.default())
  )
  app.component('ElButton', (props, { slots }) =>
    h('button', { type: 'button', disabled: props.disabled }, slots.default())
  )
  if (component !== Mfa)
    app.component('ElInput', (props) =>
      h('input', {
        value: props.modelValue,
        onInput: (e) => props['onUpdate:modelValue'](e.target.value)
      })
    )
  app.component('ElCheckbox', (props) =>
    h('input', {
      type: 'checkbox',
      checked: props.modelValue,
      onChange: (e) => props['onUpdate:modelValue'](e.target.checked)
    })
  )
  app.component('FreesiaDragVerify', {
    mounted() {
      this.$emit('update:value', true)
    },
    methods: { reset() {} },
    render: () => null
  })
  document.body.append(root)
  app.mount(root)
  return {
    root,
    close: () => {
      app.unmount()
      root.remove()
    }
  }
}
const input = (node, value) => {
  node.value = value
  node.dispatchEvent(new win.Event('input'))
}
const submit = async (root) => {
  Array.from(root.querySelectorAll('button'))
    .find((node) => node.textContent === 'login.btnText')
    .click()
  await new Promise((resolve) => setImmediate(resolve))
}

test('the slider shares one fill edge when dragging, reversing and resetting', async (t) => {
  const Slider = load('../../../components/core/forms/freesia-drag-verify/index.vue').default
  const passed = ref(false)
  const slider = ref()
  const app = createApp(() =>
    h(Slider, {
      ref: slider,
      value: passed.value,
      'onUpdate:value': (value) => (passed.value = value),
      width: 300
    })
  )
  app.component('FreesiaSvgIcon', () => null)
  const root = document.createElement('div')
  app.mount(root)
  t.after(() => app.unmount())
  const track = root.querySelector('.drag_verify')
  const handle = root.querySelector('.dv_handler')
  const fill = () => track.style.getPropertyValue('--drag-fill')
  const mouse = (type, clientX) =>
    handle.dispatchEvent(new win.MouseEvent(type, { bubbles: true, clientX }))

  mouse('mousedown', 20)
  mouse('mousemove', 162)
  assert.equal(fill(), '162px')
  mouse('mousemove', 130)
  assert.equal(fill(), '130px')
  mouse('mouseup', 130)
  assert.equal(fill(), '0px')
  assert.equal(passed.value, false)

  mouse('mousedown', 20)
  mouse('mousemove', 290)
  await nextTick()
  assert.equal(fill(), '280px')
  assert.equal(passed.value, true)
  assert.equal(track.textContent.trim(), 'success')
  slider.value.reset()
  await nextTick()
  assert.equal(fill(), '0px')
  assert.equal(passed.value, false)
  assert.equal(track.textContent.trim(), '按住滑块拖动')
})

test('recovery is always linked; password and email forms switch directly and preserve the destination', async () => {
  const page = mount(Login)
  assert.doesNotMatch(page.root.textContent, /验证器丢失|Lost your authenticator/)
  const recovery = () => page.root.querySelector('a[href="ForgetPassword:"]')
  assert.ok(recovery())
  assert.doesNotMatch(page.root.textContent, /common.loading/)
  assert.equal(page.root.querySelector('a[href="CodeLogin:/log/login"]'), null)
  options.configFailed.value = true
  await nextTick()
  assert.ok(recovery())
  options.configFailed.value = false
  options.config.value = { forgotPasswordEnabled: false, loginMethods: ['email_code'] }
  await nextTick()
  assert.ok(recovery())
  assert.equal(
    page.root.querySelector('a[href="CodeLogin:/log/login"]').textContent,
    'login.emailCodeLogin'
  )
  page.close()
  options.config.value = null
  const code = mount(CodeLogin)
  assert.doesNotMatch(code.root.textContent, /common.loading|login.code.disabled/)
  const email = code.root.querySelector('input')
  input(email, 'sample@example.test')
  assert.equal(code.root.querySelectorAll('button:disabled').length, 2)
  options.config.value = { loginMethods: ['email_code'] }
  await nextTick()
  assert.equal(code.root.querySelector('input'), email)
  assert.equal(email.value, 'sample@example.test')
  assert.equal(code.root.querySelectorAll('button:disabled').length, 0)
  assert.equal(code.root.querySelectorAll('input').length, 2)
  assert.equal(code.root.querySelectorAll('a').length, 1)
  assert.equal(
    code.root.querySelector('a[href="Login:/log/login"]').textContent,
    'login.passwordLogin'
  )
  options.config.value = { forgotPasswordEnabled: true, loginMethods: [] }
  await nextTick()
  assert.equal(code.root.querySelectorAll('input').length, 0)
  assert.match(code.root.textContent, /login.code.disabled/)
  assert.ok(code.root.querySelector('a[href="Login:/log/login"]'))
  const locked = mount(Login)
  assert.match(locked.root.textContent, /login.ownerOnly/)
  assert.equal(locked.root.querySelector('a[href="CodeLogin:/log/login"]'), null)
  locked.close()
  options.config.value = { forgotPasswordEnabled: true, loginMethods: ['password', 'email_code'] }
  code.close()
})

test('changing language preserves the mounted sign-in controls and their input', async () => {
  const previous = options.config.value
  options.config.value = { loginMethods: ['password', 'email_code'] }
  for (const component of [Login, CodeLogin]) {
    const page = mount(component)
    const field = page.root.querySelector('input')
    input(field, 'sample@example.test')
    locale.value = 'en'
    await nextTick()
    assert.ok(field === page.root.querySelector('input'), 'the form must not remount')
    assert.equal(field.value, 'sample@example.test')
    page.close()
    locale.value = 'zh'
  }
  options.config.value = previous
})

test('a failed recovery send retains the address and lets the user retry immediately', async () => {
  messages.length = 0
  const page = mount(Recovery)
  const email = page.root.querySelector('input')
  input(email, 'sample@example.test')
  const send = page.root.querySelector('button')
  const requests = []
  api.fetchSendResetPasswordCode = async (request) => {
    requests.push(request)
    throw new HttpError(10115)
  }
  for (let attempt = 1; attempt <= 2; attempt++) {
    send.click()
    await new Promise((resolve) => setImmediate(resolve))
    assert.equal(requests.length, attempt)
    assert.equal(email.value, 'sample@example.test')
    assert.equal(send.textContent, 'forgetPassword.sendCodeBtnText')
    assert.deepEqual(messages, [])
  }
  page.close()
})

test('the email form sends only the email and submits it with the code', async () => {
  const page = mount(CodeLogin)
  const [email, code] = page.root.querySelectorAll('input')
  input(email, 'sample@example.test')
  const requests = []
  api.fetchSendLoginCode = async (request) => requests.push(request)
  api.fetchLoginByCode = async (request) => {
    requests.push(request)
    return { token: 'test-session' }
  }
  page.root.querySelector('button').click()
  await nextTick()
  input(code, '123456')
  await submit(page.root)
  assert.deepEqual(requests, [
    { email: 'sample@example.test' },
    { email: 'sample@example.test', code: '123456' }
  ])
  assert.equal(localStorage.length, 0)
  page.close()
})

test('only a successful opted-in password or MFA sign-in remembers the identifier; opt-out clears it', async () => {
  const page = mount(Login)
  const [name, password, remember] = page.root.querySelectorAll('input')
  assert.equal(remember.checked, false)
  input(name, 'sample')
  input(password, 'test-password')
  api.fetchLogin = async () => ({ token: 'test-session' })
  await submit(page.root)
  assert.equal(localStorage.length, 0)
  remember.click()
  await submit(page.root)
  assert.deepEqual(Object.values(localStorage), ['sample'])
  input(name, 'sample@example.test')
  api.fetchLogin = async () => {
    throw new HttpError(10001)
  }
  await submit(page.root)
  assert.deepEqual(Object.values(localStorage), ['sample'])
  api.fetchLogin = async () => ({
    mfaChallenge: 'test-challenge',
    mfaMethods: ['totp'],
    expiresInSeconds: 300
  })
  await submit(page.root)
  assert.deepEqual(Object.values(localStorage), ['sample'])
  page.close()
  const mfa = mount(Mfa)
  api.fetchVerifyMfaChallenge = async () => ({ token: 'test-session' })
  input(mfa.root.querySelector('input:not([type=radio])'), '123456')
  await submit(mfa.root)
  assert.deepEqual(Object.values(localStorage), ['sample@example.test'])
  mfa.close()
  const back = mount(Login)
  const [saved, blank, checked] = back.root.querySelectorAll('input')
  assert.equal(saved.value, 'sample@example.test')
  assert.equal(blank.value, '')
  assert.equal(checked.checked, true)
  checked.click()
  await nextTick()
  assert.equal(localStorage.length, 0)
  back.close()
})

const { pendingMfa, mfaNotice } = modules['../shared/pendingMfa']
function challengePage(t, lifetime = 300000) {
  messages.length = 0
  replacements.length = 0
  mfaNotice.value = null
  pendingMfa.value = {
    mfaChallenge: 'pending',
    mfaMethods: ['totp', 'email', 'recovery'],
    expiresAt: Date.now() + lifetime
  }
  const page = mount(Mfa)
  t.after(page.close)
  return page.root
}

test('switching MFA factors clears stale input and validation, but submit still validates', async (t) => {
  const root = challengePage(t)
  const switchTo = async (index) => {
    root.querySelectorAll('input[type=radio]')[index].click()
    await new Promise((resolve) => setImmediate(resolve))
    assert.equal(root.querySelector('.is-error'), null)
    assert.equal(root.querySelector('input:not([type=radio])').value, '')
  }
  await switchTo(1)
  await switchTo(2)
  await submit(root)
  assert.ok(root.querySelector('.is-error'))
  await switchTo(0)
  input(root.querySelector('input:not([type=radio])'), '12')
  await submit(root)
  assert.ok(root.querySelector('.is-error'))
  await switchTo(1)
})

test('an idle MFA timeout stays silent until submit, then shows one toast on login', async (t) => {
  const root = challengePage(t, 42000)
  const verify = t.mock.fn()
  api.fetchVerifyMfaChallenge = verify
  input(root.querySelector('input:not([type=radio])'), '123456')
  pendingMfa.value.expiresAt = Date.now()
  document.dispatchEvent(new win.Event('visibilitychange'))
  assert.equal(mfaNotice.value, null)
  assert.deepEqual(replacements, [])
  assert.deepEqual(messages, [])

  await submit(root)
  assert.equal(verify.mock.callCount(), 0)
  assert.equal(pendingMfa.value, null)
  assert.deepEqual(replacements, [{ name: 'Login', query: { redirect: '/log/login' } }])
  assert.deepEqual(messages, [])
  const login = mount(Login)
  assert.equal(login.root.querySelector('aside'), null)
  assert.deepEqual(messages, ['login.mfaChallenge.timeout'])
  assert.equal(mfaNotice.value, null)
  login.close()
  mount(Login).close()
  assert.deepEqual(messages, ['login.mfaChallenge.timeout'])
})

test('a rejected MFA code can be retried; an invalid challenge returns to login without a duplicate toast', async (t) => {
  const root = challengePage(t)
  input(root.querySelector('input:not([type=radio])'), '123456')
  api.fetchVerifyMfaChallenge = async () => {
    throw new HttpError(10102)
  }
  await submit(root)
  assert.deepEqual(messages, [10102])
  assert.equal(replacements.length, 0)
  api.fetchVerifyMfaChallenge = async () => {
    throw new HttpError(10101)
  }
  await submit(root)
  assert.deepEqual(messages, [10102])
  assert.equal(mfaNotice.value, 'missingChallenge')
  assert.equal(replacements.length, 1)
})

test('a change in another tab is distinguished from a timed-out challenge', (t) => {
  challengePage(t)
  for (const notify of listeners) notify({ peer: true, type: 'logout' })
  assert.equal(mfaNotice.value, 'sessionChanged')
  assert.equal(replacements.length, 1)
})

test('switching methods after expiry returns to login without showing a toast on MFA', async (t) => {
  const root = challengePage(t)
  await nextTick()
  pendingMfa.value.expiresAt = Date.now() - 1
  root.querySelectorAll('input[type=radio]')[1].click()
  assert.equal(mfaNotice.value, 'timeout')
  assert.equal(replacements.length, 1)
  assert.deepEqual(messages, [])
})

test('typing after expiry leaves the MFA form instead of accepting more input', async (t) => {
  const root = challengePage(t)
  await nextTick()
  pendingMfa.value.expiresAt = Date.now() - 1
  input(root.querySelector('input:not([type=radio])'), '1')
  assert.equal(mfaNotice.value, 'timeout')
  assert.equal(replacements.length, 1)
  assert.deepEqual(messages, [])
})

test('a verification submitted before expiry may complete without a timeout notice', async (t) => {
  const root = challengePage(t)
  api.fetchVerifyMfaChallenge = async () => {
    pendingMfa.value.expiresAt = Date.now() - 1
    document.dispatchEvent(new win.Event('visibilitychange'))
    return { token: 'test-session' }
  }
  input(root.querySelector('input:not([type=radio])'), '123456')
  await submit(root)
  assert.equal(pendingMfa.value, null)
  assert.equal(mfaNotice.value, null)
  assert.deepEqual(replacements, [])
})

test('signed-in card loads the protected avatar and never substitutes contact email or username for security email', async (t) => {
  const session = ref('first')
  const path = '/api/account/avatar/account/file'
  const pending = []
  modules['@/utils/http/browser-session'].browserSessionId = session
  modules['@/utils/sys'] = { mittBus: { on() {}, off() {} } }
  modules['@/api/profile'] = {
    readAvatar: async (source) => {
      assert.equal(source, path)
      return new Blob(['avatar'], { type: 'image/png' })
    }
  }
  modules['@/api/security'] = {
    fetchPersonalSecurityStatus: ({ signal }) =>
      new Promise((resolve) => pending.push({ signal, resolve }))
  }
  modules['@/hooks/core/useAvatarImage'] = load('../../../hooks/core/useAvatarImage.ts')
  const Card = load('../../../components/core/cards/freesia-logged-in-card/index.vue').default
  const app = createApp(Card, {
    userInfo: {
      accountId: 'account',
      userName: 'alex',
      email: 'contact@example.test',
      avatar: path
    },
    logoutVisible: false
  })
  app.component('ElAvatar', require('element-plus').ElAvatar)
  app.component('FreesiaSvgIcon', () => null)
  const root = document.createElement('main')
  app.mount(root)
  t.after(() => app.unmount())
  const flush = () => new Promise((resolve) => setImmediate(resolve))
  const lines = () => [...root.querySelectorAll('p')].map((p) => p.textContent)
  pending[0].resolve({ email: null })
  await flush()
  assert.match(root.querySelector('img').src, /^blob:/)
  assert.deepEqual(lines(), ['alex'])
  session.value = 'second'
  await flush()
  session.value = 'third'
  await flush()
  assert.ok(pending[1].signal.aborted)
  pending[2].resolve({ email: 'security@example.test' })
  await flush()
  pending[1].resolve({ email: 'stale@example.test' })
  await flush()
  assert.deepEqual(lines(), ['alex', 'security@example.test'])
  session.value = ''
  await flush()
  assert.equal(root.querySelector('img'), null)
  assert.deepEqual(lines(), ['alex'])
})

test('only an active signed-in session offers account selection and continuation', async (t) => {
  const account = vue.reactive({ isLogin: true, accessToken: '', isPostLoginNavigating: false })
  const pushes = []
  const notices = []
  t.mock.method(globals, 'useRouter', () => ({ push: (target) => pushes.push(target) }))
  const Guard = load('../../../components/core/views/login/AuthLoggedInGuard.vue', {
    '@/store/modules/user': { useAccountStore: () => account },
    '@/utils/ui/confirm': { confirmAction: assert.fail },
    'element-plus': { ElMessage: { warning: (message) => notices.push(message) } }
  }).default
  const app = createApp(() => h(Guard, null, () => 'login form'))
  app.config.globalProperties.$t = (key) => key
  app.directive('ripple', {})
  app.component('ElButton', (props, { slots }) =>
    h('button', { onClick: props.onClick }, slots.default())
  )
  app.component('FreesiaLoggedInCard', (props) =>
    h('div', { onClick: props.onSelect, id: 'account' })
  )
  const root = document.createElement('main')
  app.mount(root)
  t.after(() => app.unmount())
  assert.equal(root.textContent, 'login form')
  account.accessToken = 'active'
  await nextTick()
  root.querySelector('button').click()
  assert.deepEqual(notices, ['login.loggedIn.selectTip'])
  assert.deepEqual(pushes, [])
  root.querySelector('#account').click()
  root.querySelector('button').click()
  assert.deepEqual(pushes, ['/log/login'])
  account.isPostLoginNavigating = true
  await nextTick()
  assert.equal(root.textContent, 'login form')
})
