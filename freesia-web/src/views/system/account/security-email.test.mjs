import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { compileFunction } from 'node:vm'
import { installComponentDom } from '../../../../tests/component-dom.mjs'

const require = createRequire(import.meta.url)
const win = installComponentDom()
const vue = require('vue')
const { createApp, h, ref, nextTick } = vue
const { parse, compileScript } = require('@vue/compiler-sfc')
const ts = require('typescript')
const flush = () => new Promise((resolve) => setImmediate(resolve))
const source = (file) => readFileSync(new URL(file, import.meta.url), 'utf8')

function load(text, imports = {}) {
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

function loadComponent(filename, imports) {
  imports['@/utils/ui/confirm'] = load(source('../../../utils/ui/confirm.ts'), imports)
  imports['@/views/system/security-email'] = load(source('../security-email.ts'))
  const script = compileScript(parse(source(filename), { filename }).descriptor, {
    id: 'security-email',
    inlineTemplate: true
  }).content
  return load(script, imports).default
}

async function mountDrawer(
  t,
  { email = null, allowed = true, profile = true, protectedAccount = false, conflict = false } = {}
) {
  const calls = [],
    confirmations = [],
    warnings = [],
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
  const permissions = profile ? ['system:account:update'] : []
  if (allowed) permissions.push('system:account:manage-security-email')
  const imports = {
    vue,
    'vue-i18n': { useI18n: () => ({ t: (key) => key, locale: ref('zh') }) },
    '@/hooks/core/useViewportSize': { useViewportSize: () => ({ width: ref(1280) }) },
    'element-plus': {
      ElMessage: { error: (s) => errors.push(s), success() {}, warning: (s) => warnings.push(s) },
      ElMessageBox: {
        async confirm(_message, _title, options) {
          assert.equal(options.closeOnClickModal, false)
          assert.equal(options.closeOnPressEscape, false)
          if (!confirmations.shift()) throw new Error('cancel')
          return 'confirm'
        }
      }
    },
    '@/hooks/core/useOverlayRules': require('../../../hooks/core/useOverlayRules.ts'),
    '@/hooks/core/useAuth': {
      useAuth: () => ({ hasAuth: (permission) => permissions.includes(permission) })
    },
    '@/store/modules/user': { useAccountStore: () => ({ activeUserId: 'editor' }) },
    '@/hooks/core/useHorizontalDragScroll': {
      useHorizontalDragScroll: () => ({ isDragging: ref(false) })
    },
    '@/utils/http/error': { HttpError: Error },
    '@/api/system-manage': {
      async fetchGetAccountDetailCard(id) {
        calls.push(['read', id])
        if (conflict === 'offline') throw new Error('offline')
        return {
          ...detail,
          profile: { nickname: 'Server', tags: [] },
          security: { ...security, securityEmail: 'saved@example.test', securityVersion: 9 }
        }
      },
      async fetchAdminSetSecurityEmail(id, change) {
        calls.push([id, change])
        if (conflict && change.securityVersion === 7) {
          throw Object.assign(new Error('Changed'), { code: 10104, httpStatus: 409 })
        }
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
  imports['../profile-fields'] = imports['../../profile-fields'] = load(
    source('../profile-fields.ts')
  )
  imports['../account-profile'] = load(source('./account-profile.ts'), imports)
  imports['./account-profile-form.vue'] = {
    default: loadComponent('./modules/account-profile-form.vue', imports)
  }
  imports['@/components/core/layouts/freesia-drawer-tabs/index.vue'] = {
    default: loadComponent(
      '../../../components/core/layouts/freesia-drawer-tabs/index.vue',
      imports
    )
  }
  const Drawer = loadComponent('./modules/account-edit-drawer.vue', imports)
  const visible = ref(true)
  const app = createApp(() => h(Drawer, { visible: visible.value, detail }))
  const box = (_, { slots }) => h('section', [slots.default?.(), slots.footer?.()])
  for (const name of ['ElTabs', 'ElDrawer', 'ElScrollbar', 'ElFormItem', 'ElTabPane', 'ElTag'])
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
    visible,
    api: imports['@/api/system-manage'],
    input,
    nickname: root.querySelector('input'),
    button,
    security,
    calls,
    errors,
    warnings,
    confirmations,
    type
  }
}

test('a late profile response cannot replace a reopened draft or unlock another save', async (t) => {
  const { visible, api, button, nickname, type } = await mountDrawer(t)
  const writes = []
  api.fetchUpdateAccountProfile = () => {
    const job = Promise.withResolvers()
    writes.push(job)
    return job.promise
  }
  await type(nickname, 'Old')
  button('editDrawer.save').click()
  await flush()
  assert.equal(writes.length, 1)
  visible.value = false
  await nextTick()
  assert.equal(nickname.value, 'Old')
  visible.value = true
  await nextTick()
  await type(nickname, 'Reopened')
  button('editDrawer.save').click()
  await flush()
  assert.equal(writes.length, 2)
  writes[0].resolve(true)
  await flush()
  assert.equal(nickname.value, 'Reopened')
  assert.equal(button('editDrawer.save').disabled, true)
  writes[1].resolve(true)
  await flush()
  assert.equal(button('editDrawer.save').disabled, false)
})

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

test('a stale save refreshes security only and never overwrites the other editor automatically', async (t) => {
  const { input, nickname, button, calls, warnings, type } = await mountDrawer(t, {
    conflict: true
  })
  await type(nickname, 'Draft')
  await type(input, 'lost@example.test')
  button('email.save').click()
  await flush()
  assert.deepEqual(calls, [
    ['target', { email: 'lost@example.test', securityVersion: 7 }],
    ['read', 'target']
  ])
  assert.equal(input.value, 'saved@example.test')
  assert.equal(nickname.value, 'Draft')
  assert.equal(button('email.save').disabled, true)
  assert.match(warnings[0], /email.concurrentChange$/)
  await type(input, 'checked@example.test')
  button('email.save').click()
  await flush()
  assert.deepEqual(calls.slice(2), [
    ['target', { email: 'checked@example.test', securityVersion: 9 }]
  ])
})

test('a failed conflict refresh leaves all drafts intact', async (t) => {
  const { input, nickname, button, calls, errors, type } = await mountDrawer(t, {
    conflict: 'offline'
  })
  await type(nickname, 'Draft')
  await type(input, 'unsaved@example.test')
  button('email.save').click()
  await flush()
  assert.deepEqual(calls.slice(1), [['read', 'target']])
  assert.equal(input.value, 'unsaved@example.test')
  assert.equal(nickname.value, 'Draft')
  assert.equal(errors.length, 1)
})

test('inline save rejects invalid mailbox segments and accepts a 64-character local part', async (t) => {
  const { input, button, errors, calls, type } = await mountDrawer(t)
  const invalid = [
    'a'.repeat(65) + '@example.test',
    'two..dots@example.test',
    '.a@example.test',
    'a.@example.test',
    'a@.example.test',
    'a@example..test',
    'a@-bad.test',
    'a@bad-.test',
    'a@' + 'b'.repeat(64) + '.test'
  ]
  for (const email of invalid) {
    await type(input, email)
    button('email.save').click()
    await flush()
  }
  assert.equal(errors.length, invalid.length)
  assert.equal(calls.length, 0)
  const email = 'a'.repeat(64) + '@example.test'
  await type(input, email)
  button('email.save').click()
  await flush()
  assert.deepEqual(calls, [['target', { email, securityVersion: 7 }]])
})

test('a delayed focus response cannot change an open activation dialog to a different mailbox', async (t) => {
  let resolveRefresh
  const first = {
    email: 'initial@example.test',
    emailVerifiedAt: null,
    securityVersion: 2,
    mfa: {}
  }
  const next = { ...first, email: 'changed@example.test', securityVersion: 3 }
  const statuses = [
    first,
    new Promise((resolve) => {
      resolveRefresh = resolve
    }),
    next
  ]
  const root = await mountSecurity(t, statuses)
  const focus = () => win.dispatchEvent(new win.Event('focus'))
  focus()
  const activate = [...root.querySelectorAll('button')].find(
    (b) => b.textContent === 'security.qualify'
  )
  activate.click()
  await nextTick()
  const dialog = () => root.querySelector('#activation')
  assert.equal(dialog().textContent, 'initial@example.test:2')
  resolveRefresh(next)
  await flush()
  assert.equal(dialog().textContent, 'initial@example.test:2')
  dialog().click()
  await nextTick()
  focus()
  await flush()
  assert.match(root.textContent, /changed@example.test/)
})

async function mountSecurity(t, statuses) {
  const app = createApp(
    loadComponent('../account-center/components/tabs/AccountSecurityTab.vue', {
      vue,
      'vue-i18n': {
        useI18n: () => ({ t: (key, params) => (params ? `${key}:${params.count}` : key) })
      },
      '@/utils/http/browser-session': {
        browserSessionId: ref('sample'),
        subscribeBrowserSession: () => () => {}
      },
      '@/api/security': { fetchPersonalSecurityStatus: () => statuses.shift() },
      './dialogs/RebindEmailDialog.vue': {
        default: (p) => h('button', { id: 'finish-rebind', onClick: () => p.onSuccess() })
      },
      './dialogs/DisableMfaTotpDialog.vue': {
        default: (p) => h('button', { id: 'finish-disable', onClick: () => p.onSuccess() })
      },
      './dialogs/QualifyEmailDialog.vue': {
        default: (p) =>
          p.visible
            ? h(
                'button',
                { id: 'activation', onClick: () => p['onUpdate:visible'](false) },
                `${p.email}:${p['security-version']}`
              )
            : null
      }
    })
  )
  app.directive('loading', () => {})
  app.component('ElSpace', (_, { slots }) => h('div', slots.default?.()))
  app.component('ElTag', ({ type }, { slots }) =>
    h('span', { 'data-tag': type }, slots.default?.())
  )
  app.component('ElButton', (p, { slots }) =>
    h('button', { onClick: p.onClick }, slots.default?.())
  )
  app.component('ElSwitch', () => null)
  const root = document.createElement('main')
  t.after(() => app.unmount())
  app.mount(root)
  await flush()
  return root
}

test('initial security loading occupies the tab pane without the settings header', async (t) => {
  const request = Promise.withResolvers()
  const root = await mountSecurity(t, [request.promise])
  assert.ok(root.querySelector('[aria-busy="true"]'))
  assert.equal(root.querySelector('header'), null)
  request.resolve({ mfa: { totp: false }, recoveryRemaining: 0 })
  await flush()
  assert.ok(root.querySelector('header'))
  assert.ok(root.querySelector('.setting-row'))
  assert.equal(root.querySelector('[aria-busy="true"]'), null)
})

test('rebinding refreshes the authoritative security email without a profile snapshot', async (t) => {
  const status = { emailVerifiedAt: '2026-01-01', mfa: { email: false, totp: false } }
  const root = await mountSecurity(t, [
    { ...status, email: 'old@example.test' },
    { ...status, email: 'new@example.test' }
  ])
  assert.match(root.textContent, /old@example.test/)
  root.querySelector('#finish-rebind').click()
  await flush()
  assert.match(root.textContent, /new@example.test/)
  assert.doesNotMatch(root.textContent, /old@example.test/)
})

test('a security save keeps the previous rows mounted until the new status arrives', async (t) => {
  const request = Promise.withResolvers()
  const root = await mountSecurity(t, [
    { mfa: { totp: true }, recoveryRemaining: 9 },
    request.promise
  ])
  const row = root.querySelector('.setting-row')
  root.querySelector('#finish-disable').click()
  await nextTick()
  assert.equal(root.querySelector('.setting-row'), row)
  assert.ok(row.closest('[aria-busy="true"]'))
  request.resolve({ mfa: { totp: false }, recoveryRemaining: 0 })
  await flush()
  assert.equal(root.querySelector('.setting-row'), row)
  assert.equal(row.closest('[aria-busy="true"]'), null)
  assert.doesNotMatch(root.textContent, /security.recoveryCount/)
})

test('recovery codes have their own row immediately after enabled TOTP, even when none remain', async (t) => {
  const counts = [
    [12, 'success'],
    [9, 'success'],
    [8, 'warning'],
    [5, 'warning'],
    [4, 'danger'],
    [1, 'danger'],
    [0, 'danger']
  ]
  const disabled = { mfa: { totp: false }, recoveryRemaining: 0 }
  const statuses = [
    disabled,
    ...counts.map(([recoveryRemaining]) => ({ mfa: { totp: true }, recoveryRemaining })),
    disabled
  ]
  const root = await mountSecurity(t, statuses)
  const rows = () => [...root.querySelectorAll('.setting-row')]
  const refresh = async () => {
    win.dispatchEvent(new win.Event('focus'))
    await flush()
  }
  assert.doesNotMatch(root.textContent, /security.recoveryCount|security.regenerate/)
  for (const [remaining, type] of counts) {
    await refresh()
    const index = rows().findIndex((row) => row.textContent.includes('mfa.items.totp'))
    assert.ok(index >= 0)
    assert.equal(rows()[index].querySelector('button'), null)
    const recovery = rows()[index + 1]
    const tag = recovery.querySelector('.font-medium [data-tag]')
    assert.match(recovery.textContent, /security.recoveryCount/)
    assert.equal(tag.textContent, String(remaining))
    assert.equal(tag.dataset.tag, type)
    assert.match(recovery.textContent, /security.recoveryDescription/)
    assert.equal(recovery.querySelector('button').textContent, 'security.regenerate')
    assert.match(rows()[index + 2].textContent, /mfa.items.email/)
  }
  await refresh()
  assert.doesNotMatch(root.textContent, /security.recoveryCount|security.regenerate/)
})

test('security email alone does not grant password or account edits', async (t) => {
  const { button } = await mountDrawer(t, { profile: false })
  assert.equal(button('editDrawer.save'), undefined)
  assert.equal(button('password.action'), undefined)
  assert.ok(button('email.save'))
})

test('security dialogs invalidate requests on close but discard drafts only after leave', () => {
  const visible = ref(true)
  const draft = ref('password')
  let lifetime, sessionChange
  let stopped = 0,
    notifications = 0
  const { useSecurityDialog } = load(
    source('../account-center/components/tabs/dialogs/useSecurityDialog.ts'),
    {
      vue,
      '@/utils/http/browser-session': {
        subscribeBrowserSession(fn) {
          sessionChange = fn
          return () => {}
        }
      }
    }
  )
  const app = createApp({
    setup() {
      lifetime = useSecurityDialog(
        () => visible.value,
        () => {
          draft.value = ''
        },
        () => {
          visible.value = false
        },
        () => {
          stopped++
        }
      )
      return () => null
    }
  })
  app.mount(document.createElement('div'))
  const owner = lifetime.capture()
  sessionChange({ type: 'credentials' })
  assert.ok(lifetime.current(owner))
  lifetime.finish(() => {
    notifications++
  })
  assert.equal(stopped, 1)
  assert.equal(lifetime.current(owner), false)
  assert.equal(draft.value, 'password')
  assert.equal(notifications, 0)
  lifetime.closed()
  assert.equal(draft.value, '')
  assert.equal(notifications, 1)
  visible.value = true
  draft.value = 'cancelled'
  visible.value = false
  assert.equal(draft.value, 'cancelled')
  visible.value = true
  draft.value = 'next'
  lifetime.closed()
  assert.equal(draft.value, 'next')
  sessionChange({ type: 'logout' })
  assert.equal(draft.value, '')
  assert.equal(visible.value, false)
  app.unmount()
})

test('TOTP setup leaves on its own step and revoked sessions cannot dismiss the saved-code prompt', async (t) => {
  const dir = '../account-center/components/tabs/dialogs/'
  const pendingRecovery = vue.shallowRef()
  const visible = ref(true)
  const cancelled = []
  let endSession,
    closed,
    logout = false
  const imports = {
    vue,
    'vue-i18n': { useI18n: () => ({ t: (key) => key }) },
    '@vueuse/core': require('@vueuse/core'),
    '@element-plus/icons-vue': { CopyDocument: () => null },
    '@/utils/http/pending-recovery': { pendingRecovery },
    '@/utils/http/browser-session': {
      subscribeBrowserSession(listener) {
        endSession = listener
        return () => {}
      }
    },
    '@/store/modules/user': {
      useAccountStore: () => ({
        logOut({ remote }) {
          assert.equal(remote, false)
          assert.ok(pendingRecovery.value)
          logout = true
          endSession({ type: 'logout' })
        }
      })
    },
    '@/api/security': {
      fetchProvisionMfaTotp: async () => ({ proofTicket: 'fixture' }),
      fetchCancelSecurityProof: async (ticket) => cancelled.push(ticket),
      fetchEnableMfaTotp: async () => ({ requiresLogin: true, recoveryCodes: ['sample'] })
    },
    './security-feedback': load(source(dir + 'security-feedback.ts'))
  }
  imports['./useSecurityDialog'] = load(source(dir + 'useSecurityDialog.ts'), imports)
  const Setup = loadComponent(dir + 'EnableMfaTotpDialog.vue', imports)
  const Recovery = loadComponent(dir + 'RecoveryCodesDialog.vue', imports)
  const app = createApp(() =>
    pendingRecovery.value
      ? h(Recovery, {
          codes: pendingRecovery.value,
          requiresLogin: true,
          onSaved: () => {
            pendingRecovery.value = undefined
          }
        })
      : h(Setup, {
          visible: visible.value,
          'onUpdate:visible': (v) => {
            visible.value = v
          }
        })
  )
  app.component('ElDialog', (p, { slots }) => {
    if (pendingRecovery.value) {
      assert.equal(p['show-close'], false)
      assert.equal(p['close-on-click-modal'], false)
      assert.equal(p['close-on-press-escape'], false)
    }
    closed = p.onClosed
    return h('section', [slots.default(), h('footer', slots.footer())])
  })
  for (const name of ['ElForm', 'ElFormItem', 'ElIcon'])
    app.component(name, (_, { slots }) => h('div', slots.default?.()))
  app.component('ElButton', (p, { slots }) => h('button', { onClick: p.onClick }, slots.default()))
  app.component('ElInput', (p) =>
    h('input', { type: p.type, onInput: (e) => p['onUpdate:modelValue'](e.target.value) })
  )
  app.directive('loading', () => {})
  const root = document.createElement('main')
  app.mount(root)
  t.after(() => app.unmount())
  async function enter(value) {
    const input = root.querySelector('input')
    input.value = value
    input.dispatchEvent(new win.Event('input'))
    root.querySelector('footer button:last-child').click()
    await flush()
  }
  await enter('fixture')
  root.querySelector('footer button').click()
  await nextTick()
  assert.equal(visible.value, false)
  assert.deepEqual(cancelled, ['fixture'])
  assert.equal(root.querySelector('input[type=password]'), null)
  closed()
  visible.value = true
  await nextTick()
  await enter('fixture')
  await enter('123456')
  assert.ok(logout)
  win.dispatchEvent(new win.Event('focus'))
  await nextTick()
  assert.equal(root.querySelector('code').textContent.trim(), 'sample')
  assert.equal(root.querySelectorAll('footer button').length, 1)
  root.querySelector('footer button').click()
  await nextTick()
  assert.equal(root.querySelector('code'), null)
})

test('device actions target the selected session and stale confirmations cannot sign out another account', async (t) => {
  let current = { sessionId: 'here' }
  const locale = ref('en')
  const calls = []
  let confirm = Promise.withResolvers()
  const imports = {
    vue,
    'vue-i18n': { useI18n: () => ({ t: (key) => key, locale }) },
    '@vueuse/core': { useEventListener: () => {}, useNow: () => ref(new Date()) },
    'element-plus': {
      ElMessage: { success: () => {} },
      ElMessageBox: {
        confirm: (_, __, opts) => {
          assert.equal(opts.closeOnClickModal, false)
          assert.equal(opts.closeOnPressEscape, false)
          return confirm.promise
        }
      }
    },
    '@/utils/http/browser-session': {
      captureSession: () => current,
      isSameSession: (snapshot) => snapshot === current
    },
    '@/store/modules/user': {
      useAccountStore: () => ({
        logOut: (opts) => calls.push(opts?.remote === false ? 'local' : 'current')
      })
    },
    '@/api/security': {
      fetchRecentDevices: async () => [
        {
          sessionId: 'here',
          current: true,
          active: true,
          os: 'macOS',
          browser: 'Chrome',
          countryName: locale.value === 'zh' ? '美国' : 'United States'
        },
        { sessionId: 'other', current: false, active: true, os: 'macOS', browser: 'Chrome' },
        { sessionId: 'ended', current: false, active: false }
      ],
      signOutDevice: (id) => calls.push(id),
      signOutAllDevices: () => calls.push('all')
    }
  }
  const app = createApp(
    loadComponent('../account-center/components/tabs/RecentDevices.vue', imports)
  )
  app.directive('loading', () => {})
  app.component('FreesiaSvgIcon', (props) => h('i', { 'data-icon': props.icon }))
  app.component('ElCollapseTransition', (_, { slots }) => slots.default())
  app.component('ElButton', (p, { slots }) =>
    h('button', { onClick: p.onClick, disabled: p.disabled }, slots.default())
  )
  const root = document.createElement('main')
  t.after(() => app.unmount())
  app.mount(root)
  await flush()
  const actions = () => root.querySelectorAll('li button')
  assert.equal(actions().length, 2)
  assert.match(root.textContent, /Google Chrome/)
  assert.match(root.textContent, /United States/)
  locale.value = 'zh'
  await flush()
  assert.match(root.textContent, /美国/)
  assert.equal(actions()[1].querySelector('i').dataset.icon, 'ri:logout-circle-r-line')
  assert.ok(actions()[1].getAttribute('aria-label'))
  actions()[1].click()
  confirm.resolve()
  await flush()
  assert.deepEqual(calls, ['other'])
  actions()[0].click()
  await flush()
  assert.deepEqual(calls, ['other', 'current'])
  root.querySelector('button').click()
  await flush()
  assert.deepEqual(calls, ['other', 'current', 'all', 'local'])
  confirm = Promise.withResolvers()
  root.querySelector('button').click()
  current = { sessionId: 'replacement' }
  confirm.resolve()
  await flush()
  assert.deepEqual(calls, ['other', 'current', 'all', 'local'])
})
